package com.mariaray.shared.platform

enum class PlatformKind {
    ANDROID,
    WINDOWS,
    LINUX,
    MACOS,
    IOS
}

expect object PlatformSupport {
    val kind: PlatformKind
    val osName: String
    val archName: String
    val supportsSystemVpn: Boolean
    val supportsSystemProxy: Boolean
    val supportsCoreSubprocess: Boolean
    fun defaultDataDir(): String
}
