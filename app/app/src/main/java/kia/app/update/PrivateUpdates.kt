package kia.app.update

import java.security.MessageDigest
import org.json.JSONObject

/**
 * Сборки только для отдельных адаптеров. В общем манифесте лежит не ID, а его SHA-256, и сравнение идёт
 * на устройстве: ID никуда не отправляется. Это выбор получателя, а не защита: файл по ссылке открыт всем.
 */
internal object PrivateUpdates {
    private val uidFormat = Regex("[0-9A-F]{24}")

    fun key(uid: String?): String {
        val clean = uid.orEmpty().trim().uppercase()
        if (!uidFormat.matches(clean) || clean.toSet().size == 1) return ""
        return MessageDigest.getInstance("SHA-256").digest("kia-update:$clean".toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }

    /** Блок [name] для этого адаптера или общий, если он новее либо личного нет. */
    fun select(manifest: JSONObject, name: String, key: String): JSONObject? {
        val shared = manifest.optJSONObject(name)
        if (key.isEmpty()) return shared
        val list = manifest.optJSONArray("private") ?: return shared
        val own = (0 until list.length()).mapNotNull { list.optJSONObject(it) }
            .filter { it.optString("adapter") == key }.mapNotNull { it.optJSONObject(name) }
            .maxByOrNull { it.optInt("version_code") } ?: return shared
        return if (shared == null || own.optInt("version_code") > shared.optInt("version_code")) own else shared
    }
}
