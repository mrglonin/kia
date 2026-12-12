package kia.app.update.mvite

import kia.app.update.NavigatorPackage
import java.net.URL
import java.util.Locale
import org.json.JSONObject

internal object MviteNavigatorCatalog {
    const val DISK = "https://disk.yandex.ru/d/UBsAv-cfoIlJ4A"
    const val FOLDER = "/Навигация"
    const val REFERENCE_SHA = "9003853708dd6e8dc8a247214bd651bbabf5fa8d1ae175991ad5061905547af4"
    const val TRUSTED_SIGNER = "167197a6b22734cb462fdc7700127f19298e20eca0ee5147c0a338c2f03be6d1"
    const val NAV_PACKAGE = NavigatorPackage.NAME
    const val MAX_SIZE = 2_147_483_647L
    private val digest = Regex("[0-9a-f]{64}")
    private val mvite = Regex("(?i)(?:^|[_. -])mvite(?:[_. -]|$)")
    private val abiToken = Regex("(?i)(?<![a-z0-9])(?:arm64-v8a|armeabi-v7a|x86_64|x86|arm64|arm)(?![a-z0-9])")
    private val knownAbis = setOf("arm64-v8a", "armeabi-v7a", "x86_64", "x86")

    data class Entry(val name: String, val path: String, val size: Long, val sha: String, val abi: String?) {
        val reference: Boolean get() = sha == REFERENCE_SHA
    }

    fun entry(item: JSONObject): Entry? {
        val name = item.optString("name")
        val path = item.optString("path")
        val sha = item.optString("sha256").lowercase(Locale.ROOT)
        val size = item.optLong("size", -1)
        if (item.optString("type") != "file" || path != "$FOLDER/$name" ||
            !Regex("(?i)^ynavi[_. -]").containsMatchIn(name) || !mvite.containsMatchIn(name) ||
            !name.endsWith(".apk", true) || name.any { it == '/' || it == '\\' || it.isISOControl() } ||
            !digest.matches(sha) || size !in 1..MAX_SIZE) return null
        // Generic and multi-architecture labels such as ARM_X86 need inspection of the APK libraries.
        val abi = abiToken.findAll(name).map { it.value.lowercase(Locale.ROOT) }
            .toSet().singleOrNull()?.takeIf { it in knownAbis }
        return Entry(name, path, size, sha, abi)
    }

    fun allowedUrl(url: URL): Boolean {
        val host = url.host.lowercase(Locale.ROOT)
        return url.protocol == "https" && url.userInfo == null && url.port in listOf(-1, 443) &&
            listOf("yandex.ru", "yandex.net", "yandex.com", "yastatic.net").any { host == it || host.endsWith(".$it") }
    }

    /** Only a fully verified cloud download can be resumed, including after Android settings. */
    fun canResume(fromCatalog: Boolean, storedSha: String?, storedSize: Long, sha: String, size: Long): Boolean =
        fromCatalog && digest.matches(sha) && size in 1..MAX_SIZE && storedSha == sha && storedSize == size

    fun verifiedName(sha: String): String {
        require(digest.matches(sha)) { "Некорректная контрольная сумма APK." }
        return "mvite-navigator-$sha.apk"
    }

    fun isVerifiedName(name: String): Boolean = Regex("mvite-navigator-[0-9a-f]{64}\\.apk").matches(name)

    fun archiveIdentityError(packageName: String?, signerSha: String?): String? = when {
        packageName != NAV_PACKAGE -> "APK содержит другое приложение. Установка отменена."
        signerSha != TRUSTED_SIGNER -> "Подпись APK отличается от эталонной сборки MVite. Установка отменена."
        else -> null
    }

    fun compatibilityError(installedSignerMatches: Boolean, installedVersion: Long, proposedVersion: Long): String? =
        when {
            !installedSignerMatches -> "Установленный Навигатор подписан другим сертификатом. Android не сможет обновить его этим APK."
            installedVersion > proposedVersion -> "Установленный Навигатор новее выбранной версии. Понижение версии не выполняется."
            else -> null
        }
}
