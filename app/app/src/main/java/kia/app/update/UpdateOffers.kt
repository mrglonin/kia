package kia.app.update

import android.content.Context
import kia.app.core.model.UpdateState
import java.security.MessageDigest

/** Refusals and announcements belong to one component and release, independently of the selected navigator. */
internal object UpdateOffers {
    private const val STORE = "KiaUpdateOffers"
    fun versionKey(state: UpdateState, app: Boolean): String {
        val value = if (app) Regex("(?i)^kia_(\\d+)(?:_|\\.)").find(state.appAsset)?.groupValues?.get(1)
            ?: state.appSha256 else state.navigatorVersion.ifBlank { state.navigatorFingerprint }
        return if (value.isBlank()) "" else (if (app) "kia/" else "navigator/") +
            MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    }
    private fun marked(context: Context, state: UpdateState, app: Boolean, kind: String): Boolean {
        val key = versionKey(state, app)
        return key.isNotEmpty() && context.getSharedPreferences(STORE, Context.MODE_PRIVATE).getBoolean("$kind/$key", false)
    }
    private fun mark(context: Context, state: UpdateState, app: Boolean, kind: String) {
        val key = versionKey(state, app)
        if (key.isNotEmpty()) context.getSharedPreferences(STORE, Context.MODE_PRIVATE).edit().putBoolean("$kind/$key", true).apply()
    }
    fun isDismissed(context: Context,state: UpdateState,app: Boolean) = marked(context, state, app, "declined")
    fun dismiss(context: Context,state: UpdateState,app: Boolean) = mark(context, state, app, "declined")
    fun wasAnnounced(context: Context,state: UpdateState,app: Boolean) = marked(context, state, app, "announced")
    fun markAnnounced(context: Context,state: UpdateState,app: Boolean) = mark(context, state, app, "announced")
    fun shortNotes(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        var fenced = false
        return raw.take(8192).lineSequence().mapNotNull { line ->
            val v = line.trim()
            if (v.startsWith("```") || v.startsWith("~~~")) { fenced = !fenced; return@mapNotNull null }
            if (fenced || v.startsWith("#") || v.startsWith("<") || v.startsWith("|") || v.startsWith("![")) return@mapNotNull null
            val text = v.replace(Regex("\\[([^]\\n]+)]\\([^)]*\\)"), "$1")
                .replace(Regex("https?://\\S+"), "").replace(Regex("^[*•-]\\s+"), "")
                .replace(Regex("[`*_]"), "").filter { !it.isISOControl() && Character.getType(it) != Character.FORMAT.toInt() }
                .replace(Regex("\\s+"), " ").trim()
            text.takeIf { it.isNotBlank() }
        }.take(3).joinToString("\n").let { if (it.length <= 360) it else it.take(359).trimEnd() + "…" }
    }
}
