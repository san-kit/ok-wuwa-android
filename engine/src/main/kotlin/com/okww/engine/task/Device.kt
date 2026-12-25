package com.okww.engine.task

import com.okww.engine.core.Box
import org.opencv.core.Mat

/** Supplies BGR frames (CV_8UC3). */
interface CaptureSource {
    /** A frame captured after [afterNanos] (System.nanoTime), or null on timeout. Caller owns the Mat. */
    fun nextFrame(afterNanos: Long, timeoutMs: Long): Mat?
    fun close() {}
}

/**
 * Raw touch device in DISPLAY coordinates (current rotation), e.g. 3168x1440 on the OnePlus 12 in landscape.
 * Pointer ids are small ints (0..9).
 */
interface TouchDevice {
    val displayWidth: Int
    val displayHeight: Int
    /** Current display rotation (Surface.ROTATION_0..270 = 0..3), used to map raw touchscreen coordinates. */
    val displayRotation: Int get() = 0
    fun down(id: Int, x: Float, y: Float): Boolean
    fun move(id: Int, x: Float, y: Float): Boolean
    fun up(id: Int): Boolean
    fun cancelAll()
    fun key(keyCode: Int, down: Boolean): Boolean
    /** Types text into the focused text field (key events); false if unsupported. */
    fun text(text: String): Boolean = false
    /** Whether the soft keyboard is showing (null if unknown). */
    fun imeShown(): Boolean? = null
    /** Refresh display size (rotation changes). */
    fun refresh() {}
}

/**
 * High level input used by tasks, in FRAME pixel coordinates (the capture resolution).
 * Mirrors ok-script's BaseInteraction. A game-specific implementation maps PC keys to touch controls.
 */
interface Interaction {
    fun click(x: Int, y: Int, downTime: Double = 0.05, key: String = "left")
    fun mouseDown(x: Int, y: Int, key: String = "left")
    fun mouseUp(key: String = "left")
    fun move(x: Int, y: Int) {}
    fun swipe(fromX: Int, fromY: Int, toX: Int, toY: Int, durationMs: Int, settleTime: Double = 0.0)
    fun scroll(x: Int, y: Int, count: Int)
    fun sendKey(key: String, downTime: Double = 0.02)
    fun sendKeyDown(key: String)
    fun sendKeyUp(key: String)
    fun back()
    fun inputText(text: String) {}
    /** Called when a one-time task starts (e.g. bring the game to front). */
    fun onRun() {}
    /** Lift every pointer / key (task stopped or crashed). */
    fun releaseAll()
    /** The current frame size, so frame coordinates can be mapped to display coordinates. */
    fun setFrameSize(width: Int, height: Int)
}

data class OcrResultLine(val text: String, val confidence: Double, val x: Int, val y: Int, val width: Int, val height: Int)

/** OCR backend (PP-OCRv6 on ONNX Runtime). */
interface TextRecognizer {
    /** Detection + recognition on a BGR image; coordinates relative to the image. */
    fun ocr(image: Mat): List<OcrResultLine>
    /** Recognition only (single line crops). */
    fun recognize(crops: List<Mat>): List<Pair<String, Double>>
}

/** YOLO-style object detector. */
interface ObjectDetector {
    fun detect(image: Mat, threshold: Double, label: Int = -1): List<Box>
}

/** Optional app-provided services (notifications, screenshots). */
interface EngineHost {
    /**
     * ok-script `communicate.notification`: [tray] = also a system notification (task errors, `log_*(notify=True)`);
     * otherwise it is a short message (the PC tool's toast). Both go to the external providers.
     */
    fun notify(
        title: String,
        message: String,
        error: Boolean = false,
        tray: Boolean = true,
        /** Frames for the external providers; still owned by the caller after the call. */
        images: List<org.opencv.core.Mat> = emptyList(),
    ) {}
    fun onTaskStateChanged() {}
    fun onInfoChanged(taskName: String, info: Map<String, Any?>) {}
    /** Ensure the game is in the foreground (launch it if needed). */
    fun ensureGameInFront(): Boolean = true
    /** Called about twice a second while the one-time [task] waits for the game to be in the foreground again. */
    fun onGameInBackground(task: BaseTask) {}
    fun isGameInFront(): Boolean = true
    /** ok-script "Exit After Task": close the game, then quit the app and the engine. */
    fun exitGameAndApp() {}
}
