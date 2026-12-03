package com.mariaray.app.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey
import com.mariaray.app.data.model.CoreType
import com.mariaray.app.data.model.ProxyProtocol
import com.mariaray.app.data.model.SanctionedService
import com.mariaray.app.data.model.ServiceStatus
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Entity(tableName = "proxy_nodes")
data class ProxyNodeEntity(
    @PrimaryKey val fingerprint: String,
    val rawUri: String,
    val remark: String,
    val protocol: String,
    val host: String,
    val port: Int,
    val transport: String,
    val security: String,
    val preferredCore: String,
    val sourceLabel: String = "Auto",
    val pingMs: Int = -1,
    val speedKbps: Double = 0.0,
    val isVerified: Boolean = false,
    val servicesJson: String = "{}",
    val lastTestedAt: Long = 0L,
    val isFavorite: Boolean = false
) {
    fun protocolEnum(): ProxyProtocol =
        runCatching { ProxyProtocol.valueOf(protocol) }.getOrDefault(ProxyProtocol.VLESS)

    fun coreEnum(): CoreType =
        runCatching { CoreType.valueOf(preferredCore) }.getOrDefault(CoreType.SING_BOX)

    fun serviceMap(): Map<SanctionedService, ServiceStatus> {
        return try {
            val raw = Json.decodeFromString<Map<String, String>>(servicesJson)
            raw.mapNotNull { (k, v) ->
                val svc = SanctionedService.entries.firstOrNull { it.id == k } ?: return@mapNotNull null
                val st = runCatching { ServiceStatus.valueOf(v) }.getOrDefault(ServiceStatus.UNKNOWN)
                svc to st
            }.toMap()
        } catch (_: Exception) {
            emptyMap()
        }
    }

    fun unlockedServices(): List<SanctionedService> =
        serviceMap().filterValues { it == ServiceStatus.ACCESSIBLE }.keys.toList()

    companion object {
        fun encodeServices(map: Map<SanctionedService, ServiceStatus>): String =
            Json.encodeToString(map.mapKeys { it.key.id }.mapValues { it.value.name })
    }
}

@Entity(tableName = "subscription_sources")
data class SubscriptionSourceEntity(
    @PrimaryKey val url: String,
    val title: String,
    val sourceType: String, // CURATED, GITHUB, TELEGRAM, CUSTOM
    val enabled: Boolean = true,
    val lastCount: Int = 0,
    val lastUpdatedAt: Long = 0L
)
