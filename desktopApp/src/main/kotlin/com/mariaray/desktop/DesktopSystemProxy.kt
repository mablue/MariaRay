package com.mariaray.desktop

import com.mariaray.shared.platform.PlatformKind
import com.mariaray.shared.platform.PlatformSupport
import java.util.concurrent.TimeUnit

object DesktopSystemProxy {
    @Volatile var isApplied: Boolean = false
        private set
    @Volatile private var linuxMode: String = "none"

    fun enable(socksPort: Int, httpPort: Int): String = runCatching {
        when (PlatformSupport.kind) {
            PlatformKind.WINDOWS -> {
                val base = "HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\Internet Settings"
                val ok1 = execOk("reg", "add", base, "/v", "ProxyEnable", "/t", "REG_DWORD", "/d", "1", "/f")
                val ok2 = execOk("reg", "add", base, "/v", "ProxyServer", "/t", "REG_SZ", "/d", "http=127.0.0.1:$httpPort;https=127.0.0.1:$httpPort;socks=127.0.0.1:$socksPort", "/f")
                val ok3 = execOk("reg", "add", base, "/v", "ProxyOverride", "/t", "REG_SZ", "/d", "localhost;127.*;10.*;192.168.*;<local>", "/f")
                isApplied = ok1 && ok2 && ok3
                if (isApplied) "Windows System Proxy -> 127.0.0.1:$httpPort / SOCKS:$socksPort"
                else "Local proxy ready (HTTP:$httpPort / SOCKS:$socksPort) — Windows registry write blocked"
            }
            PlatformKind.MACOS -> {
                val services = listMacServices()
                var okCount = 0
                services.forEach { svc ->
                    val ok = execOk("networksetup", "-setwebproxy", svc, "127.0.0.1", httpPort.toString()) &&
                        execOk("networksetup", "-setwebproxystate", svc, "on") &&
                        execOk("networksetup", "-setsecurewebproxy", svc, "127.0.0.1", httpPort.toString()) &&
                        execOk("networksetup", "-setsecurewebproxystate", svc, "on") &&
                        execOk("networksetup", "-setsocksfirewallproxy", svc, "127.0.0.1", socksPort.toString()) &&
                        execOk("networksetup", "-setsocksfirewallproxystate", svc, "on")
                    execOk("networksetup", "-setproxybypassdomains", svc, "127.0.0.1", "localhost", "10.0.0.0/8", "192.168.0.0/16")
                    if (ok) okCount++
                }
                isApplied = okCount > 0
                if (isApplied) "macOS System Proxy enabled on $okCount/${services.size} interface(s)"
                else "SOCKS5 active on 127.0.0.1:$socksPort (HTTP:$httpPort)"
            }
            PlatformKind.LINUX -> {
                val gnomeOk = execOk("gsettings", "set", "org.gnome.system.proxy", "mode", "manual") &&
                    execOk("gsettings", "set", "org.gnome.system.proxy.http", "host", "127.0.0.1") &&
                    execOk("gsettings", "set", "org.gnome.system.proxy.http", "port", httpPort.toString()) &&
                    execOk("gsettings", "set", "org.gnome.system.proxy.https", "host", "127.0.0.1") &&
                    execOk("gsettings", "set", "org.gnome.system.proxy.https", "port", httpPort.toString()) &&
                    execOk("gsettings", "set", "org.gnome.system.proxy.socks", "host", "127.0.0.1") &&
                    execOk("gsettings", "set", "org.gnome.system.proxy.socks", "port", socksPort.toString()) &&
                    execOk("gsettings", "set", "org.gnome.system.proxy", "ignore-hosts", "['localhost', '127.0.0.0/8', '10.0.0.0/8', '192.168.0.0/16']")
                if (gnomeOk) {
                    linuxMode = "gnome"
                    isApplied = true
                    "Linux GNOME Proxy -> 127.0.0.1:$httpPort / SOCKS:$socksPort"
                } else {
                    val kdeTool = if (execOk("which", "kwriteconfig6")) "kwriteconfig6" else "kwriteconfig5"
                    val kdeOk = execOk(kdeTool, "--file", "kioslaverc", "--group", "Proxy Settings", "--key", "ProxyType", "1") &&
                        execOk(kdeTool, "--file", "kioslaverc", "--group", "Proxy Settings", "--key", "httpProxy", "http://127.0.0.1:$httpPort") &&
                        execOk(kdeTool, "--file", "kioslaverc", "--group", "Proxy Settings", "--key", "httpsProxy", "http://127.0.0.1:$httpPort") &&
                        execOk(kdeTool, "--file", "kioslaverc", "--group", "Proxy Settings", "--key", "socksProxy", "socks://127.0.0.1:$socksPort")
                    if (kdeOk) {
                        linuxMode = kdeTool
                        isApplied = true
                        "Linux KDE Proxy -> 127.0.0.1:$httpPort / SOCKS:$socksPort"
                    } else {
                        linuxMode = "none"
                        isApplied = false
                        "Manual proxy ready: SOCKS5 :$socksPort / HTTP :$httpPort (no GNOME/KDE proxy tool)"
                    }
                }
            }
            else -> "Local proxy on 127.0.0.1:$socksPort"
        }
    }.getOrElse {
        isApplied = false
        "Local SOCKS5 :$socksPort / HTTP :$httpPort ready (${it.message})"
    }

    fun disable() {
        if (!isApplied) return
        runCatching {
            when (PlatformSupport.kind) {
                PlatformKind.WINDOWS -> {
                    val base = "HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\Internet Settings"
                    execOk("reg", "add", base, "/v", "ProxyEnable", "/t", "REG_DWORD", "/d", "0", "/f")
                }
                PlatformKind.MACOS -> {
                    listMacServices().forEach { svc ->
                        execOk("networksetup", "-setwebproxystate", svc, "off")
                        execOk("networksetup", "-setsecurewebproxystate", svc, "off")
                        execOk("networksetup", "-setsocksfirewallproxystate", svc, "off")
                    }
                }
                PlatformKind.LINUX -> {
                    if (linuxMode == "gnome") {
                        execOk("gsettings", "set", "org.gnome.system.proxy", "mode", "none")
                    } else if (linuxMode.startsWith("kwriteconfig")) {
                        execOk(linuxMode, "--file", "kioslaverc", "--group", "Proxy Settings", "--key", "ProxyType", "0")
                    }
                }
                else -> {}
            }
        }
        isApplied = false
        linuxMode = "none"
    }

    private fun listMacServices(): List<String> = runCatching {
        val proc = ProcessBuilder("networksetup", "-listallnetworkservices")
            .redirectErrorStream(true)
            .start()
        val out = proc.inputStream.bufferedReader().readText()
        proc.waitFor(4, TimeUnit.SECONDS)
        out.lines()
            .drop(1)
            .map { it.trim() }
            .filter { it.isNotBlank() && !it.startsWith("*") }
    }.getOrDefault(emptyList())

    private fun execOk(vararg cmd: String): Boolean = runCatching {
        val proc = ProcessBuilder(*cmd).redirectErrorStream(true).start()
        // Drain output to prevent blocking
        proc.inputStream.bufferedReader().use { it.readText() }
        if (!proc.waitFor(4, TimeUnit.SECONDS)) {
            proc.destroyForcibly()
            false
        } else {
            proc.exitValue() == 0
        }
    }.getOrDefault(false)
}
