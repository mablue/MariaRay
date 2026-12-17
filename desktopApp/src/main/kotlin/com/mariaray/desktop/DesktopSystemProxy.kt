package com.mariaray.desktop

import com.mariaray.shared.platform.PlatformKind
import com.mariaray.shared.platform.PlatformSupport
import java.util.concurrent.TimeUnit

object DesktopSystemProxy {
    @Volatile var isApplied: Boolean = false
        private set

    fun enable(socksPort: Int, httpPort: Int): String = runCatching {
        when (PlatformSupport.kind) {
            PlatformKind.WINDOWS -> {
                val base = "HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\Internet Settings"
                exec("reg", "add", base, "/v", "ProxyEnable", "/t", "REG_DWORD", "/d", "1", "/f")
                exec("reg", "add", base, "/v", "ProxyServer", "/t", "REG_SZ", "/d", "http=127.0.0.1:$httpPort;https=127.0.0.1:$httpPort;socks=127.0.0.1:$socksPort", "/f")
                exec("reg", "add", base, "/v", "ProxyOverride", "/t", "REG_SZ", "/d", "localhost;127.*;10.*;192.168.*;<local>", "/f")
                isApplied = true
                "Windows System Proxy -> 127.0.0.1:$httpPort / SOCKS:$socksPort"
            }
            PlatformKind.MACOS -> {
                val services = listMacServices()
                services.forEach { svc ->
                    exec("networksetup", "-setwebproxy", svc, "127.0.0.1", httpPort.toString())
                    exec("networksetup", "-setwebproxystate", svc, "on")
                    exec("networksetup", "-setsecurewebproxy", svc, "127.0.0.1", httpPort.toString())
                    exec("networksetup", "-setsecurewebproxystate", svc, "on")
                    exec("networksetup", "-setsocksfirewallproxy", svc, "127.0.0.1", socksPort.toString())
                    exec("networksetup", "-setsocksfirewallproxystate", svc, "on")
                    exec("networksetup", "-setproxybypassdomains", svc, "127.0.0.1", "localhost", "10.0.0.0/8", "192.168.0.0/16")
                }
                isApplied = services.isNotEmpty()
                if (isApplied) "macOS System Proxy enabled on ${services.size} interface(s)"
                else "SOCKS5 active on 127.0.0.1:$socksPort (no active macOS service)"
            }
            PlatformKind.LINUX -> {
                exec("gsettings", "set", "org.gnome.system.proxy", "mode", "manual")
                exec("gsettings", "set", "org.gnome.system.proxy.http", "host", "127.0.0.1")
                exec("gsettings", "set", "org.gnome.system.proxy.http", "port", httpPort.toString())
                exec("gsettings", "set", "org.gnome.system.proxy.https", "host", "127.0.0.1")
                exec("gsettings", "set", "org.gnome.system.proxy.https", "port", httpPort.toString())
                exec("gsettings", "set", "org.gnome.system.proxy.socks", "host", "127.0.0.1")
                exec("gsettings", "set", "org.gnome.system.proxy.socks", "port", socksPort.toString())
                exec("gsettings", "set", "org.gnome.system.proxy", "ignore-hosts", "['localhost', '127.0.0.0/8', '10.0.0.0/8', '192.168.0.0/16']")
                isApplied = true
                "Linux GNOME Proxy -> 127.0.0.1:$httpPort / SOCKS:$socksPort"
            }
            else -> "Local proxy on 127.0.0.1:$socksPort"
        }
    }.getOrElse {
        "Local SOCKS5 :$socksPort / HTTP :$httpPort ready (${it.message})"
    }

    fun disable() {
        if (!isApplied) return
        runCatching {
            when (PlatformSupport.kind) {
                PlatformKind.WINDOWS -> {
                    val base = "HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\Internet Settings"
                    exec("reg", "add", base, "/v", "ProxyEnable", "/t", "REG_DWORD", "/d", "0", "/f")
                }
                PlatformKind.MACOS -> {
                    listMacServices().forEach { svc ->
                        exec("networksetup", "-setwebproxystate", svc, "off")
                        exec("networksetup", "-setsecurewebproxystate", svc, "off")
                        exec("networksetup", "-setsocksfirewallproxystate", svc, "off")
                    }
                }
                PlatformKind.LINUX -> {
                    exec("gsettings", "set", "org.gnome.system.proxy", "mode", "none")
                }
                else -> {}
            }
        }
        isApplied = false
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

    private fun exec(vararg cmd: String) {
        val proc = ProcessBuilder(*cmd).redirectErrorStream(true).start()
        proc.waitFor(4, TimeUnit.SECONDS)
    }
}
