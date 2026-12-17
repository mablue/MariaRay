package com.mariaray.shared.platform

import java.io.File

actual object PlatformSupport {
    actual val kind: PlatformKind = PlatformKind.ANDROID
    actual val osName: String = "Android"
    actual val archName: String = System.getProperty("os.arch") ?: "arm64"
    actual val supportsSystemVpn: Boolean = true
    actual val supportsSystemProxy: Boolean = false
    actual val supportsCoreSubprocess: Boolean = true

    actual fun defaultDataDir(): String =
        File(System.getProperty("java.io.tmpdir") ?: "/data/local/tmp", "mariaray").apply {
            mkdirs()
        }.absolutePath
}
