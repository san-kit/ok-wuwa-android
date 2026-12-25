package com.okww.engine.script

import com.okww.engine.core.Box
import com.okww.engine.core.pyRound
import com.okww.engine.core.relativeBox
import com.okww.engine.task.FinishedException
import com.okww.engine.task.TaskDisabledException
import com.okww.engine.ww.task.BaseWWTask
import org.mozilla.javascript.BaseFunction
import org.mozilla.javascript.Context
import org.mozilla.javascript.Function
import org.mozilla.javascript.NativeArray
import org.mozilla.javascript.NativeJSON
import org.mozilla.javascript.NativeObject
import org.mozilla.javascript.RhinoException
import org.mozilla.javascript.Scriptable
import org.mozilla.javascript.ScriptableObject
import org.mozilla.javascript.Undefined
import org.mozilla.javascript.Wrapper

/**
 * Top-level scope of a script: the standard JS objects plus live `width` / `height` (frame size in pixels).
 */
internal class ScriptGlobal(private val task: BaseWWTask?) : ScriptableObject() {
    override fun getClassName() = "global"

    override fun get(name: String, start: Scriptable?): Any? = when {
        task != null && name == "width" -> task.width
        task != null && name == "height" -> task.height
        else -> super.get(name, start)
    }

    override fun has(name: String, start: Scriptable?): Boolean =
        (task != null && (name == "width" || name == "height")) || super.has(name, start)
}

/**
 * The ok-script style (snake_case) API bound into a script. Every function delegates to the Kotlin task
 * methods, so stop / pause work exactly like in the built-in tasks.
 *
 * Coordinates are relative to the captured frame (0..1) like ok-script: `click(x, y)` is relative when
 * `0 < x < 1` or `0 < y < 1`, absolute frame pixels otherwise; regions (`ocr`, `box_of_screen`) and `swipe` are
 * relative when all values are <= 1. No 16:9 remapping is applied: what you measure on a screenshot is what you get.
 *
 * Python keyword arguments can be passed as a trailing object: `find_one('x', {threshold: 0.8, box: b})`.
 */
class ScriptApi(private val task: BaseWWTask, private val cx: Context, private val scope: ScriptableObject) {

    /** Positional arguments plus an optional trailing keyword-argument object. */
    inner class Args(private val fn: String, raw: Array<Any?>) {
        val pos: List<Any?>
        val kw: Map<String, Any?>

        init {
            val last = raw.lastOrNull()
            if (last is NativeObject && !isBoxLike(last) && raw.isNotEmpty()) {
                kw = last.ids.associate { it.toString() to ScriptableObject.getProperty(last, it.toString()) }
                pos = raw.dropLast(1)
            } else {
                kw = emptyMap(); pos = raw.toList()
            }
        }

        fun raw(i: Int, key: String?): Any? {
            if (key != null && kw.containsKey(key)) return kw[key].takeUnless { Undefined.isUndefined(it) }
            return pos.getOrNull(i).takeUnless { Undefined.isUndefined(it) }
        }

        fun has(i: Int, key: String? = null) = raw(i, key) != null
        fun dbl(i: Int, key: String?, def: Double): Double = raw(i, key)?.let { Context.toNumber(it) }?.takeUnless { it.isNaN() } ?: def
        fun int(i: Int, key: String?, def: Int): Int = dbl(i, key, def.toDouble()).toInt()
        fun bool(i: Int, key: String?, def: Boolean): Boolean = raw(i, key)?.let { Context.toBoolean(it) } ?: def
        fun str(i: Int, key: String?, def: String? = null): String? = raw(i, key)?.let { Context.toString(it) } ?: def
        fun reqStr(i: Int, key: String?): String = str(i, key) ?: throw IllegalArgumentException("$fn: missing argument ${key ?: i + 1}")
        fun reqDbl(i: Int, key: String?): Double =
            raw(i, key)?.let { Context.toNumber(it) } ?: throw IllegalArgumentException("$fn: missing argument ${key ?: i + 1}")
    }

    // ------------------------------------------------------------------ conversion

    private fun isBoxLike(o: Scriptable) = o.has("x", o) && o.has("y", o) && o.has("width", o) && o.has("height", o)

