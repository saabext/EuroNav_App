package org.json

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

class JSONException(message: String) : Exception(message)

class JSONObject private constructor(private val data: JsonObject) {
    constructor() : this(JsonObject(emptyMap()))
    constructor(text: String) : this(Json.parseToJsonElement(text) as? JsonObject ?: throw JSONException("Nem objektum"))

    private fun value(name: String): JsonPrimitive? = (data[name] as? JsonPrimitive)?.takeIf { it !is JsonNull }
    private fun missing(name: String): Nothing = throw JSONException("Nincs ilyen mező: $name")

    fun has(name: String): Boolean = name in data
    fun isNull(name: String): Boolean = data[name].let { it == null || it is JsonNull }
    fun keys(): Iterator<String> = data.keys.iterator()
    fun getDouble(name: String): Double = value(name)?.doubleOrNull ?: missing(name)
    fun optDouble(name: String, fallback: Double = Double.NaN): Double = value(name)?.doubleOrNull ?: fallback
    fun optInt(name: String, fallback: Int = 0): Int = value(name)?.let { it.intOrNull ?: it.doubleOrNull?.toInt() } ?: fallback
    fun getInt(name: String): Int = value(name)?.let { it.intOrNull ?: it.doubleOrNull?.toInt() } ?: missing(name)
    fun optLong(name: String, fallback: Long = 0): Long = value(name)?.let { it.longOrNull ?: it.doubleOrNull?.toLong() } ?: fallback
    fun optBoolean(name: String, fallback: Boolean = false): Boolean = value(name)?.booleanOrNull ?: fallback
    fun getString(name: String): String = value(name)?.content ?: missing(name)
    fun optString(name: String, fallback: String = ""): String = value(name)?.content ?: fallback
    fun optJSONObject(name: String): JSONObject? = of(data[name])
    fun getJSONObject(name: String): JSONObject = of(data[name]) ?: missing(name)
    fun optJSONArray(name: String): JSONArray? = (data[name] as? JsonArray)?.let { JSONArray(it) }

    companion object {
        internal fun of(element: JsonElement?): JSONObject? = (element as? JsonObject)?.let { JSONObject(it) }
    }
}

class JSONArray internal constructor(private val data: JsonArray) {
    constructor(text: String) : this(Json.parseToJsonElement(text) as? JsonArray ?: throw JSONException("Nem tömb"))

    fun length(): Int = data.size
    fun getJSONObject(index: Int): JSONObject = JSONObject.of(data.getOrNull(index)) ?: throw JSONException("Nincs ilyen elem: $index")
    fun getString(index: Int): String = (data.getOrNull(index) as? JsonPrimitive)?.content ?: throw JSONException("Nincs ilyen elem: $index")
}
