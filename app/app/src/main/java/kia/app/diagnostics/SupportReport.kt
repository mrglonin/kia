package kia.app.diagnostics

import android.content.Context
import android.os.Build
import kia.app.core.StateStore
import kia.app.core.settings.AppSettings
import kia.app.navigation.domain.DirectSupportTrace
import kia.app.protocol.adapter.AdapterGateway
import kia.app.protocol.adapter.AdapterSessionInfo
import org.json.JSONArray
import org.json.JSONObject

/** Explicit user-generated draft. No files, network, device ID or persisted adapter identity. */
object SupportReport {
    private val uuidV4 = Regex("[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}")
    private val version = Regex("[A-Za-z0-9][A-Za-z0-9._+-]{0,31}")
    private val uidFormat = Regex("[0-9A-F]{24}")
    private val firmwareFormat = Regex("(BASE )?(CAN|2CAN35) [0-9A-F]{2}\\.[0-9A-F]{2}")
    private val topics = setOf("general", "media", "nav", "usb")
    const val MAX_BYTES = 48 * 1024

    @JvmStatic fun build(context: Context, topic: String, id: String): JSONObject {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        val name = info.versionName?.takeIf { version.matches(it) } ?: "unknown"
        val appVersion = "$name (${info.longVersionCode})"
        val snapshot = buildList {
            addAll(AndroidSupportSnapshot.events(context))
            if (topic == "media" || topic == "general") addAll(MediaSupportTrace.snapshot(extended = topic == "media"))
            if (topic == "media") add(kia.app.media.domain.RadioDirectory.diagnostic())
            if (topic == "nav" || topic == "general") {
                addAll(DirectSupportTrace.snapshot())
                if (AppSettings.navSourceMode(context) == AppSettings.NAV_SOURCE_DIRECT)
                    add(DirectSupportTrace.speedLimitSnapshot())
            }
        }
        return assemble(topic, id, AdapterGateway.currentSessionInfo(), appVersion, Build.VERSION.SDK_INT,
            StateStore.media().playing, StateStore.navigation().active, snapshot)
    }

    internal fun assemble(topic: String, id: String, adapter: AdapterSessionInfo, appVersion: String,
                          api: Int, playing: Boolean, navActive: Boolean, snapshot: List<String> = emptyList()): JSONObject {
        require(topic in topics && uuidV4.matches(id)) { "Некорректная тема или номер отчёта" }
        val uid = adapter.uid?.takeIf { adapter.usbConnected && uidFormat.matches(it) }
        val firmware = adapter.firmware?.takeIf { adapter.usbConnected && firmwareFormat.matches(it) }
        val events = JSONArray()
        // Keep the manual snapshot even when a noisy adapter has filled the event history.
        val facts = snapshot.filter { it.length in 1..150 && it.none(Char::isISOControl) }.take(40)
        for (line in SupportEvents.snapshot(topic, 150 - facts.size)) events.put(line)
        for (line in facts) events.put(line)
        val report = JSONObject()
            .put("schema", 1).put("id", id).put("topic", topic)
            .put("adapter_uid", uid ?: JSONObject.NULL).put("firmware", firmware ?: JSONObject.NULL)
            .put("app_version", appVersion).put("android_api", api).put("usb_connected", adapter.usbConnected)
            .put("media_playing", playing).put("nav_active", navActive).put("events", events)
        // All projected events use short ASCII tokens. Retain recent entries if the format grows.
        while (report.toString().toByteArray(Charsets.UTF_8).size > MAX_BYTES) {
            check(events.length() > 0) { "Слишком большой отчёт" }
            events.remove(0)
        }
        return report
    }
}
