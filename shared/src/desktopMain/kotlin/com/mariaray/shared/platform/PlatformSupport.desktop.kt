package com.mariaray.shared.platform

import java.io.File

actual object PlatformSupport {
    private val rawOs = System.getProperty("os.name").orEmpty().lowercase()

    actual val kind: PlatformKind = when {
        rawOs.contains("win") -> PlatformKind.WINDOWS
        rawOs.contains("mac") || rawOs.contains("darwin") -> PlatformKind.MACOS
        else -> PlatformKind.LINUX
    }

    actual val osName: String = System.getProperty("os.name") ?: "Desktop"
    actual val archName: String = System.getProperty("os.arch") ?: "x86_64"
    actual val supportsSystemVpn: Boolean = false
    actual val supportsSystemProxy: Boolean = true
    actual val supportsCoreSubprocess: Boolean = true

    actual fun defaultDataDir(): String {
        val home = System.getProperty("user.home").orEmpty().ifBlank { "." }
        val base = when (kind) {
            PlatformKind.WINDOWS -> System.getenv("APPDATA")?.takeIf { it.isNotBlank() } ?: home
            PlatformKind.MACOS -> File(home, "Library/Application Support").absolutePath
            else -> return File(home, ".mariaray").apply { mkdirs() }.absolutePath
        }
        return File(base, "MariaRay").apply { mkdirs() }.absolutePath
    }
}
