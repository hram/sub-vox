package dev.hram.subvox

import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject

/** Stateless Streamable HTTP MCP dispatch adapted from mobile-ledger. */
internal class McpEndpoint(
    private val activity: MainActivity,
    private val onMain: (() -> JSONObject) -> JSONObject,
) {
    fun handle(request: JSONObject): JSONObject? {
        val id = request.opt("id") ?: JSONObject.NULL
        fun reply(key: String, value: JSONObject) =
            JSONObject().put("jsonrpc", "2.0").put("id", id).put(key, value)
        fun error(code: Int, message: String) =
            reply("error", JSONObject().put("code", code).put("message", message))

        val method = request.optString("method")
        if (request.optString("jsonrpc") != "2.0" || method.isEmpty()) return error(-32600, "Invalid Request")
        if (!request.has("id")) return null
        return when (method) {
            "initialize" -> {
                val requested = request.optJSONObject("params")?.optString("protocolVersion")
                val version = requested?.takeIf { it in setOf("2025-03-26", "2025-06-18", "2025-11-25") } ?: "2025-06-18"
                reply("result", JSONObject().put("protocolVersion", version)
                    .put("capabilities", JSONObject().put("tools", JSONObject()))
                    .put("serverInfo", JSONObject().put("name", "sub-vox").put("version", "0.1.0")))
            }
            "ping" -> reply("result", JSONObject())
            "tools/list" -> reply("result", JSONObject().put("tools", tools()))
            "tools/call" -> {
                val params = request.optJSONObject("params") ?: return error(-32602, "Missing params")
                val name = params.optString("name")
                if (name !in toolNames) return error(-32602, "Unknown tool")
                reply("result", call(name, params.optJSONObject("arguments") ?: JSONObject()))
            }
            else -> error(-32601, "Method not found")
        }
    }

    private fun tools(): JSONArray = JSONArray()
        .put(tool("status", "Get camera, subtitle region, and speech readiness"))
        .put(tool("preview", "Get the current upright camera frame as JPEG"))
        .put(tool("set_region", "Set the subtitle rectangle in normalized upright image coordinates",
            "x" to "number", "y" to "number", "w" to "number", "h" to "number"))
        .put(tool("set_reading", "Start or stop subtitle speech", "active" to "boolean"))
        .put(tool("set_lens", "Select the back or front camera", "lens" to "string"))
        .put(tool("focus", "Focus at the subtitle region or lock the current lens position", "lock" to "boolean"))
        .put(tool("set_torch", "Enable or disable the camera torch", "enabled" to "boolean"))

    private fun tool(name: String, description: String, vararg fields: Pair<String, String>): JSONObject {
        val properties = JSONObject()
        fields.forEach { (key, type) -> properties.put(key, JSONObject().put("type", type)) }
        val schema = JSONObject().put("type", "object").put("properties", properties)
            .put("required", JSONArray(fields.map { it.first })).put("additionalProperties", false)
        return JSONObject().put("name", name).put("description", description).put("inputSchema", schema)
    }

    private fun call(name: String, args: JSONObject): JSONObject = try {
        if (name == "preview") {
            val jpeg = checkNotNull(activity.jpeg()) { "Кадр камеры пока недоступен" }
            content(JSONObject().put("type", "image").put("mimeType", "image/jpeg")
                .put("data", Base64.encodeToString(jpeg, Base64.NO_WRAP)))
        } else {
            val value = onMain { when (name) {
                "set_region" -> { activity.setRegion(Region.parse(args)); activity.state() }
                "set_reading" -> { activity.setReading(args.get("active") as Boolean); activity.state() }
                "set_lens" -> { activity.setLens(requireNotNull(Lens.parse(args.getString("lens")))); activity.state() }
                "set_torch" -> { activity.setTorch(args.get("enabled") as Boolean); activity.state() }
                "focus" -> {
                    val (code, response) = activity.focus(args.get("lock") as Boolean)
                    check(code == 202) { response.optString("error") }
                    response
                }
                else -> activity.state()
            } }
            content(JSONObject().put("type", "text").put("text", value.toString()))
        }
    } catch (e: Exception) {
        content(JSONObject().put("type", "text").put("text", e.message ?: "Не удалось выполнить команду"), true)
    }

    private fun content(item: JSONObject, isError: Boolean = false) =
        JSONObject().put("content", JSONArray().put(item)).put("isError", isError)

    private companion object {
        val toolNames = setOf("status", "preview", "set_region", "set_reading", "set_lens", "focus", "set_torch")
    }
}

