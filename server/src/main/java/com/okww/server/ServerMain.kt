package com.okww.server

import ai.onnxruntime.OrtEnvironment
import android.os.Looper
import com.okww.engine.app.EngineCore
import com.okww.engine.app.IpcServer
import com.okww.engine.app.Platform
import com.okww.engine.core.DirTemplateSource
import com.okww.engine.core.Log
import com.okww.engine.core.LogLevel
import com.okww.engine.core.LogSink
import com.okww.engine.core.ZipTemplateSource
import com.okww.engine.ocr.OcrOptions
import com.okww.engine.ocr.PaddleOcr
import com.okww.engine.yolo.YoloDetector
import com.okww.rootsys.InputInjector
import com.okww.rootsys.RootSys
import com.okww.rootsys.ScreenCapture
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.zip.ZipFile
import kotlin.system.exitProcess

/**
 * Entry point of the root engine process:
 * `CLASSPATH=<apk> app_process -Djava.library.path=<libdir> /system/bin --nice-name=okww_engine com.okww.server.ServerMain
 *   --token T --port 47391 --data /data/local/tmp/okww --apk <apk> --libdir <libdir> [--short 1080]`
 */
object ServerMain {
    /** The app's version (gradle.properties `okww.versionName` / `okww.versionCode`). */
    val VERSION_NAME: String = BuildConfig.ENGINE_VERSION_NAME
    val VERSION_CODE: Int = BuildConfig.ENGINE_VERSION_CODE
    private const val TAG = "ServerMain"

    @JvmStatic
    fun main(args: Array<String>) {
        val opts = parseArgs(args)
        val token = opts["token"] ?: fail("--token is required")
        val port = opts["port"]?.toIntOrNull() ?: 47391
        val dataDir = File(opts["data"] ?: "/data/local/tmp/okww").apply { mkdirs() }
        val apk = opts["apk"] ?: System.getProperty("java.class.path")?.split(':')?.firstOrNull() ?: fail("--apk is required")
        val libDir = opts["libdir"] ?: System.getProperty("java.library.path") ?: ""
        val shortSide = opts["short"]?.toIntOrNull() ?: 1080

        // app_process starts with the 256 MB growth limit of normal apps; OCR of very wide text lines briefly needs
        // more (rec output is batch x steps x 18k classes floats). Lift it to dalvik.vm.heapsize like largeHeap.
        runCatching {
            val rt = Class.forName("dalvik.system.VMRuntime").getMethod("getRuntime").invoke(null)
            rt.javaClass.getMethod("clearGrowthLimit").invoke(rt)
        }

        Log.addSink(Log.consoleSink)
        Log.addSink(LogSink { r ->
            val p = when (r.level) {
                LogLevel.DEBUG -> android.util.Log.DEBUG
                LogLevel.INFO -> android.util.Log.INFO
                LogLevel.WARN -> android.util.Log.WARN
                LogLevel.ERROR -> android.util.Log.ERROR
            }
            android.util.Log.println(p, "okww/" + r.tag, r.message)
        })
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            Log.e(TAG, "uncaught exception in ${t.name}", e)
        }
        Log.i(TAG, "okww engine $VERSION_NAME starting: uid=${android.os.Process.myUid()} pid=${android.os.Process.myPid()} apk=$apk")

        loadNativeLibraries(libDir)
        RootSys.init()

        val capture = ScreenCapture(shortSide)
        capture.start()
        val captureSource = RootCaptureSource(capture)
        val touch = RootTouchDevice(InputInjector())

        val ortEnv by lazy { OrtEnvironment.getEnvironment() }
        val zip = ZipFile(apk)
        fun asset(path: String): ByteArray = zip.getInputStream(zip.getEntry("assets/$path") ?: error("missing asset $path")).use { it.readBytes() }