    fun fromJs(v: Any?): Any? = when {
        v == null || Undefined.isUndefined(v) -> null
        v is Wrapper -> v.unwrap()
        v is CharSequence -> v.toString()
        v is Boolean -> v
        v is Number -> v.toDouble().let { d -> if (d % 1.0 == 0.0 && kotlin.math.abs(d) < 1e15) d.toLong() else d }
        v is Scriptable && v.className == "RegExp" -> toRegex(v)
        v is NativeArray -> (0 until v.length.toInt()).map { fromJs(v.get(it, v)) }
        v is Function -> v
        v is Scriptable && isBoxLike(v) -> toBox(v)
        v is Scriptable -> LinkedHashMap<String, Any?>().also { m ->
            for (id in v.ids) m[id.toString()] = fromJs(ScriptableObject.getProperty(v, id.toString()))
        }
        else -> v
    }

    private fun toRegex(v: Scriptable): Regex {
        // "/source/flags"
        val s = Context.toString(v)
        val end = s.lastIndexOf('/')
        val src = if (s.startsWith("/") && end > 0) s.substring(1, end) else s
        val flags = if (end > 0) s.substring(end + 1) else ""
        val opts = HashSet<RegexOption>()
        if ('i' in flags) opts += RegexOption.IGNORE_CASE
        if ('m' in flags) opts += RegexOption.MULTILINE
        return Regex(src, opts)
    }

    fun toBox(v: Any?): Box? {
        val o = v as? Scriptable ?: return (v as? Wrapper)?.unwrap() as? Box
        if (!isBoxLike(o)) return null
        fun num(k: String) = Context.toNumber(ScriptableObject.getProperty(o, k))
        val name = ScriptableObject.getProperty(o, "name").takeUnless { it == Scriptable.NOT_FOUND || it == null || Undefined.isUndefined(it) }
        val conf = ScriptableObject.getProperty(o, "confidence").takeUnless { it == Scriptable.NOT_FOUND || it == null || Undefined.isUndefined(it) }
        return Box(
            pyRound(num("x")), pyRound(num("y")), pyRound(num("width")), pyRound(num("height")),
            conf?.let { Context.toNumber(it) } ?: 1.0, name?.let { Context.toString(it) },
        )
    }

    fun toJs(v: Any?): Any? = when (v) {
        null -> null
        Unit -> Undefined.instance
        is Box -> cx.newObject(scope).also { o ->
            ScriptableObject.putProperty(o, "name", v.name)
            ScriptableObject.putProperty(o, "x", v.x)
            ScriptableObject.putProperty(o, "y", v.y)
            ScriptableObject.putProperty(o, "width", v.width)
            ScriptableObject.putProperty(o, "height", v.height)
            ScriptableObject.putProperty(o, "confidence", v.confidence)
        }
        is List<*> -> cx.newArray(scope, v.map { toJs(it) }.toTypedArray())
        is Map<*, *> -> cx.newObject(scope).also { o -> for ((k, x) in v) ScriptableObject.putProperty(o, k.toString(), toJs(x)) }
        is Boolean, is String, is Number, is Scriptable -> v
        else -> Context.javaToJS(v, scope)
    }

    private fun text(v: Any?): String = when {
        v == null -> "null"
        Undefined.isUndefined(v) -> "undefined"
        v is Scriptable && v !is Function && v.className != "Error" ->
            try {
                Context.toString(NativeJSON.stringify(cx, scope, v, null, null))
            } catch (_: Exception) {
                Context.toString(v)
            }
        else -> Context.toString(v)
    }

    /** A feature name (String) or a list of names. */
    private fun features(v: Any?): Any? = when (val k = fromJs(v)) {
        null -> null
        is List<*> -> k.map { it.toString() }
        else -> k.toString()
    }

    /** A region for template matching / OCR: Box object, list of boxes (first), or a named region string. */
    private fun boxArg(v: Any?): Any? = when (val k = fromJs(v)) {
        null -> null
        is Box -> k
        is List<*> -> k.firstOrNull() as? Box
        else -> k.toString()
    }

    private fun isRelativePoint(x: Double, y: Double) = (x > 0 && x < 1) || (y > 0 && y < 1)

    /** Frame-relative region -> frame pixel Box (absolute when any value > 1). */
    fun region(x: Double, y: Double, toX: Double, toY: Double, name: String? = null): Box {
        if (x <= 1 && y <= 1 && toX <= 1 && toY <= 1) return relativeBox(task.width, task.height, x, y, toX, toY, name = name)
        return Box(pyRound(x), pyRound(y), pyRound(toX - x).coerceAtLeast(1), pyRound(toY - y).coerceAtLeast(1), 1.0, name)
    }

