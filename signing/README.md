# Official Kia APK signing

Starting with 23.40 (394), official `kia.app` releases use a private RSA 4096 key. The same signed APK is distributed to users and integration partners. Only the public certificate and proof of rotation are in this checkout.

| Item | Value |
| --- | --- |
| Android package | `kia.app` |
| Current certificate SHA-256 | `6742cd754c4a79b18fd59678d6aa0940aef7f7fdab1655a83bcc835b94fc3df1` |
| Public certificate | [kia-release-cert.pem](kia-release-cert.pem) |
| Public proof of rotation | [kia-release.lineage](kia-release.lineage) |
| Legacy certificate through 393 | `72631978082200032bd33700f86195786e63a5ddb43166d186baa934c0942ca7` |

## Verifying the app

Use Android Build Tools 37 to inspect a downloaded APK. Use the **current signer** shown by this command for a recipient allowlist.

```sh
apksigner verify --verbose --print-certs kia_394_sunroof.apk
```

On Android 10 and later request `GET_SIGNING_CERTIFICATES` and compare the SHA-256 of the single `signingInfo.apkContentsSigners` certificate. The deprecated `GET_SIGNATURES` may return the legacy certificate for compatibility. Do not authorize a recipient using the signing history, the old public certificate or the SHA-256 of the APK file. The file hash changes with each release.

Kia supports Android 10 and later. Official APKs use APK Signature Scheme v3 on all supported devices. The proof of rotation permits the new signer to inherit the installed application’s data. The previous signer has only the installed-data capability in this lineage. Its shared UID, signature permission, rollback and authenticator capabilities are disabled.

## Building

Public Gradle builds produce an unsigned release APK without the optional publisher-authorized decoder. Keep private integration sources and release key material outside this repo. Before an official build the release maintainer sets `KIA_MVITE_PRIVATE_SRC` to the directory containing the approved `main/` and `test/` sources. Run the release tests and lint, build the unsigned APK, then use `tools/sign-kia-release.py UNSIGNED_APK OUTPUT_APK`. This command requires the private keystore and verifies the current signer and APK alignment. CI needs no release credentials.

Keep an encrypted backup of the keystore and a separately recoverable password. For future Play distribution, review [Play App Signing](https://developer.android.com/studio/publish/app-signing) and supply the same app signing key during first enrollment if the GitHub and Play installs must share a certificate. A Play upload key has a separate purpose.
