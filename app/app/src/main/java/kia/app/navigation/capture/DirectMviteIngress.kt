package kia.app.navigation.capture

import android.content.Context
import android.content.pm.PackageManager
import android.content.pm.PermissionInfo
import android.os.BadParcelableException
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import java.util.concurrent.atomic.AtomicInteger
import kia.app.core.settings.AppSettings
import kia.app.protocol.adapter.AdapterGateway
import kia.app.protocol.adapter.MviteSubscriptionGrant
import org.json.JSONObject
import org.json.JSONTokener

/** Only framework identities are inputs to this policy. Intent package/extras identify no sender. */
internal object MviteSenderPolicy {
    const val PACKAGE = kia.app.update.mvite.MviteNavigatorCatalog.NAV_PACKAGE
    const val PERMISSION = "ru.yandex.yandexnavi.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION"
    const val CERT = kia.app.update.mvite.MviteNavigatorCatalog.TRUSTED_SIGNER
    private val cert = ByteArray(32) { CERT.substring(2*it, 2*it+2).toInt(16).toByte() }

    @Suppress("DEPRECATION")
    private fun currentSigner(pm: PackageManager): Boolean {
        val current = pm.getPackageInfo(PACKAGE, PackageManager.GET_SIGNING_CERTIFICATES)
            .signingInfo?.apkContentsSigners?.singleOrNull()?.toByteArray() ?: return false
        return java.security.MessageDigest.isEqual(java.security.MessageDigest.getInstance("SHA-256").digest(current), cert)
    }

    fun sameCaller(uid: Int, name: String?, installed: Int, packages: Array<String>?): Boolean =
        uid >= 0 && uid == installed && name == PACKAGE && packages?.toList() == listOf(PACKAGE)

    /** Installation alone allows the tablet compatibility path. */
    fun trustedNavigatorInstalled(pm: PackageManager): Boolean = try {
        currentSigner(pm)
    } catch (_: PackageManager.NameNotFoundException) { false } catch (_: SecurityException) { false }

    fun sender(pm: PackageManager, uid: Int, name: String?): Boolean = try {
        sameCaller(uid, name, pm.getPackageUid(PACKAGE, 0), pm.getPackagesForUid(uid)) &&
            currentSigner(pm)
    } catch (_: PackageManager.NameNotFoundException) { false } catch (_: SecurityException) { false }

    // The manifest gates delivery before onReceive, including on Android 10. Verify the installed
    // permission owner, protection flags, and actual grant too. Only the publisher's signer can send.
    fun signedPermission(pm: PackageManager): Boolean = try {
        val info = pm.getPermissionInfo(PERMISSION, 0)
        info.packageName == PACKAGE && info.protection == PermissionInfo.PROTECTION_SIGNATURE &&
            info.protectionFlags == 0 && pm.checkPermission(PERMISSION, PACKAGE) == PackageManager.PERMISSION_GRANTED &&
            currentSigner(pm)
    } catch (_: PackageManager.NameNotFoundException) { false } catch (_: SecurityException) { false }
}

/** Retains only normalized display strings for the current grant. Wire data stays inside one call. */
internal class DirectMviteHistory<G : Any> {
    data class Event(val name: String, val raw: String)
    private var owner: G? = null
    private var total = 0L
    private var lastAt = 0L
    private val fields = LinkedHashMap<String, String>()
    @Synchronized fun clear() { owner = null; total = 0; lastAt = 0; fields.clear() }
    @Synchronized fun hasEvents(): Boolean = fields.isNotEmpty()
    @Synchronized fun keep(grant: G, event: Event, now: Long = 0L) {
        if (owner != grant) clear()
        owner = grant
        total++
        lastAt = now
        fields.remove(event.name)
        if (fields.size >= 32) fields.remove(fields.keys.first())
        fields[event.name] = event.raw.take(2048).ifBlank { "нет" }
    }
    @Synchronized fun text(grant: G?, now: Long = 0L): String {
        if (owner != grant || grant == null) clear()
        if (fields.isEmpty()) return "В этом подключении ещё нет событий mVite."
        return "Принято: $total · последнее ${age(lastAt, now)}\n" + fields.entries.toList().asReversed().joinToString("\n") { (k,v) -> "$k — $v" }
    }
    companion object {
        const val LIMIT = 65_536
        internal fun age(at: Long, now: Long): String = "${((now - at).coerceAtLeast(0L)) / 1000L} с назад"
        fun event(raw: String?): Event? {
            if (raw.isNullOrEmpty() || raw.length > LIMIT || raw.indexOf('\u0000') >= 0) return null
            var depth = 0
            var quoted = false
            var escaped = false
            for (c in raw) {
                if (quoted) {
                    if (escaped) escaped = false else if (c == '\\') escaped = true else if (c == '"') quoted = false
                } else when (c) {
                    '"' -> quoted = true
                    '{', '[' -> if (++depth > 32) return null
                    '}', ']' -> if (--depth < 0) return null
                }
            }
            if (depth != 0 || quoted) return null
            return try {
                val t = JSONTokener(raw)
                val obj = t.nextValue() as? JSONObject ?: return null
                if (t.nextClean() != '\u0000') return null
                val name = obj.opt("event") as? String ?: return null
                if (!name.matches(Regex("[A-Za-z][A-Za-z0-9_.-]{0,95}"))) return null
                Event(name, raw)
            } catch (_: org.json.JSONException) { null }
        }
    }
}

