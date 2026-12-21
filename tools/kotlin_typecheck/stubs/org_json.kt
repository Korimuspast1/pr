package org.json

class JSONObject {
    constructor()
    constructor(json: String)
    fun put(name: String, value: Boolean): JSONObject = this
    fun put(name: String, value: Int): JSONObject = this
    fun put(name: String, value: Long): JSONObject = this
    fun put(name: String, value: Double): JSONObject = this
    fun put(name: String, value: String?): JSONObject = this
    fun put(name: String, value: Any?): JSONObject = this
    fun put(name: String, value: JSONArray): JSONObject = this
    fun put(name: String, value: JSONObject): JSONObject = this
    fun getString(name: String): String = ""
    fun optString(name: String): String = ""
    fun optString(name: String, fallback: String): String = fallback
    fun getInt(name: String): Int = 0
    fun optInt(name: String): Int = 0
    fun optInt(name: String, fallback: Int): Int = fallback
    fun optBoolean(name: String): Boolean = false
    fun optBoolean(name: String, fallback: Boolean): Boolean = fallback
    fun getJSONObject(name: String): JSONObject = JSONObject()
    fun optJSONObject(name: String): JSONObject? = null
    fun getJSONArray(name: String): JSONArray = JSONArray()
    fun optJSONArray(name: String): JSONArray? = null
    fun length(): Int = 0
    fun keys(): Iterator<String> = emptyList<String>().iterator()
    override fun toString(): String = "{}"
    fun toString(indent: Int): String = "{}"
}

class JSONArray {
    constructor()
    constructor(collection: Collection<Any?>)
    constructor(json: String)
    fun put(value: Boolean): JSONArray = this
    fun put(value: Int): JSONArray = this
    fun put(value: String?): JSONArray = this
    fun put(value: Any?): JSONArray = this
    fun put(value: JSONObject): JSONArray = this
    fun get(i: Int): Any? = null
    fun getString(i: Int): String = ""
    fun getInt(i: Int): Int = 0
    fun getJSONObject(i: Int): JSONObject = JSONObject()
    fun optJSONObject(i: Int): JSONObject? = null
    fun length(): Int = 0
    override fun toString(): String = "[]"
    fun toString(indent: Int): String = "[]"
}
