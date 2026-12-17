package com.mariaray.desktop

import com.mariaray.shared.mesh.JvmMeshCrypto
import com.mariaray.shared.model.MeshChannelRecord
import com.mariaray.shared.model.MeshEventRecord
import com.mariaray.shared.model.MeshIdentityRecord
import com.mariaray.shared.model.MeshRelayConfig
import com.mariaray.shared.model.SharedSettings
import com.mariaray.shared.model.SubscriptionFeed
import com.mariaray.shared.model.VerifiedProxyRecord
import com.mariaray.shared.net.MultiplatformHarvester
import com.mariaray.shared.platform.PlatformSupport
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

class DesktopPersistence {
    val dataDir: File = File(PlatformSupport.defaultDataDir()).apply { mkdirs() }
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true }

    private val settingsFile = File(dataDir, "settings.json")
    private val feedsFile = File(dataDir, "feeds.json")
    private val proxiesFile = File(dataDir, "proxies.json")
    private val identityFile = File(dataDir, "mesh_identity.json")
    private val channelsFile = File(dataDir, "mesh_channels.json")
    private val eventsFile = File(dataDir, "mesh_events.json")
    private val relaysFile = File(dataDir, "mesh_relays.json")

    fun loadSettings(): SharedSettings = readJson(settingsFile) ?: SharedSettings()

    fun saveSettings(s: SharedSettings) = writeJson(settingsFile, s)

    fun loadFeeds(): List<SubscriptionFeed> {
        val saved: List<SubscriptionFeed>? = readJson(feedsFile)
        if (!saved.isNullOrEmpty()) return saved
        return MultiplatformHarvester.DEFAULT_FEEDS.also { saveFeeds(it) }
    }

    fun saveFeeds(feeds: List<SubscriptionFeed>) = writeJson(feedsFile, feeds)

    fun loadProxies(): List<VerifiedProxyRecord> = readJson(proxiesFile) ?: emptyList()

    fun saveProxies(proxies: List<VerifiedProxyRecord>) = writeJson(proxiesFile, proxies)

    fun loadOrCreateIdentity(): MeshIdentityRecord {
        readJson<MeshIdentityRecord>(identityFile)?.let { return it }
        return JvmMeshCrypto.generateIdentity().also { writeJson(identityFile, it) }
    }

    fun saveIdentity(identity: MeshIdentityRecord) = writeJson(identityFile, identity)

    fun loadChannels(): List<MeshChannelRecord> {
        val saved: List<MeshChannelRecord>? = readJson(channelsFile)
        if (!saved.isNullOrEmpty()) return saved
        val defaults = listOf(
            MeshChannelRecord("iran-survive", "Global Mesh Room", isPrivate = false, lastActivityAt = System.currentTimeMillis()),
            MeshChannelRecord("proxy-drops", "Verified Proxy Drops", isPrivate = false, lastActivityAt = System.currentTimeMillis())
        )
        saveChannels(defaults)
        return defaults
    }

    fun saveChannels(channels: List<MeshChannelRecord>) = writeJson(channelsFile, channels)

    fun loadEvents(): List<MeshEventRecord> = readJson(eventsFile) ?: emptyList()

    fun saveEvents(events: List<MeshEventRecord>) = writeJson(eventsFile, events.takeLast(500))

    fun loadRelays(): List<MeshRelayConfig> = readJson(relaysFile) ?: emptyList()

    fun saveRelays(relays: List<MeshRelayConfig>) = writeJson(relaysFile, relays)

    private inline fun <reified T> readJson(file: File): T? {
        if (!file.exists()) return null
        return runCatching { json.decodeFromString<T>(file.readText()) }.getOrNull()
    }

    private inline fun <reified T> writeJson(file: File, value: T) {
        runCatching { file.writeText(json.encodeToString(value)) }
    }
}