internal object DirectMviteIngress {
    private val history = DirectMviteHistory<MviteSubscriptionGrant>()
    private val unattributedHistory = DirectMviteHistory<Long>()
    private val main by lazy { Handler(Looper.getMainLooper()) }
    private val queued = AtomicInteger()
    private val unverified = AtomicInteger()
    private val lastUnverified = java.util.concurrent.atomic.AtomicLong(-1L)
    private val lastVerified = java.util.concurrent.atomic.AtomicLong(-1L)
    internal fun unverified(context: Context) {
        if (!enabled(context)) return
        val now = SystemClock.elapsedRealtime()
        unverified.updateAndGet { if (it == Int.MAX_VALUE) it else it + 1 }
        lastUnverified.set(now)
    }
    private fun enabled(ctx: Context): Boolean = NavigationSourcePolicy.ingressAllowed(
        AppSettings.navigationEnabled(ctx), AppSettings.navSourceMode(ctx), NavigationSourcePolicy.SOURCE_MVITE)
    internal fun clear() {
        history.clear()
        unattributedHistory.clear()
        unverified.set(0)
        lastUnverified.set(-1L)
        lastVerified.set(-1L)
    }
    fun diagnostics(context: Context): String {
        if (!enabled(context)) { clear(); return "mVite · навигация Kia выключена" }
        val gateway = AdapterGateway.get(context)
        val grant = gateway.mviteSubscriptionGrant()
        val now = SystemClock.elapsedRealtime()
        val info = history.text(grant, now)
        val state = when {
            !gateway.usbReady() -> if (grant != null) "адаптер не подключён, маршрут читается без лицензии" else "адаптер не подключён"
            grant != null -> "лицензия активна"
            gateway.mviteSubscriptionStatus() == false -> "лицензия не активна"
            else -> "ожидание ответа адаптера"
        }
        val from = lastVerified.get()
        val rejected = lastUnverified.get()
        val status = mutableListOf("mVite · $state")
        val unattributed = unattributedHistory.text(gateway.connectionEpoch(), now)
        val hasUnattributed = unattributedHistory.hasEvents()
        if (hasUnattributed) {
            status += "Получено без подтверждения отправителя · на приборку не передаётся\n$unattributed"
        }
        if (grant != null) {
            if (history.hasEvents() || !hasUnattributed) status += info
        } else if (from >= 0) {
            status += "Источник подтверждён ${DirectMviteHistory.age(from, now)}. Данные маршрута не читались без лицензии."
        }
        if (rejected >= 0) status += "Источник не подтверждён: ${unverified.get()} · ${DirectMviteHistory.age(rejected, now)}. Сообщения пропущены."
        return status.joinToString("\n")
    }

    fun accept(ctx: Context, raw: () -> Any?): Boolean = accept(ctx, true, raw)

    /** The tablet-only token cannot authorize a USB write, including during reconnection. */
    fun acceptUnattributed(ctx: Context, raw: () -> Any?): Boolean = accept(ctx, false, raw)

    /** Do not access verified extras/ContentValues before selection and the applicable entitlement. */
    private fun accept(ctx: Context, verified: Boolean, raw: () -> Any?): Boolean {
        if (!enabled(ctx)) return false
        val gateway = AdapterGateway.get(ctx)
        val stamp = SystemClock.elapsedRealtime()
        val epoch = gateway.connectionEpoch()
        val grant = if (verified) {
            lastVerified.set(stamp)
            gateway.mviteSubscriptionGrant() ?: return false
        } else gateway.mviteTabletGrant()
        val event = try { DirectMviteHistory.event(raw() as? String) }
            catch (_: BadParcelableException) { null } catch (_: ClassCastException) { null } ?: return false
        if (queued.incrementAndGet() > 32) { queued.decrementAndGet(); return false }
        val task = Runnable {
            try {
                if (!enabled(ctx) || SystemClock.elapsedRealtime() - stamp > 2500L) return@Runnable
                if (verified && gateway.mviteSubscriptionGrant() !== grant) return@Runnable
                if (!verified && gateway.connectionEpoch() != epoch) return@Runnable
                val update = MviteDecoder.read(event.raw)
                val routeEnded = update?.base?.let { it.kind == MviteNavigationMessage.Kind.ROUTE_ACTIVE && !it.active } == true
                val entry = if (update == null) DirectMviteHistory.Event("Прочие сообщения", "получено событие без отображения")
                    else DirectMviteHistory.Event(update.label, update.diagnosticDescription)
                if (verified) {
                    if (routeEnded) history.clear()
                    history.keep(requireNotNull(grant), entry, stamp)
                } else {
                    if (routeEnded) unattributedHistory.clear()
                    unattributedHistory.keep(epoch, entry, stamp)
                }
                if (update != null && grant != null) {
                    NavBroadcastReceiver.receiveDirect(ctx, update, grant)
                }
            } finally { queued.decrementAndGet() }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) task.run()
        else if (!main.post(task)) { queued.decrementAndGet(); return false }
        return true
    }
}
