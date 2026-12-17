package com.mariaray.shared.platform

import platform.Foundation.NSHomeDirectory
import kotlin.experimental.ExperimentalNativeApi

@OptIn(ExperimentalNativeApi::class)
actual object PlatformSupport {
    actual val kind: PlatformKind = PlatformKind.IOS
    actual val osName: String = "iOS"
    actual val archName: String = kotlin.native.Platform.cpuArchitecture.name
    actual val supportsSystemVpn: Boolean = true
    actual val supportsSystemProxy: Boolean = false
    actual val supportsCoreSubprocess: Boolean = false

    actual fun defaultDataDir(): String = "${NSHomeDirectory()}/Documents/MariaRay"
}
