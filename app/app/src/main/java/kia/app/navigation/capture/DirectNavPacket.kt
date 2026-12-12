package kia.app.navigation.capture

import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener

/** Единственный разбор сообщения до передачи декодеру. Поля JSON доступны только для чтения. */
internal class DirectNavPacket private constructor(
    val name: String,
    val json: JSONObject,
    val raw: String,
    val depth: Int,
) {
    companion object {
        private val eventName = Regex("[A-Za-z][A-Za-z0-9_.-]{0,95}")

        fun parse(raw: String?, maxChars: Int = 65_536, maxDepth: Int = 32): DirectNavPacket? {
            if (raw.isNullOrEmpty() || raw.length > maxChars || raw.indexOf('\u0000') >= 0) return null
            // Ограничиваем вложенность до рекурсивного разбора, включая незнакомые поля.
            var depth = 0
            var peak = 0
            var quoted = false
            var escaped = false
            for (c in raw) {
                if (quoted) {
                    if (escaped) escaped = false else if (c == '\\') escaped = true else if (c == '"') quoted = false
                } else when (c) {
                    '"' -> quoted = true
                    '{', '[' -> {
                        if (++depth > maxDepth) return null
                        peak = maxOf(peak, depth)
                    }
                    '}', ']' -> if (--depth < 0) return null
                }
            }
            if (depth != 0 || quoted) return null
            return try {
                val tokens = JSONTokener(raw)
                val json = tokens.nextValue() as? JSONObject ?: return null
                if (tokens.nextClean() != '\u0000') return null
                val name = json.opt("event") as? String ?: return null
                if (!eventName.matches(name)) return null
                DirectNavPacket(name, json, raw, peak)
            } catch (_: JSONException) { null }
        }
    }
}
