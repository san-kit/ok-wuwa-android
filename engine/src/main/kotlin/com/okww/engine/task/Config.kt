package com.okww.engine.task

import com.okww.engine.core.Log
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import java.io.File

/** UI hint for a config key (ok-script config_type). */
data class ConfigType(
    val type: String, // "drop_down", "multi_selection", "text_edit", "hidden"
    val options: List<String> = emptyList(),
    val min: Double? = null,
    val max: Double? = null,
    /** ok-script `sub_configs`: keys shown (right below this one) only while this option has the given value. */
    val subConfigs: Map<String, List<String>> = emptyMap(),
)

/**
 * A persisted, type-checked config map: `<folder>/<name>.json`.
 * Keys not in defaults are dropped; values with a different type are reset to the default.
 * Keys starting with '_' are internal (hidden in the UI).
 */
class Config(
    val name: String,
    defaults: Map<String, Any?>,
    private val folder: File?,
    private val validator: ((String, Any?) -> String?)? = null,
) {
    val defaults: LinkedHashMap<String, Any?> = LinkedHashMap(defaults)
    private val values = LinkedHashMap<String, Any?>()
    private val file get() = folder?.let { File(it, "$name.json") }

    init {
        load()
    }

    @Synchronized
    fun load() {
        values.clear()
        values.putAll(defaults)
        val f = file ?: return
        if (!f.exists()) {
            save(); return
        }
        var changed = false
        try {
            val obj = Json.parseToJsonElement(f.readText()) as? JsonObject
            if (obj == null) changed = true else {
                for ((k, def) in defaults) {
                    val el = obj[k]
                    if (el == null) {
                        changed = true; continue
                    }
                    val v = fromJson(el, def)
                    if (v == null && def != null) {
                        changed = true; continue
                    }
                    if (validator?.invoke(k, v) != null) {
                        changed = true; continue
                    }
                    values[k] = v
                }
                if (obj.keys.any { it !in defaults }) changed = true
            }
        } catch (t: Throwable) {
            Log.w("Config", "Corrupt config $name, resetting: $t")
            changed = true
        }
        if (changed) save()
    }

    @Synchronized
    fun save() {
        val f = file ?: return
        try {
            f.parentFile?.mkdirs()
            f.writeText(prettyJson.encodeToString(JsonElement.serializer(), toJson()))
        } catch (t: Throwable) {
            Log.e("Config", "Failed to save config $name", t)
        }
    }

    @Synchronized
    fun toJson(): JsonObject = JsonObject(values.mapValues { toJsonElement(it.value) })

    @Synchronized
    fun snapshot(): Map<String, Any?> = LinkedHashMap(values)

    @Synchronized
    operator fun get(key: String): Any? = values[key]

    /** Sets and persists; returns an error message if the value is rejected. */
    @Synchronized
    fun trySet(key: String, value: Any?): String? {
        if (key !in defaults) return "unknown key $key"
        val def = defaults[key]
        val coerced = coerce(value, def) ?: return "invalid type for $key"
        validator?.invoke(key, coerced)?.let { return it }
        if (values[key] != coerced) {
            values[key] = coerced
            save()
        }
        return null
    }

    operator fun set(key: String, value: Any?) {
        trySet(key, value)?.let { Log.w("Config", "$name.$key: $it") }
    }

    fun getBool(key: String) = this[key] as? Boolean ?: (defaults[key] as? Boolean ?: false)
    fun getInt(key: String) = (this[key] as? Number)?.toInt() ?: (defaults[key] as? Number)?.toInt() ?: 0
    fun getDouble(key: String) = (this[key] as? Number)?.toDouble() ?: (defaults[key] as? Number)?.toDouble() ?: 0.0
    fun getString(key: String) = this[key] as? String ?: (defaults[key] as? String ?: "")

    @Suppress("UNCHECKED_CAST")
    fun getList(key: String): List<String> = (this[key] as? List<String>) ?: (defaults[key] as? List<String>) ?: emptyList()

    fun keys(): Set<String> = defaults.keys

    @Synchronized
    fun resetToDefaults() {
        values.clear(); values.putAll(defaults); save()
    }

    companion object {
        val prettyJson = Json { prettyPrint = true }

        fun toJsonElement(v: Any?): JsonElement = when (v) {
            null -> JsonNull
            is Boolean -> JsonPrimitive(v)
            is Number -> JsonPrimitive(v)
            is String -> JsonPrimitive(v)
            is Iterable<*> -> JsonArray(v.map { toJsonElement(it) })
            is Map<*, *> -> JsonObject(v.entries.associate { it.key.toString() to toJsonElement(it.value) })
            else -> JsonPrimitive(v.toString())
        }

        /** Converts JSON into the type of [def]; null if incompatible. */
        fun fromJson(el: JsonElement, def: Any?): Any? = when (def) {
            is Boolean -> (el as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull
            is Int -> (el as? JsonPrimitive)?.takeIf { !it.isString && it.booleanOrNull == null }?.let { p ->
                p.longOrNull?.toInt() ?: p.doubleOrNull?.takeIf { it == Math.floor(it) }?.toInt()
            }
            is Long -> (el as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull
            is Double, is Float -> (el as? JsonPrimitive)?.takeIf { !it.isString && it.booleanOrNull == null }?.doubleOrNull
            is String -> (el as? JsonPrimitive)?.takeIf { it.isString }?.content
            is List<*> -> (el as? JsonArray)?.map { (it as? JsonPrimitive)?.content ?: it.toString() }
            null -> jsonToAny(el)
            else -> jsonToAny(el)
        }

        fun jsonToAny(el: JsonElement): Any? = when (el) {
            is JsonNull -> null
            is JsonPrimitive -> if (el.isString) el.content else el.booleanOrNull ?: el.longOrNull ?: el.doubleOrNull
            is JsonArray -> el.map { jsonToAny(it) }
            is JsonObject -> el.mapValues { jsonToAny(it.value) }
        }

        /** Coerce an incoming value (e.g. from the UI) to the default's type. */
        fun coerce(value: Any?, def: Any?): Any? = when (def) {
            is Boolean -> when (value) {
                is Boolean -> value; is String -> value.toBooleanStrictOrNull(); else -> null
            }
            is Int -> when (value) {
                is Boolean -> null; is Number -> value.toInt(); is String -> value.trim().toIntOrNull() ?: value.trim().toDoubleOrNull()?.toInt(); else -> null
            }
            is Long -> when (value) {
                is Number -> value.toLong(); is String -> value.trim().toLongOrNull(); else -> null
            }
            is Double, is Float -> when (value) {
                is Boolean -> null; is Number -> value.toDouble(); is String -> value.trim().toDoubleOrNull(); else -> null
            }
            is String -> value?.toString()
            is List<*> -> when (value) {
                is Iterable<*> -> value.map { it.toString() }; is String -> value.split(',').map { it.trim() }.filter { it.isNotEmpty() }; else -> null
            }
            null -> value
            else -> value
        }
    }
}

/** A global config group (ok-script ConfigOption). */
data class ConfigOption(
    val name: String,
    val defaults: Map<String, Any?>,
    val description: String = "",
    val configDescription: Map<String, String> = emptyMap(),
    val configType: Map<String, ConfigType> = emptyMap(),
)

class GlobalConfig(private val folder: File?) {
    private val options = LinkedHashMap<String, ConfigOption>()
    private val configs = LinkedHashMap<String, Config>()

    fun register(option: ConfigOption): Config {
        options[option.name] = option
        return configs.getOrPut(option.name) { Config(option.name, option.defaults, folder) }
    }

    fun get(name: String): Config = configs[name]
        ?: configs.values.firstOrNull { name in it.keys() }
        ?: throw IllegalStateException("Can not find global config $name")

    fun all(): List<Pair<ConfigOption, Config>> = options.values.map { it to configs[it.name]!! }
}