        val ocrProvider = {
            try {
                val t0 = System.currentTimeMillis()
                val dict = String(asset("models/ocr/dict.txt"), Charsets.UTF_8).split('\n').let { if (it.isNotEmpty() && it.last().isEmpty()) it.dropLast(1) else it }
                val ocr = PaddleOcr(ortEnv, asset("models/ocr/det.onnx"), asset("models/ocr/rec.onnx"), dict, OcrOptions(intraOpThreads = 4))
                Log.i(TAG, "OCR ready in ${System.currentTimeMillis() - t0} ms")
                PaddleOcrRecognizer(ocr)
            } catch (t: Throwable) {
                Log.e(TAG, "OCR init failed", t)
                null
            }
        }
        val detectorProvider = {
            try {
                YoloObjectDetector(YoloDetector(ortEnv, asset("models/echo.onnx"), labels = listOf("echo")))
            } catch (t: Throwable) {
                Log.e(TAG, "YOLO init failed", t)
                null
            }
        }

        val platform = AndroidPlatform(apk, capture, captureSource)
        val engine = EngineCore(
            platform = platform,
            capture = captureSource,
            touch = touch,
            templateSources = listOf(
                ZipTemplateSource(apk, "assets/templates/"),
                DirTemplateSource(File(dataDir, "templates").apply { mkdirs() }),
                // Templates page exports (custom scripts' find_one('name')); like ok-script these never replace a
                // built-in template of the same name, and stray files are skipped
                DirTemplateSource(File(dataDir, "ok_tasks/assets/templates").apply { mkdirs() }, lenient = true, overrides = false),
            ),
            dataDir = dataDir,
            ocrProvider = ocrProvider,
            detectorProvider = detectorProvider,
        )
        val ipc = IpcServer(port, token, engine::helloJson, engine::handle)
        try {
            ipc.start()
        } catch (t: Throwable) {
            Log.e(TAG, "cannot listen on port $port (another engine running?)", t)
            capture.close()
            exitProcess(2)
        }
        engine.addEventListener(ipc::broadcast)

        // keep display geometry fresh (rotation) and warm up OCR in the background
        Thread({
            while (true) {
                try {
                    TimeUnit.SECONDS.sleep(2)
                    touch.refresh()
                } catch (_: InterruptedException) {
                    break
                }
            }
        }, "display-watch").apply { isDaemon = true; start() }
        Thread({ engine.executor.ocr }, "ocr-warmup").apply { isDaemon = true; start() }

        Log.i(TAG, "engine ready (display ${touch.displayWidth}x${touch.displayHeight}, capture ${capture.captureWidth}x${capture.captureHeight}, ${capture.method})")
        Looper.loop()
    }

    private fun fail(msg: String): Nothing {
        System.err.println(msg)
        exitProcess(1)
    }

    private fun parseArgs(args: Array<String>): Map<String, String> {
        val m = HashMap<String, String>()
        var i = 0
        while (i < args.size) {
            val a = args[i]
            if (a.startsWith("--")) {
                val eq = a.indexOf('=')
                if (eq > 0) m[a.substring(2, eq)] = a.substring(eq + 1)
                else if (i + 1 < args.size && !args[i + 1].startsWith("--")) {
                    m[a.substring(2)] = args[i + 1]; i++
                } else m[a.substring(2)] = "true"
            }
            i++
        }
        return m
    }

    /** OpenCV must be loaded by hand; ONNX Runtime loads itself through System.loadLibrary (java.library.path). */
    private fun loadNativeLibraries(libDir: String) {
        fun load(name: String) {
            try {
                System.loadLibrary(name)
            } catch (e: UnsatisfiedLinkError) {
                val f = File(libDir, "lib$name.so")
                if (!f.exists()) throw e
                System.load(f.absolutePath)
            }
        }
        if (File(libDir, "libc++_shared.so").exists()) load("c++_shared")
        load("opencv_java4")
        // OpenCV parallelises each matchTemplate over all 8 cores and its idle workers busy-wait for the next job: with
        // the triggers matching small HUD regions many times a second, 7 spinning workers took ~170% CPU. Half the cores
        // (the game needs the rest); the launch command also turns the active wait off (OPENCV_THREAD_POOL_ACTIVE_WAIT_*).
        runCatching { org.opencv.core.Core.setNumThreads(OPENCV_THREADS) }
        Log.i(TAG, "native libraries loaded from $libDir (OpenCV threads ${runCatching { org.opencv.core.Core.getNumThreads() }.getOrNull()})")
    }

    /** Threads OpenCV may use (the caller included). */
    private const val OPENCV_THREADS = 4
}

