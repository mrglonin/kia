package kia.app.update

import android.content.pm.PackageInfo
import java.security.MessageDigest

/** YNK, mVite и прежний Яндекс 7.10 занимают один пакет. Правила принятия APK у каждого свои. */
internal object NavigatorPackage {
    const val NAME = "ru.yandex.yandexnavi"

    fun signer(info: PackageInfo): String? {
        val cert = info.signingInfo?.apkContentsSigners?.singleOrNull()?.toByteArray() ?: return null
        return MessageDigest.getInstance("SHA-256").digest(cert).joinToString("") { "%02x".format(it) }
    }
}
