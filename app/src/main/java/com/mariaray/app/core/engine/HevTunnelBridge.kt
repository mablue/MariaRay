package com.mariaray.app.core.engine

import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method

/**
 * Reflection bridge to [org.amnezia.awg.hevtunnel.TProxyService].
 * Keeping `com.zaneschepke:hevtunnel` on `runtimeOnly` isolates its Kotlin 2.2.0
 * `.kotlin_module` metadata from Kotlin 2.0.20 compilation and AGP Lint analysis
 * while retaining full DEX + JNI `libhev-socks5-tunnel.so` runtime support.
 */
object HevTunnelBridge {
    private const val TARGET_CLASS = "org.amnezia.awg.hevtunnel.TProxyService"

    private val cls: Class<*> by lazy { Class.forName(TARGET_CLASS) }
    private val startMethod: Method by lazy {
        cls.getMethod("TProxyStartService", String::class.java, Int::class.javaPrimitiveType)
    }
    private val stopMethod: Method by lazy {
        cls.getMethod("TProxyStopService")
    }
    private val statsMethod: Method by lazy {
        cls.getMethod("TProxyGetStats")
    }

    fun startService(configPath: String, tunFd: Int) {
        try {
            startMethod.invoke(null, configPath, tunFd)
        } catch (e: InvocationTargetException) {
            throw e.targetException ?: e
        }
    }

    fun stopService() {
        try {
            stopMethod.invoke(null)
        } catch (e: InvocationTargetException) {
            throw e.targetException ?: e
        }
    }

    fun getStats(): LongArray? {
        return try {
            statsMethod.invoke(null) as? LongArray
        } catch (e: InvocationTargetException) {
            throw e.targetException ?: e
        }
    }
}