    private fun px(x: Double, y: Double): Pair<Double, Double> =
        if (isRelativePoint(x, y)) pyRound(x * task.width).coerceAtLeast(1).toDouble() to pyRound(y * task.height).coerceAtLeast(1).toDouble()
        else x to y

    private fun matchArg(v: Any?): Any? = fromJs(v)

    // ------------------------------------------------------------------ binding

    private fun fn(name: String, body: (Args) -> Any?) {
        val f = object : BaseFunction(scope, ScriptableObject.getFunctionPrototype(scope)) {
            override fun call(cx: Context, scope: Scriptable, thisObj: Scriptable?, args: Array<Any?>): Any? {
                try {
                    return toJs(body(Args(name, args)))
                } catch (e: TaskDisabledException) {
                    throw e
                } catch (e: FinishedException) {
                    throw e
                } catch (e: RhinoException) {
                    throw e
                } catch (e: Exception) {
                    // a JS error at the calling line (catchable with try/catch)
                    throw Context.reportRuntimeError("$name: ${e.message ?: e.javaClass.simpleName}")
                }
            }

            override fun getFunctionName() = name
        }
        ScriptableObject.defineProperty(scope, name, f, ScriptableObject.DONTENUM)
    }

    fun install() {
        // ---- mouse / touch
        fn("click") { a ->
            val first = a.raw(0, null)
            if (first is Scriptable && toBox(first) != null) {
                task.clickBox(toBox(first), afterSleep = a.dbl(1, "after_sleep", 0.0))
            } else if (!a.has(0, "x") && !a.has(1, "y")) {
                // the screen centre, as documented (a task's click() without coordinates is a normal attack on the phone)
                task.click(task.widthOfScreen(0.5).toDouble(), task.heightOfScreen(0.5).toDouble(), afterSleep = a.dbl(2, "after_sleep", 0.0))
            } else {
                val (x, y) = px(a.reqDbl(0, "x"), a.reqDbl(1, "y"))
                task.click(x, y, afterSleep = a.dbl(2, "after_sleep", 0.0), downTime = a.dbl(3, "down_time", 0.2))
            }
        }
        fn("long_press") { a ->
            val (x, y) = px(a.reqDbl(0, "x"), a.reqDbl(1, "y"))
            task.mouseDown(x.toInt(), y.toInt())
            try {
                task.sleep(a.dbl(2, "duration", 1.0))
            } finally {
                task.mouseUp()
            }
            task.sleep(a.dbl(3, "after_sleep", 0.0))
            true
        }
        fn("swipe") { a ->
            var x1 = a.reqDbl(0, "from_x"); var y1 = a.reqDbl(1, "from_y")
            var x2 = a.reqDbl(2, "to_x"); var y2 = a.reqDbl(3, "to_y")
            if (x1 <= 1 && y1 <= 1 && x2 <= 1 && y2 <= 1) {
                x1 *= task.width; x2 *= task.width; y1 *= task.height; y2 *= task.height
            }
            task.swipe(pyRound(x1), pyRound(y1), pyRound(x2), pyRound(y2), a.dbl(4, "duration", 0.5), a.dbl(5, "after_sleep", 0.1))
            true
        }
        fn("click_box") { a ->
            val b = boxArg(a.raw(0, "box")) ?: throw IllegalArgumentException("box is null")
            task.clickBox(b, a.dbl(2, "relative_x", 0.5), a.dbl(3, "relative_y", 0.5), afterSleep = a.dbl(1, "after_sleep", 0.0)) == true
        }
        // ---- keys
        fn("send_key") { a ->
            task.sendKey(a.reqStr(0, "key"), a.dbl(2, "down_time", 0.02), -1.0, a.dbl(1, "after_sleep", 0.0))
        }
        fn("send_key_down") { a -> task.sendKeyDown(a.reqStr(0, "key"), a.dbl(1, "after_sleep", 0.0)); true }
        fn("send_key_up") { a -> task.sendKeyUp(a.reqStr(0, "key"), a.dbl(1, "after_sleep", 0.0)); true }
        fn("back") { a -> task.back(a.dbl(0, "after_sleep", 0.0)); true }
        fn("input_text") { a -> task.inputText(a.reqStr(0, "text")); true }
        // ---- control
        fn("sleep") { a -> task.sleep(a.dbl(0, "seconds", 0.0)) }
        fn("next_frame") { _ -> task.nextFrame(); true }
        fn("wait_until") { a ->
            val f = a.raw(0, "condition") as? Function ?: throw IllegalArgumentException("condition must be a function")
            task.waitUntil(
                {
                    val r = f.call(cx, scope, scope, emptyArray())
                    if (r != null && !Undefined.isUndefined(r) && Context.toBoolean(r)) r else null
                },
                timeOut = a.dbl(1, "time_out", 0.0), settleTime = a.dbl(2, "settle_time", -1.0),
                raiseIfNotFound = a.bool(3, "raise_if_not_found", false),
            )
        }
        // ---- OCR
        fun ocrRegion(a: Args): Box? = a.raw(-1, "box")?.let { boxArg(it) as? Box ?: (boxArg(it) as? String)?.let { n -> task.getBoxByName(n) } }
            ?: region(a.dbl(0, "x", 0.0), a.dbl(1, "y", 0.0), a.dbl(2, "to_x", 1.0), a.dbl(3, "to_y", 1.0), a.str(-1, "name"))
        fn("ocr") { a ->
            task.ocr(
                box = ocrRegion(a), match = matchArg(a.raw(4, "match")), threshold = a.dbl(-1, "threshold", 0.0),
                targetHeight = a.int(-1, "target_height", 0), log = a.bool(-1, "log", false),
            )
        }
        fn("wait_ocr") { a ->
            task.waitOcr(
                box = ocrRegion(a), match = matchArg(a.raw(4, "match")), timeOut = a.dbl(5, "time_out", 0.0),
                threshold = a.dbl(-1, "threshold", 0.0), raiseIfNotFound = a.bool(-1, "raise_if_not_found", false),
                settleTime = a.dbl(-1, "settle_time", -1.0), log = a.bool(-1, "log", false),
            )
        }
        fn("wait_click_ocr") { a ->
            task.waitClickOcr(
                box = ocrRegion(a), match = matchArg(a.raw(4, "match")), timeOut = a.dbl(5, "time_out", 0.0),
                threshold = a.dbl(-1, "threshold", 0.0), raiseIfNotFound = a.bool(-1, "raise_if_not_found", false),
                afterSleep = a.dbl(-1, "after_sleep", 0.0), settleTime = a.dbl(-1, "settle_time", -1.0),
            )
        }
        // ---- template matching
        fn("find_feature") { a ->
            task.findFeature(
                features(a.raw(0, "feature_name")), threshold = a.dbl(1, "threshold", 0.0), box = boxArg(a.raw(-1, "box")),
                horizontalVariance = a.dbl(-1, "horizontal_variance", 0.0), verticalVariance = a.dbl(-1, "vertical_variance", 0.0),
                useGrayScale = a.bool(-1, "use_gray_scale", false),
            )
        }
        fn("find_one") { a ->
            task.findOne(
                features(a.raw(0, "feature_name")), threshold = a.dbl(1, "threshold", 0.0), box = boxArg(a.raw(-1, "box")),
                horizontalVariance = a.dbl(-1, "horizontal_variance", 0.0), verticalVariance = a.dbl(-1, "vertical_variance", 0.0),
                useGrayScale = a.bool(-1, "use_gray_scale", false),
            )
        }
        fn("wait_feature") { a ->
            task.waitFeature(
                features(a.raw(0, "feature_name")) ?: throw IllegalArgumentException("missing feature"),
                timeOut = a.dbl(1, "time_out", 0.0), threshold = a.dbl(-1, "threshold", 0.0), box = boxArg(a.raw(-1, "box")),
                horizontalVariance = a.dbl(-1, "horizontal_variance", 0.0), verticalVariance = a.dbl(-1, "vertical_variance", 0.0),
                raiseIfNotFound = a.bool(-1, "raise_if_not_found", false), settleTime = a.dbl(-1, "settle_time", -1.0),
                useGrayScale = a.bool(-1, "use_gray_scale", false),
            )
        }
        fn("wait_click_feature") { a ->
            task.waitClickFeature(
                features(a.raw(0, "feature_name")) ?: throw IllegalArgumentException("missing feature"),
                timeOut = a.dbl(1, "time_out", 0.0), threshold = a.dbl(-1, "threshold", 0.0), box = boxArg(a.raw(-1, "box")),
                horizontalVariance = a.dbl(-1, "horizontal_variance", 0.0), verticalVariance = a.dbl(-1, "vertical_variance", 0.0),
                raiseIfNotFound = a.bool(-1, "raise_if_not_found", true), afterSleep = a.dbl(-1, "after_sleep", 0.0),
                relativeX = a.dbl(-1, "relative_x", 0.5), relativeY = a.dbl(-1, "relative_y", 0.5),
                settleTime = a.dbl(-1, "settle_time", -1.0), useGrayScale = a.bool(-1, "use_gray_scale", false),
            )
        }
        fn("feature_names") { _ -> task.executor.featureSet.allNames().sorted() }
        // ---- boxes
        fn("box_of_screen") { a ->
            region(a.reqDbl(0, "x"), a.reqDbl(1, "y"), a.dbl(2, "to_x", 1.0), a.dbl(3, "to_y", 1.0), a.str(4, "name"))
        }
        // ---- game (Wuthering Waves helpers)
        fn("ensure_main") { a -> task.ensureMain(a.bool(1, "esc", true), a.dbl(0, "time_out", 30.0)); true }
        fn("in_team_and_world") { _ -> task.inTeamAndWorld() }
        fn("wait_in_team_and_world") { a ->
            task.waitInTeamAndWorld(a.dbl(0, "time_out", 10.0), a.bool(1, "raise_if_not_found", true), a.bool(2, "esc", false))
        }
        fn("open_f2_book") { _ -> task.openF2Book() }
        // ---- logging
        // positions as in ok-script (message, notify, images, screenshot); images are not available to scripts
        fn("log_info") { a -> task.logInfo(text(a.raw(0, "message")), a.bool(1, "notify", false), screenshot = a.bool(3, "screenshot", false)); Unit }
        fn("log_debug") { a -> task.logDebug(text(a.raw(0, "message")), a.bool(1, "notify", false), screenshot = a.bool(3, "screenshot", false)); Unit }
        fn("log_warning") { a -> task.logWarning(text(a.raw(0, "message")), a.bool(1, "notify", false), screenshot = a.bool(3, "screenshot", false)); Unit }
        fn("log_error") { a -> task.logError(text(a.raw(0, "message")), null, a.bool(1, "notify", false)); Unit }
        fn("print") { a -> task.logInfo(a.pos.joinToString(" ") { text(it) }); Unit }
        fn("info_set") { a -> task.infoSet(a.reqStr(0, "key"), fromJs(a.raw(1, "value"))); Unit }
        fn("info_get") { a -> task.infoGet(a.reqStr(0, "key")) }
        fn("info_incr") { a -> task.infoAdd(a.reqStr(0, "key"), a.dbl(1, "count", 1.0).let { if (it % 1.0 == 0.0) it.toInt() else it }); Unit }
        fn("notification") { a ->
            task.notification(
                text(a.raw(0, "message")), a.str(1, "title"), a.bool(2, "error", false), a.bool(3, "tray", false),
                screenshot = a.bool(7, "screenshot", false),
            )
            Unit
        }
        fn("screenshot") { a -> task.screenshot("script/" + (a.str(0, "name") ?: task.taskId)); Unit }

        // console.log & co. for JS habits
        val console = cx.newObject(scope)
        for ((n, target) in listOf("log" to "log_info", "info" to "log_info", "debug" to "log_debug", "warn" to "log_warning", "error" to "log_error")) {
            val f = ScriptableObject.getProperty(scope, target) as Function
            ScriptableObject.putProperty(console, n, object : BaseFunction(scope, ScriptableObject.getFunctionPrototype(scope)) {
                override fun call(cx: Context, scope: Scriptable, thisObj: Scriptable?, args: Array<Any?>): Any? =
                    f.call(cx, scope, thisObj, arrayOf(args.joinToString(" ") { text(it) }))
            })
        }
        ScriptableObject.defineProperty(scope, "console", console, ScriptableObject.DONTENUM)
        // advanced: the Kotlin task object itself (all BaseWWTask methods, camelCase)
        ScriptableObject.defineProperty(scope, "task", Context.javaToJS(task, scope), ScriptableObject.DONTENUM)
    }

    companion object {
        /** Names bound into the global scope (documentation / tests). */
        val FUNCTIONS = listOf(
            "click", "long_press", "swipe", "click_box", "send_key", "send_key_down", "send_key_up", "back", "input_text",
            "sleep", "next_frame", "wait_until", "ocr", "wait_ocr", "wait_click_ocr", "find_feature", "find_one",
            "wait_feature", "wait_click_feature", "feature_names", "box_of_screen", "ensure_main", "in_team_and_world",
            "wait_in_team_and_world", "open_f2_book", "log_info", "log_debug", "log_warning", "log_error", "print",
            "info_set", "info_get", "info_incr", "notification", "screenshot",
        )
    }
}
