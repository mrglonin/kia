package kia.app.update

import kia.app.navigation.capture.MvitePartnerRelayReceiver as Relay
import org.json.JSONObject

internal data class MviteServiceRelease(
    val url: String,
    val sha256: String,
    val size: Long,
    val versionCode: Long,
    val versionName: String,
) {
    companion object {
        const val CATALOG =
            "https://raw.githubusercontent.com/mrglonin/kia/main/updates/mvite-publisher.json"
        const val MIN_MARKER = 2

        @JvmStatic
        fun parse(json: JSONObject): MviteServiceRelease? {
            require(
                json.getInt("schema") == 1 &&
                    json.getString("package") == Relay.PARTNER_PACKAGE &&
                    json.getString("certificate_sha256") == Relay.CERT_SHA256 &&
                    json.getString("marker") == Relay.SERVICE_METADATA &&
                    json.getInt("marker_min") == MIN_MARKER
            ) {
                "Каталог не предназначен для сервиса издателя Kia Navi."
            }
            if (json.getString("status") == "awaiting_publisher") return null
            require(json.getString("status") == "published") { "Неизвестное состояние выпуска." }
            val code = json.getLong("version_code")
            val name = json.getString("version_name")
            val size = json.getLong("size")
            val sha = json.getString("sha256")
            val url = json.getString("download_url")
            require(
                code in 1..Int.MAX_VALUE.toLong() &&
                    name.isNotBlank() &&
                    name.length <= 80 &&
                    size in 1..256L * 1024 * 1024 &&
                    sha.matches(Regex("[0-9a-f]{64}")) &&
                    (url ==
                        "https://github.com/mrglonin/kia/releases/download/mvite-publisher-v${code}/kia-mvite-service-${code}.apk" ||
                        url ==
                            "https://raw.githubusercontent.com/mrglonin/kia/main/updates/mvite/kia-mvite-service-${code}.apk")
            ) {
                "Описание подписанного выпуска не прошло проверку."
            }
            return MviteServiceRelease(url, sha, size, code, name)
        }
    }
}

internal enum class PublisherInstall {
    ABSENT,
    SERVICE,
    ORIGINAL,
    OTHER,
}

internal object PublisherServiceIdentity {
    @JvmStatic
    fun kind(present: Boolean, author: Boolean, marker: Int, code: Long): PublisherInstall =
        when {
            !present -> PublisherInstall.ABSENT
            !author -> PublisherInstall.OTHER
            marker == 0 -> PublisherInstall.ORIGINAL
            marker >= MviteServiceRelease.MIN_MARKER && code > 0L -> PublisherInstall.SERVICE
            else -> PublisherInstall.OTHER
        }
}
