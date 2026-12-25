package com.okww.android.engine

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull

/** Data model of the engine JSON-lines protocol (see docs/ipc.md). */

const val ENGINE_PORT = 47391
const val ENGINE_DATA_DIR = "/data/local/tmp/okww"
const val ENGINE_OUT = "$ENGINE_DATA_DIR/engine.out"
const val DEFAULT_GAME_PACKAGE = "com.kurogame.wutheringwaves.global"

val EngineJson = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
    coerceInputValues = true
    isLenient = true
}

@Serializable
data class Hello(
    val version: String = "",
    val versionCode: Int = 0,
    val pid: Int = 0,
    val apk: String = "",
    val apkMtime: Long = 0,
)

@Serializable
data class EngineState(
    val version: String = "",
    val paused: Boolean = false,
    val currentTask: String? = null,
    val capture: CaptureInfo? = null,
    val game: GameInfo? = null,
    val tasks: List<TaskInfo> = emptyList(),
    val globalConfigs: List<GlobalConfig> = emptyList(),
) {
    val oneTimeTasks: List<TaskInfo> get() = tasks.filter { !it.isTrigger }
    val triggerTasks: List<TaskInfo> get() = tasks.filter { it.isTrigger }
    fun task(id: String?): TaskInfo? = id?.let { tid -> tasks.firstOrNull { it.id == tid } }
}

@Serializable
data class CaptureInfo(
    val width: Int = 0,
    val height: Int = 0,
    val display: String? = null,
    val fps: Double = 0.0,
)

@Serializable
data class GameInfo(
    @SerialName("package") val packageName: String? = null,
    val inFront: Boolean = false,
)

@Serializable
data class TaskInfo(
    val id: String,
    val name: String = id,
    val description: String = "",
    val group: String? = null,
    /** ok-wuthering-waves `icons/tasks` name (`self.icon`), see ui.TaskArt. */
    val icon: String? = null,
    val type: String = "onetime",
    /** ok-script `support_schedule_task`. */
    val schedulable: Boolean = false,
    val enabled: Boolean = false,
    val status: String = "",
    val info: JsonObject = JsonObject(emptyMap()),
    val config: JsonObject = JsonObject(emptyMap()),
    val configDefaults: JsonObject = JsonObject(emptyMap()),
    val configDescription: JsonObject = JsonObject(emptyMap()),
    val configType: Map<String, ConfigType> = emptyMap(),
) {
    val isTrigger: Boolean get() = type == "trigger"
}

@Serializable
data class GlobalConfig(
    val name: String,
    val description: String = "",
    val config: JsonObject = JsonObject(emptyMap()),
    val configDefaults: JsonObject = JsonObject(emptyMap()),
    val configDescription: JsonObject = JsonObject(emptyMap()),
    val configType: Map<String, ConfigType> = emptyMap(),
)

@Serializable
data class ConfigType(
    val type: String = "",
    val options: List<String> = emptyList(),
    val min: Double? = null,
    val max: Double? = null,
    /** ok-script `sub_configs`: option value -> keys shown below this option while it has that value. */
    val subConfigs: Map<String, List<String>> = emptyMap(),
)

@Serializable
data class LogLine(
    val time: Long = 0,
    val level: String = "INFO",
    val tag: String = "",
    val message: String = "",
) {
    /** Local sequence number, used as a stable list key. */
    @kotlinx.serialization.Transient
    var seq: Long = 0
}

/** Basic Options › Enable Blur: patches (PNG, frame coordinates) the app shows over the game (`blur` event). */
@Serializable
data class BlurPatch(val x: Int = 0, val y: Int = 0, val width: Int = 0, val height: Int = 0, val png: String = "")

@Serializable
data class BlurEvent(val width: Int = 0, val height: Int = 0, val patches: List<BlurPatch> = emptyList())

@Serializable
data class EngineNotification(
    val title: String = "",
    val message: String = "",
    val error: Boolean = false,
    /** false: a short message (ok-script toast), removed after a few seconds. */
    val tray: Boolean = true,
)

@Serializable
data class InfoEvent(val task: String, val info: JsonObject = JsonObject(emptyMap()))

@Serializable
data class Screenshot(val jpeg: String, val width: Int = 0, val height: Int = 0)

class EngineException(message: String) : Exception(message)

/** Human readable representation of a dynamic JSON value (info panel, descriptions). */
fun JsonElement.displayString(): String = when (this) {
    is JsonNull -> "–"
    is JsonPrimitive -> contentOrNull ?: "–"
    is JsonArray -> joinToString(", ") { it.displayString() }
    is JsonObject -> entries.joinToString(", ") { "${it.key}: ${it.value.displayString()}" }
}

/** Kind of an editable config value, derived from its default (or current) value. */
enum class ValueKind { Bool, Int, Double, Text, StringList, Unknown }

fun JsonElement?.valueKind(): ValueKind = when (this) {
    null, is JsonNull -> ValueKind.Unknown
    is JsonArray -> ValueKind.StringList
    is JsonObject -> ValueKind.Unknown
    is JsonPrimitive -> when {
        isString -> ValueKind.Text
        booleanOrNull != null -> ValueKind.Bool
        content.any { it == '.' || it == 'e' || it == 'E' } -> ValueKind.Double
        content.toLongOrNull() != null -> ValueKind.Int
        else -> ValueKind.Double
    }
}