class AndroidPlatform(
    override val apkPath: String,
    private val capture: ScreenCapture,
    private val source: RootCaptureSource,
) : Platform {
    override val versionName = ServerMain.VERSION_NAME
    override val versionCode = ServerMain.VERSION_CODE
    override val apkMtime: Long = File(apkPath).lastModified()
    override val pid: Long = android.os.Process.myPid().toLong()

    override fun isAppInFront(pkg: String): Boolean = foregroundPackage()?.let { it == pkg } ?: true

    override fun isAppVisible(pkg: String): Boolean = isAppInFront(pkg) && screenUnlocked()

    private val blurLayers = BlurLayers()

    override fun showBlurPatches(frameWidth: Int, frameHeight: Int, patches: List<com.okww.engine.core.Blur.Patch>) =
        blurLayers.show(frameWidth, frameHeight, patches)

    override fun clearBlurPatches() = blurLayers.clear()

    private val powerManager: Any? by lazy { systemService("power", "android.os.IPowerManager") }

    // straight from ServiceManager: WindowManagerGlobal.getWindowManagerService() gets this process killed
    private val windowManager: Any? by lazy { systemService("window", "android.view.IWindowManager") }

    private fun systemService(name: String, aidl: String): Any? = runCatching {
        val binder = Class.forName("android.os.ServiceManager").getMethod("getService", String::class.java).invoke(null, name)
        Class.forName("$aidl\$Stub").getMethod("asInterface", android.os.IBinder::class.java).invoke(null, binder)
    }.onFailure { Log.w("Platform", "no $name service: $it") }.getOrNull()

    /** Screen on and not on the lock screen (the top activity stays "in front" behind the keyguard). */
    fun screenUnlocked(): Boolean {
        val interactive = powerManager?.let { pm -> runCatching { pm.javaClass.getMethod("isInteractive").invoke(pm) as Boolean }.getOrNull() } ?: true
        val locked = windowManager?.let { wm -> runCatching { wm.javaClass.getMethod("isKeyguardLocked").invoke(wm) as Boolean }.getOrNull() } ?: false
        return interactive && !locked
    }

    /** Top resumed activity's package, via the hidden ActivityTaskManager API (fallback: dumpsys). */
    fun foregroundPackage(): String? {
        try {
            val atm = Class.forName("android.app.ActivityTaskManager").getMethod("getService").invoke(null)
            val info = atm.javaClass.getMethod("getFocusedRootTaskInfo").invoke(atm)
            if (info != null) {
                val top = info.javaClass.getField("topActivity").get(info) as? android.content.ComponentName
                if (top != null) return top.packageName
            }
        } catch (_: Throwable) {
        }
        return try {
            val out = shell("dumpsys activity activities | grep -m1 topResumedActivity")
            Regex("u\\d+ ([\\w.]+)/").find(out)?.groupValues?.get(1)
        } catch (_: Throwable) {
            null
        }
    }

    override fun appPid(pkg: String): Long? = try {
        shell("pidof $pkg").trim().split(Regex("\\s+")).firstOrNull()?.toLongOrNull()
    } catch (_: Throwable) {
        null
    }

    override fun launchApp(pkg: String): Boolean = try {
        shell("monkey -p $pkg -c android.intent.category.LAUNCHER 1")
        true
    } catch (t: Throwable) {
        Log.e("Platform", "launch $pkg failed", t)
        false
    }

    override fun forceStopApp(pkg: String): Boolean = try {
        shell("am force-stop $pkg")
        true
    } catch (t: Throwable) {
        Log.e("Platform", "force-stop $pkg failed", t)
        false
    }

    override fun captureInfo(): Map<String, Any?> = mapOf(
        "method" to capture.method,
        "framesReceived" to capture.frameCount,
        "framesDelivered" to source.framesDelivered,
        "lastConvertMs" to capture.lastCopyNanos / 1e6,
    )

    override fun exit() {
        Log.i("Platform", "exiting")
        Thread.sleep(200)
        exitProcess(0)
    }

    companion object {
        fun shell(cmd: String): String {
            val p = ProcessBuilder("sh", "-c", cmd).redirectErrorStream(true).start()
            val out = p.inputStream.bufferedReader().readText()
            p.waitFor(10, TimeUnit.SECONDS)
            return out
        }
    }
}
