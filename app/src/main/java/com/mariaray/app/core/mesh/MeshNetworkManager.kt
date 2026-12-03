package com.mariaray.app.core.mesh

import android.content.Context
import android.net.ConnectivityManager
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import com.mariaray.app.MariaVpnService
import com.mariaray.app.core.diagnostics.CrashAndLogStore
import com.mariaray.app.core.parser.UnifiedConfigParser
import com.mariaray.app.data.local.MariaDatabase
import com.mariaray.app.data.local.MeshChannelEntity
import com.mariaray.app.data.local.MeshEventEntity
import com.mariaray.app.data.local.MeshPeerEntity
import com.mariaray.app.data.local.UserPreferencesRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Proxy
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

enum class MeshConnectionTier {
    DISCONNECTED,
    CONNECTING,
    PUBLIC_RELAY_VPN,
    PUBLIC_RELAY_DIRECT,
    LAN_MESH,
    LOCAL_ONLY
}

enum class RelayLinkStatus {
    IDLE,
    CONNECTING,
    CONNECTED,
    ERROR
}

data class RelayEndpointStatus(
    val url: String,
    val isCustom: Boolean = false,
    val viaVpn: Boolean = false,
    val status: RelayLinkStatus = RelayLinkStatus.IDLE,
    val latencyMs: Long = -1L,
    val detail: String = "",
    val updatedAtMs: Long = 0L
)

data class MeshRelayState(
    val isRunning: Boolean = false,
    val isSyncing: Boolean = false,
    val port: Int = 0,
    val localIps: List<String> = emptyList(),
    val primaryEndpoint: String = "",
    val bluetoothBeacon: String = "",
    val mdnsActive: Boolean = false,
    val isStealthDiscovery: Boolean = true,
    val bridgeRunning: Boolean = false,
    val bridgePort: Int = 5858,
    val bridgeInviteToken: String = "",
    val bridgeSkin: String = "AUTO_ROTATE",
    val identityAlias: String = "",
    val identityShortPub: String = "",
    val connectionTier: MeshConnectionTier = MeshConnectionTier.DISCONNECTED,
    val connectedPublicRelays: Int = 0,
    val connectedLanPeers: Int = 0,
    val activeRelayHosts: List<String> = emptyList(),
    val relayStatuses: List<RelayEndpointStatus> = emptyList(),
    val customRelays: List<String> = emptyList(),
    val lastSyncMessage: String = "Ready"
)

class MeshNetworkManager(context: Context) {
    private val appContext = context.applicationContext
    private val db = MariaDatabase.get(appContext)
    private val prefs = UserPreferencesRepository(appContext)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val nsdManager = appContext.getSystemService(Context.NSD_SERVICE) as? NsdManager
    private val connManager = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
    private val syncMutex = Mutex()
    private val snapshotMutex = Mutex()

    private val wsClient: OkHttpClient by lazy {
        RelaySocketBuilders.buildDirectClient(connectTimeoutSec = 8L)
    }

    private val lanPeerClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(3, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .writeTimeout(4, TimeUnit.SECONDS)
            .build()
    }

    @Volatile private var cachedSocksClient: Pair<Int, OkHttpClient>? = null

    private fun getSocksAwareClient(socksPort: Int): OkHttpClient {
        if (socksPort <= 0) return wsClient
        cachedSocksClient?.let { (port, client) ->
            if (port == socksPort) return client
        }
        val created = RelaySocketBuilders.buildSocks5RemoteDnsClient(socksPort, connectTimeoutSec = 8L)
        cachedSocksClient = socksPort to created
        return created
    }

    private val _state = MutableStateFlow(MeshRelayState())
    val state: StateFlow<MeshRelayState> = _state.asStateFlow()

    @Volatile private var currentIdentity: MeshIdentity? = null
    @Volatile private var stealthDiscoveryEnabled: Boolean = true
    @Volatile private var bridgeServer: com.mariaray.app.core.stealth.FreedomBridgeServer? = null
    @Volatile private var bridgeSecretB64: String = ""
    @Volatile private var preferredBridgeSkinName: String = "AUTO_ROTATE"
    @Volatile private var isSyncingNow: Boolean = false
    @Volatile private var lastConnectedViaVpn: Boolean = false
    @Volatile private var latestSyncSummary: String = "Ready"

    private var syncLoopJob: Job? = null
    private var registrationListener: NsdManager.RegistrationListener? = null
    private val discoveryListeners = mutableListOf<NsdManager.DiscoveryListener>()
    private val livePublicRelays = ConcurrentHashMap<String, WebSocket>()
    private val relayViaVpnMap = ConcurrentHashMap<String, Boolean>()
    private val relayStatusMap = ConcurrentHashMap<String, RelayEndpointStatus>()

    fun localRelayPort(): Int = relayServer.boundPort
    fun isLocalRelayRunning(): Boolean = relayServer.isRunning
    fun activeIdentitySnapshot(): MeshIdentity? = currentIdentity

    private val relayServer = LocalNostrRelayServer(
        onIncomingEvent = { decoded -> persistIncomingDecodedEvent(decoded, fromPublicRelay = false) },
        onQueryEventsSince = { sinceSec ->
            db.meshDao().getEventsSince(sinceSec, 200).map { it.rawJson }
        },
        onQueryKnownPeers = {
            val myEp = _state.value.primaryEndpoint
            val peers = db.meshDao().getAllPeers().map { it.endpoint }
            (listOfNotNull(myEp.takeIf { it.isNotBlank() }) + peers).distinct().take(24)
        },
        onIncomingPeers = { endpoints ->
            val now = System.currentTimeMillis()
            val myIps = detectLocalIps().toSet()
            val port = _state.value.port
            for (raw in endpoints) {
                val ep = MeshCrypto.normalizeEndpoint(raw) ?: continue
                val host = ep.substringBefore(":")
                if (host in myIps && ep.endsWith(":$port")) continue
                val existing = db.meshDao().getAllPeers().firstOrNull { it.endpoint == ep }
                if (existing == null) {
                    db.meshDao().upsertPeer(
                        MeshPeerEntity(
                            endpoint = ep,
                            label = "Peer $ep",
                            discoverySource = "GOSSIP",
                            isOnline = false,
                            lastSeenAt = now,
                            lastSyncAt = 0L,
                            syncedCount = 0
                        )
                    )
                }
            }
        },
        stealthModeProvider = { stealthDiscoveryEnabled }
    )

    suspend fun ensureInitializedAndMaybeStart() {
        val settings = prefs.settings.first()
        stealthDiscoveryEnabled = settings.stealthDiscoveryEnabled
        preferredBridgeSkinName = settings.preferredSkin.name

        val loaded = MeshCrypto.loadIdentity(
            alias = settings.meshAlias,
            privB64 = settings.meshPrivateKeyB64,
            pubB64 = settings.meshPublicKeyB64
        )
        val resolvedIdentity = if (loaded != null) {
            if (loaded.alias != settings.meshAlias) {
                prefs.saveMeshIdentity(loaded.alias, loaded.privateKeyB64, loaded.publicKeyB64)
            }
            loaded
        } else {
            val customAlias = settings.meshAlias.trim().takeIf {
                it.isNotBlank() && !it.startsWith("Node-")
            }
            MeshCrypto.generateIdentity(customAlias).also { gen ->
                prefs.saveMeshIdentity(gen.alias, gen.privateKeyB64, gen.publicKeyB64)
            }
        }
        currentIdentity = resolvedIdentity

        val now = System.currentTimeMillis()
        db.meshDao().insertChannelsIfMissing(
            listOf(
                MeshChannelEntity(
                    channelId = "iran-survive",
                    name = "#iran-survive",
                    description = "Public survival room • auto-syncs via Public Nostr Relays, LAN & Hotspot",
                    isPrivate = false,
                    secretKeyB64 = "",
                    createdAt = now,
                    lastActivityAt = now
                ),
                MeshChannelEntity(
                    channelId = "proxy-drop",
                    name = "#proxy-drop",
                    description = "Public proxy-sharing channel • drop or import verified configs",
                    isPrivate = false,
                    secretKeyB64 = "",
                    createdAt = now,
                    lastActivityAt = now - 1000L
                )
            )
        )

        if (settings.meshAutoRelay && !relayServer.isRunning) {
            startRelay(settings.meshRelayPort)
        } else {
            emitStateSnapshot("Ready")
        }
    }

    fun startRelay(preferredPort: Int = 4848) {
        scope.launch {
            val settings = prefs.settings.first()
            stealthDiscoveryEnabled = settings.stealthDiscoveryEnabled
            preferredBridgeSkinName = settings.preferredSkin.name
            if (currentIdentity == null) ensureInitializedAndMaybeStart()
            val port = relayServer.start(preferredPort)
            registerMdns(port)
            startMdnsDiscovery()
            emitStateSnapshot("Connecting fallbacks...")

            syncLoopJob?.cancel()
            syncLoopJob = scope.launch {
                var firstPass = true
                while (isActive && relayServer.isRunning) {
                    syncAllPeersOnce(deepLanScan = firstPass)
                    firstPass = false
                    delay(18_000L)
                }
            }
        }
    }

    fun stopRelay() {
        syncLoopJob?.cancel()
        stopMdns()
        closePublicRelays()
        relayServer.stop()
        refreshStateSnapshot("Mesh paused")
    }

    fun startFreedomBridge(
        preferredPort: Int = 5858,
        upstreamSocksPortProvider: () -> Int?
    ) {
        scope.launch {
            if (currentIdentity == null) ensureInitializedAndMaybeStart()
            val settings = prefs.settings.first()
            preferredBridgeSkinName = settings.preferredSkin.name
            if (bridgeSecretB64.isBlank()) {
                bridgeSecretB64 = MeshCrypto.generateRoomSecret()
            }
            if (bridgeServer?.isRunning == true) {
                refreshStateSnapshot(_state.value.lastSyncMessage)
                return@launch
            }
            val srv = com.mariaray.app.core.stealth.FreedomBridgeServer(
                secretB64 = bridgeSecretB64,
                upstreamSocksPortProvider = upstreamSocksPortProvider
            )
            srv.start(preferredPort)
            bridgeServer = srv
            refreshStateSnapshot("Freedom Bridge ON :${srv.boundPort}")
        }
    }

    fun stopFreedomBridge() {
        runCatching { bridgeServer?.close() }
        bridgeServer = null
        refreshStateSnapshot("Freedom Bridge paused")
    }

    fun applyStealthDiscovery(enabled: Boolean) {
        stealthDiscoveryEnabled = enabled
        if (relayServer.isRunning) {
            val port = relayServer.boundPort
            registerMdns(port)
            startMdnsDiscovery()
        }
        refreshStateSnapshot(_state.value.lastSyncMessage)
    }

    fun refreshLocalIps() {
        refreshStateSnapshot(_state.value.lastSyncMessage)
    }

    suspend fun updateAlias(newAlias: String) {
        val clean = newAlias.trim().take(24).ifBlank { return }
        prefs.setMeshAlias(clean)
        currentIdentity = currentIdentity?.copy(alias = clean)
        refreshStateSnapshot("ID: $clean")
    }

    suspend fun regenerateAnonymousIdentity(): MeshIdentity {
        val fresh = MeshCrypto.generateIdentity(null)
        prefs.saveMeshIdentity(fresh.alias, fresh.privateKeyB64, fresh.publicKeyB64)
        currentIdentity = fresh
        refreshStateSnapshot("New ID: ${fresh.alias}")
        return fresh
    }

    suspend fun sendMessage(channelId: String, text: String, attachedProxyUri: String = ""): Boolean {
        val id = currentIdentity ?: return false
        val ch = db.meshDao().getChannel(channelId) ?: return false
        val bodyText = if (attachedProxyUri.isNotBlank() && !text.contains(attachedProxyUri)) {
            if (text.isBlank()) attachedProxyUri else "$text\n$attachedProxyUri"
        } else {
            text.trim()
        }
        if (bodyText.isBlank()) return false

        val wireContent = if (ch.isPrivate && ch.secretKeyB64.isNotBlank()) {
            MeshCrypto.encryptText(bodyText, ch.secretKeyB64)
        } else {
            bodyText
        }
        val kind = if (ch.isPrivate) 44 else 1
        val signed = MeshCrypto.createSignedEvent(
            identity = id,
            channelId = ch.channelId,
            kind = kind,
            content = wireContent,
            isEncrypted = ch.isPrivate,
            proxyUri = if (ch.isPrivate) "" else attachedProxyUri
        )

        val proxyInText = attachedProxyUri.ifBlank {
            UnifiedConfigParser.extractAllUris(bodyText).firstOrNull().orEmpty()
        }
        db.meshDao().insertEvent(
            MeshEventEntity(
                eventId = signed.eventId,
                channelId = ch.channelId,
                authorId = signed.authorId,
                authorName = signed.authorName,
                kind = signed.kind,
                plaintext = bodyText,
                rawJson = signed.rawJson,
                createdAt = signed.createdAt,
                hopCount = 0,
                attachedProxyUri = proxyInText
            )
        )
        db.meshDao().touchChannel(ch.channelId, System.currentTimeMillis())

        if (relayServer.isRunning) {
            relayServer.broadcastEventJson(signed.rawJson)
        }
        // Only broadcast non-private (public) channel events to public Nostr relays
        if (!ch.isPrivate) {
            scope.launch {
                if (livePublicRelays.isEmpty()) {
                    connectPublicRelaysAndSync()
                }
                val wireFrame = """["EVENT",${signed.rawJson}]"""
                livePublicRelays.values.forEach { ws ->
                    runCatching { ws.send(wireFrame) }
                }
            }
        }
        scope.launch { syncAllPeersOnce(deepLanScan = false) }
        return true
    }

    suspend fun createChannel(name: String, isPrivate: Boolean): MeshChannelEntity {
        val cleanName = name.trim().ifBlank { if (isPrivate) "Private Group" else "channel" }
        val formattedName = if (!isPrivate && !cleanName.startsWith("#")) "#$cleanName" else cleanName
        val id = if (isPrivate) MeshCrypto.generateRoomId()
        else formattedName.lowercase().replace(Regex("[^a-z0-9_-]"), "-").trim('-').ifBlank { MeshCrypto.generateRoomId() }
        val secret = if (isPrivate) MeshCrypto.generateRoomSecret() else ""
        val now = System.currentTimeMillis()
        val entity = MeshChannelEntity(
            channelId = id,
            name = formattedName,
            description = if (isPrivate) "AES-256-GCM Encrypted Private Group" else "Public P2P & Nostr Channel",
            isPrivate = isPrivate,
            secretKeyB64 = secret,
            createdAt = now,
            lastActivityAt = now
        )
        db.meshDao().upsertChannel(entity)
        return entity
    }

    suspend fun importInviteOrPeer(rawInput: String): String {
        val roomSeeds = db.meshDao().getAllChannels().mapNotNull { it.secretKeyB64.takeIf { s -> s.isNotBlank() } }
        val bridgeSeeds = db.polymorphDao().getRemoteBridges().mapNotNull { it.secretB64.takeIf { s -> s.isNotBlank() } }
        val parsed = MeshCrypto.parsePeerOrInvite(rawInput, extraSeeds = roomSeeds + bridgeSeeds)
            ?: return "Unrecognized format. Paste IP:Port, BT tag, st1:... bridge, or mray:// invite."
        val now = System.currentTimeMillis()
        return when (parsed) {
            is ParsedMeshInvite.PeerEndpoint -> {
                db.meshDao().upsertPeer(
                    MeshPeerEntity(
                        endpoint = parsed.endpoint,
                        label = parsed.label,
                        discoverySource = parsed.source,
                        isOnline = false,
                        lastSeenAt = now,
                        lastSyncAt = 0L,
                        syncedCount = 0
                    )
                )
                scope.launch { syncAllPeersOnce(deepLanScan = false) }
                "Added peer ${parsed.endpoint}"
            }
            is ParsedMeshInvite.BridgeInvite -> {
                db.polymorphDao().upsertBridge(
                    com.mariaray.app.data.local.BridgeProfileEntity(
                        bridgeId = parsed.bridgeId,
                        alias = parsed.alias,
                        endpoint = parsed.endpoint,
                        skin = parsed.skin,
                        secretB64 = parsed.secretB64,
                        isOwned = false,
                        lastLatencyMs = -1,
                        createdAt = now
                    )
                )
                "Added Freedom Bridge '${parsed.alias}'"
            }
            is ParsedMeshInvite.RoomInvite -> {
                val isPriv = parsed.secretKeyB64.isNotBlank()
                db.meshDao().upsertChannel(
                    MeshChannelEntity(
                        channelId = parsed.channelId,
                        name = parsed.name,
                        description = if (isPriv) "Joined Private AES-256-GCM Group" else "Joined Mesh Channel",
                        isPrivate = isPriv,
                        secretKeyB64 = parsed.secretKeyB64,
                        createdAt = now,
                        lastActivityAt = now
                    )
                )
                parsed.peerEndpoint?.let { ep ->
                    MeshCrypto.normalizeEndpoint(ep)?.let { norm ->
                        db.meshDao().upsertPeer(
                            MeshPeerEntity(
                                endpoint = norm,
                                label = "Host of ${parsed.name}",
                                discoverySource = "MANUAL",
                                isOnline = false,
                                lastSeenAt = now,
                                lastSyncAt = 0L,
                                syncedCount = 0
                            )
                        )
                    }
                }
                scope.launch { syncAllPeersOnce(deepLanScan = false) }
                "Joined ${parsed.name}"
            }
        }
    }

    suspend fun addCustomRelay(rawInput: String): Result<String> {
        val norm = MeshCrypto.normalizeRelayUrl(rawInput)
            ?: return Result.failure(IllegalArgumentException("Invalid relay URL. Use ws://IP:port or wss://domain"))
        prefs.addCustomMeshRelay(norm)
        relayStatusMap[norm] = RelayEndpointStatus(
            url = norm,
            isCustom = true,
            viaVpn = false,
            status = RelayLinkStatus.IDLE,
            detail = "Queued",
            updatedAtMs = System.currentTimeMillis()
        )
        emitStateSnapshot(latestSyncSummary)
        scope.launch { syncAllPeersOnce(deepLanScan = false) }
        return Result.success(norm)
    }

    suspend fun removeCustomRelay(url: String) {
        prefs.removeCustomMeshRelay(url)
        livePublicRelays.remove(url)?.let { ws -> runCatching { ws.close(1000, "removed") } }
        relayViaVpnMap.remove(url)
        if (url !in PUBLIC_NOSTR_RELAYS) {
            relayStatusMap.remove(url)
        }
        emitStateSnapshot(latestSyncSummary)
    }

    suspend fun removePeer(endpoint: String) {
        db.meshDao().deletePeer(endpoint)
        emitStateSnapshot(latestSyncSummary)
    }

    /**
     * Fast ordered + parallel multi-fallback connect & sync:
     * 1) Local gateways / Hotspot APs / Saved peers + optional fast /24 LAN sweep
     * 2) Multi-mode mDNS discovery
     * 3) Custom/Domestic Nostr Relays + Public Nostr Relays (VPN SOCKS5 with Remote DNS + Direct fallback)
     */
    suspend fun syncAllPeersOnce(deepLanScan: Boolean = false) {
        syncMutex.withLock {
            isSyncingNow = true
            emitStateSnapshot("Trying LAN, Hotspot & Nostr Relays...")
            try {
                coroutineScope {
                    val lanJob = async { syncLanAndHotspotFallbacks(deepLanScan = deepLanScan) }
                    val publicJob = async { connectPublicRelaysAndSync() }
                    val (lanOnline, lanNew) = lanJob.await()
                    val publicConnected = publicJob.await()

                    val summary = when {
                        publicConnected > 0 && lanOnline > 0 ->
                            "Connected: $publicConnected relay(s) + $lanOnline LAN peer(s)"
                        publicConnected > 0 ->
                            if (lastConnectedViaVpn) "Connected: $publicConnected relay(s) via VPN"
                            else "Connected: $publicConnected relay(s) direct"
                        lanOnline > 0 ->
                            "LAN Mesh connected ($lanOnline peer(s), +$lanNew new)"
                        else ->
                            "Offline / Local Ready • No relays or LAN peers reachable"
                    }
                    isSyncingNow = false
                    emitStateSnapshot(summary)
                }
            } catch (t: Throwable) {
                isSyncingNow = false
                emitStateSnapshot("Fallback retry queued (${t.message?.take(30) ?: "offline"})")
            }
        }
    }

    private suspend fun syncLanAndHotspotFallbacks(deepLanScan: Boolean): Pair<Int, Int> {
        val myIps = detectLocalIps().toSet()
        val myPort = if (relayServer.boundPort > 0) relayServer.boundPort else 4848

        // Always try Android Hotspot / Wi-Fi Direct / Router gateway probes quickly
        val candidateIps = LinkedHashSet<String>()
        candidateIps.addAll(COMMON_HOTSPOT_GATEWAYS)
        candidateIps.addAll(detectActiveGateways())
        if (deepLanScan) {
            candidateIps.addAll(sweepLocalSubnets(myIps, myPort))
        } else {
            // Fast 200ms TCP ping just on gateways/hotspot APs
            val probed = probeTcpPort4848(candidateIps.toList(), myIps, myPort, timeoutMs = 220)
            candidateIps.clear()
            candidateIps.addAll(probed)
        }

        val now = System.currentTimeMillis()
        for (ip in candidateIps) {
            val ep = "$ip:$myPort"
            if (db.meshDao().getAllPeers().none { it.endpoint == ep }) {
                db.meshDao().upsertPeer(
                    MeshPeerEntity(
                        endpoint = ep,
                        label = "LAN $ip",
                        discoverySource = if (ip in COMMON_HOTSPOT_GATEWAYS) "HOTSPOT" else "LAN_AUTO",
                        isOnline = false,
                        lastSeenAt = now,
                        lastSyncAt = 0L,
                        syncedCount = 0
                    )
                )
            }
        }

        val peers = db.meshDao().getAllPeers()
        if (peers.isEmpty()) return 0 to 0

        var syncedPeers = 0
        var totalNew = 0
        for (peer in peers) {
            val host = peer.endpoint.substringBefore(":")
            if (host in myIps && peer.endpoint.endsWith(":$myPort")) continue
            val res = syncWithSinglePeer(peer)
            if (res >= 0) {
                syncedPeers++
                totalNew += res
            }
        }
        return syncedPeers to totalNew
    }

    private suspend fun sweepLocalSubnets(myIps: Set<String>, port: Int): List<String> {
        val targets = mutableListOf<String>()
        val ipv4s = myIps.filter { !it.contains(":") && !it.startsWith("127.") }
        val prefixes = ipv4s.mapNotNull { ip ->
            val parts = ip.split('.')
            if (parts.size == 4) "${parts[0]}.${parts[1]}.${parts[2]}" else null
        }.distinct().take(2)

        for (prefix in prefixes) {
            for (host in 1..254) {
                val ip = "$prefix.$host"
                if (ip !in myIps) targets.add(ip)
            }
        }
        // Also prioritize common hotspot gateways outside active prefix
        for (gw in COMMON_HOTSPOT_GATEWAYS) {
            if (gw !in myIps && gw !in targets) targets.add(gw)
        }
        return probeTcpPort4848(targets, myIps, port, timeoutMs = 220)
    }

    private suspend fun probeTcpPort4848(
        hosts: List<String>,
        myIps: Set<String>,
        port: Int,
        timeoutMs: Int
    ): List<String> = coroutineScope {
        if (hosts.isEmpty()) return@coroutineScope emptyList()
        val sem = Semaphore(32)
        val targetPorts = listOf(port, 4848).distinct()
        hosts.filter { it !in myIps }.map { ip ->
            async {
                sem.withPermit {
                    for (p in targetPorts) {
                        val ok = runCatching {
                            Socket().use { s ->
                                s.connect(InetSocketAddress(ip, p), timeoutMs)
                                true
                            }
                        }.getOrDefault(false)
                        if (ok) return@withPermit ip
                    }
                    null
                }
            }
        }.awaitAll().filterNotNull().distinct()
    }

    private fun detectActiveGateways(): List<String> {
        val cm = connManager ?: return emptyList()
        val out = mutableListOf<String>()
        runCatching {
            val lp = cm.getLinkProperties(cm.activeNetwork) ?: return@runCatching
            for (route in lp.routes) {
                val gw = route.gateway as? Inet4Address ?: continue
                val addr = gw.hostAddress ?: continue
                if (!addr.startsWith("127.")) out.add(addr)
            }
            for (dns in lp.dnsServers) {
                val d = (dns as? Inet4Address)?.hostAddress ?: continue
                if (!d.startsWith("127.") && (d.startsWith("192.168.") || d.startsWith("10."))) {
                    out.add(d)
                }
            }
        }
        return out.distinct()
    }

    private fun isLocalOrPrivateHost(url: String): Boolean {
        val host = url.substringAfter("://").substringBefore("/").substringBeforeLast(":").trim('[', ']')
        if (host.equals("localhost", ignoreCase = true) || host.endsWith(".local", ignoreCase = true)) return true
        val parts = host.split('.')
        if (parts.size == 4 && parts.all { it.toIntOrNull() != null }) {
            val a = parts[0].toInt()
            val b = parts[1].toInt()
            return a == 10 || a == 127 || (a == 192 && b == 168) || (a == 172 && b in 16..31)
        }
        return false
    }

    /**
     * Multi-fallback Nostr WebSocket relay connection:
     * Combines user-added custom/domestic relays with built-in public Nostr relays.
     * - Plain `ws://` / local/private LAN/Hotspot/intranet relays always connect direct first.
     * - `wss://` relays try VPN SOCKS5 (with remote ATYP=0x03 DNS) first when VPN is running,
     *   then fall back per-relay to Direct IPv4-first sockets.
     */
    private suspend fun connectPublicRelaysAndSync(): Int = coroutineScope {
        val socksPort = MariaVpnService.activeSocksPortForBridge.takeIf { it > 0 } ?: 0
        val useVpnRoute = socksPort > 0

        val customRelays = prefs.settings.first().customMeshRelays
            .mapNotNull { MeshCrypto.normalizeRelayUrl(it) }
            .distinct()
        val customSet = customRelays.toSet()
        val allRelays = (customRelays + PUBLIC_NOSTR_RELAYS).distinct()

        // Drop non-private relays only if route switched between VPN and Direct
        livePublicRelays.keys.toList().forEach { openUrl ->
            if (openUrl !in allRelays) {
                livePublicRelays.remove(openUrl)?.let { ws -> runCatching { ws.close(1000, "removed") } }
                relayViaVpnMap.remove(openUrl)
            } else if (!isLocalOrPrivateHost(openUrl) && !openUrl.startsWith("ws://", true)) {
                val wasVpn = relayViaVpnMap[openUrl] ?: false
                if (wasVpn != useVpnRoute) {
                    livePublicRelays.remove(openUrl)?.let { ws -> runCatching { ws.close(1000, "route-change") } }
                    relayViaVpnMap.remove(openUrl)
                }
            }
        }

        // Push recent public events on already-open relays
        val recentPublic = getRecentPublicRawEvents(limit = 10)
        livePublicRelays.values.forEach { ws ->
            for (raw in recentPublic) {
                runCatching { ws.send("""["EVENT",$raw]""") }
            }
        }

        val pending = allRelays.filter { !livePublicRelays.containsKey(it) }
        if (pending.isEmpty()) {
            lastConnectedViaVpn = relayViaVpnMap.values.any { it }
            return@coroutineScope livePublicRelays.size
        }

        val directOnly = pending.filter { isLocalOrPrivateHost(it) || it.startsWith("ws://", ignoreCase = true) }
        val tunneled = pending.filter { it !in directOnly }

        if (useVpnRoute) {
            coroutineScope {
                val jDirect = async {
                    if (directOnly.isNotEmpty()) connectRelayBatch(directOnly, customSet, wsClient, viaVpn = false, recentPublic = recentPublic)
                }
                val jVpn = async {
                    if (tunneled.isNotEmpty()) connectRelayBatch(tunneled, customSet, getSocksAwareClient(socksPort), viaVpn = true, recentPublic = recentPublic)
                }
                jDirect.await()
                jVpn.await()
            }
            // Per-relay Direct fallback for any non-private relay that failed over VPN SOCKS5
            val retryDirect = pending.filter { !isLocalOrPrivateHost(it) && !livePublicRelays.containsKey(it) }
            if (retryDirect.isNotEmpty()) {
                connectRelayBatch(retryDirect, customSet, wsClient, viaVpn = false, recentPublic = recentPublic)
            }
        } else {
            connectRelayBatch(pending, customSet, wsClient, viaVpn = false, recentPublic = recentPublic)
        }

        lastConnectedViaVpn = relayViaVpnMap.values.any { it }
        livePublicRelays.size
    }

    private suspend fun connectRelayBatch(
        urls: List<String>,
        customSet: Set<String>,
        client: OkHttpClient,
        viaVpn: Boolean,
        recentPublic: List<String>
    ): Int = coroutineScope {
        if (urls.isEmpty()) return@coroutineScope 0
        val connectedCount = AtomicInteger(0)
        val channelIds = db.meshDao().getAllChannels().filter { !it.isPrivate }.map { it.channelId }
        val tagFilters = (listOf("mariaray-mesh") + channelIds.map { "mariaray-$it" }).distinct()

        urls.map { url ->
            async {
                val isCustom = url in customSet
                val startedAt = System.currentTimeMillis()
                relayStatusMap[url] = RelayEndpointStatus(
                    url = url,
                    isCustom = isCustom,
                    viaVpn = viaVpn,
                    status = RelayLinkStatus.CONNECTING,
                    latencyMs = -1L,
                    detail = if (viaVpn) "Connecting via VPN..." else "Connecting direct...",
                    updatedAtMs = startedAt
                )
                refreshStateSnapshot(latestSyncSummary)

                val ready = CompletableDeferred<Boolean>()
                val ws = client.newWebSocket(
                    Request.Builder().url(url).build(),
                    object : WebSocketListener() {
                        override fun onOpen(webSocket: WebSocket, response: Response) {
                            val latency = (System.currentTimeMillis() - startedAt).coerceAtLeast(1L)
                            livePublicRelays[url] = webSocket
                            relayViaVpnMap[url] = viaVpn
                            connectedCount.incrementAndGet()
                            relayStatusMap[url] = RelayEndpointStatus(
                                url = url,
                                isCustom = isCustom,
                                viaVpn = viaVpn,
                                status = RelayLinkStatus.CONNECTED,
                                latencyMs = latency,
                                detail = if (viaVpn) "Connected via VPN (${latency}ms)" else "Connected direct (${latency}ms)",
                                updatedAtMs = System.currentTimeMillis()
                            )
                            CrashAndLogStore.recordEvent(
                                "MESH_PUBLIC",
                                "Connected relay $url (viaVpn=$viaVpn, ${latency}ms)"
                            )
                            val sinceSec = ((System.currentTimeMillis() / 1000L) - 7 * 86_400L).coerceAtLeast(0L)
                            val filter = JSONObject().apply {
                                put("kinds", JSONArray().put(1).put(42).put(43))
                                put("#t", JSONArray(tagFilters))
                                put("since", sinceSec)
                                put("limit", 80)
                            }
                            webSocket.send(JSONArray().put("REQ").put("mray_pub").put(filter).toString())
                            for (raw in recentPublic) {
                                runCatching { webSocket.send("""["EVENT",$raw]""") }
                            }
                            if (!ready.isCompleted) ready.complete(true)
                            refreshStateSnapshot(latestSyncSummary)
                        }

                        override fun onMessage(webSocket: WebSocket, text: String) {
                            scope.launch {
                                val arr = runCatching { JSONArray(text) }.getOrNull() ?: return@launch
                                when (arr.optString(0)) {
                                    "EVENT" -> {
                                        val obj = arr.optJSONObject(2) ?: return@launch
                                        if (!MeshCrypto.isMariaRayTaggedEvent(obj)) return@launch
                                        val decoded = MeshCrypto.verifyAndDecodeEvent(obj) ?: return@launch
                                        val isNew = persistIncomingDecodedEvent(decoded, fromPublicRelay = true)
                                        if (isNew && relayServer.isRunning) {
                                            relayServer.broadcastEventJson(decoded.rawJson)
                                        }
                                    }
                                    "EOSE" -> {
                                        refreshStateSnapshot(latestSyncSummary)
                                    }
                                    "OK" -> {
                                        val evId = arr.optString(1).take(8)
                                        val accepted = arr.optBoolean(2, true)
                                        val reason = arr.optString(3)
                                        if (!accepted) {
                                            CrashAndLogStore.recordEvent("MESH_RELAY_REJECT", "$url rejected $evId: $reason")
                                            val cur = relayStatusMap[url]
                                            if (cur != null) {
                                                relayStatusMap[url] = cur.copy(
                                                    detail = "OK=false: ${reason.take(48)}",
                                                    updatedAtMs = System.currentTimeMillis()
                                                )
                                                refreshStateSnapshot(latestSyncSummary)
                                            }
                                        }
                                    }
                                    "NOTICE" -> {
                                        val notice = arr.optString(1)
                                        CrashAndLogStore.recordEvent("MESH_NOTICE", "$url NOTICE: $notice")
                                        val cur = relayStatusMap[url]
                                        if (cur != null && notice.isNotBlank()) {
                                            relayStatusMap[url] = cur.copy(
                                                detail = "Notice: ${notice.take(52)}",
                                                updatedAtMs = System.currentTimeMillis()
                                            )
                                            refreshStateSnapshot(latestSyncSummary)
                                        }
                                    }
                                }
                            }
                        }

                        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                            livePublicRelays.remove(url)
                            relayViaVpnMap.remove(url)
                            val detail = buildString {
                                if (response != null) append("HTTP ${response.code} ${response.message}".trim())
                                else append("${t.javaClass.simpleName}: ${t.message?.take(64) ?: "connection error"}")
                            }
                            CrashAndLogStore.recordEvent("MESH_ERR", "$url failed (viaVpn=$viaVpn): $detail")
                            relayStatusMap[url] = RelayEndpointStatus(
                                url = url,
                                isCustom = isCustom,
                                viaVpn = viaVpn,
                                status = RelayLinkStatus.ERROR,
                                latencyMs = System.currentTimeMillis() - startedAt,
                                detail = detail,
                                updatedAtMs = System.currentTimeMillis()
                            )
                            if (!ready.isCompleted) ready.complete(false)
                            refreshStateSnapshot(latestSyncSummary)
                        }

                        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                            livePublicRelays.remove(url)
                            relayViaVpnMap.remove(url)
                            if (!ready.isCompleted) {
                                relayStatusMap[url] = RelayEndpointStatus(
                                    url = url,
                                    isCustom = isCustom,
                                    viaVpn = viaVpn,
                                    status = RelayLinkStatus.ERROR,
                                    latencyMs = System.currentTimeMillis() - startedAt,
                                    detail = "Closed ($code ${reason.take(40)})",
                                    updatedAtMs = System.currentTimeMillis()
                                )
                                ready.complete(false)
                            }
                            refreshStateSnapshot(latestSyncSummary)
                        }
                    }
                )
                val ok = withTimeoutOrNull(8500L) { ready.await() } ?: false
                if (!ok) {
                    livePublicRelays.remove(url)
                    relayViaVpnMap.remove(url)
                    val cur = relayStatusMap[url]
                    if (cur == null || cur.status == RelayLinkStatus.CONNECTING) {
                        val routeStr = if (viaVpn) "VPN" else "direct"
                        relayStatusMap[url] = RelayEndpointStatus(
                            url = url,
                            isCustom = isCustom,
                            viaVpn = viaVpn,
                            status = RelayLinkStatus.ERROR,
                            latencyMs = System.currentTimeMillis() - startedAt,
                            detail = "Timeout ($routeStr 8.5s)",
                            updatedAtMs = System.currentTimeMillis()
                        )
                        CrashAndLogStore.recordEvent("MESH_ERR", "$url timed out ($routeStr 8.5s)")
                    }
                    runCatching { ws.cancel() }
                }
            }
        }.awaitAll()

        livePublicRelays.size
    }

    private suspend fun getRecentPublicRawEvents(limit: Int): List<String> {
        val publicChannelIds = db.meshDao().getAllChannels().filter { !it.isPrivate }.map { it.channelId }.toSet()
        val sinceSec = ((System.currentTimeMillis() / 1000L) - 86_400L).coerceAtLeast(0L)
        return db.meshDao().getEventsSince(sinceSec, 60)
            .filter { it.channelId in publicChannelIds && !it.plaintext.startsWith("[Encrypted") }
            .take(limit)
            .map { it.rawJson }
    }

    private fun closePublicRelays() {
        livePublicRelays.values.toList().forEach { ws -> runCatching { ws.close(1000, "paused") } }
        livePublicRelays.clear()
        relayViaVpnMap.clear()
        relayStatusMap.replaceAll { _, s ->
            if (s.status == RelayLinkStatus.CONNECTED || s.status == RelayLinkStatus.CONNECTING) {
                s.copy(status = RelayLinkStatus.IDLE, detail = "Paused", updatedAtMs = System.currentTimeMillis())
            } else s
        }
    }

    private suspend fun syncWithSinglePeer(peer: MeshPeerEntity): Int {
        val wsUrl = "ws://${peer.endpoint}/"
        val done = CompletableDeferred<Int>()
        var newlyInserted = 0
        val recentEvents = db.meshDao().getEventsSince(0L, 60)
        val knownPeers = db.meshDao().getAllPeers().map { it.endpoint }.take(20)

        val ws = lanPeerClient.newWebSocket(
            Request.Builder().url(wsUrl).build(),
            object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    val since = ((peer.lastSyncAt / 1000L) - 3600L).coerceAtLeast(0L)
                    webSocket.send(
                        JSONArray().put("REQ").put("sync1").put(JSONObject().put("since", since)).toString()
                    )
                    for (ev in recentEvents) {
                        runCatching {
                            webSocket.send("""["EVENT",${ev.rawJson}]""")
                        }
                    }
                    if (knownPeers.isNotEmpty()) {
                        webSocket.send(JSONArray().put("PEERS").put(JSONArray(knownPeers)).toString())
                    }
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    scope.launch {
                        val arr = runCatching { JSONArray(text) }.getOrNull() ?: return@launch
                        when (arr.optString(0)) {
                            "EVENT" -> {
                                val obj = arr.optJSONObject(2) ?: return@launch
                                val decoded = MeshCrypto.verifyAndDecodeEvent(obj) ?: return@launch
                                if (persistIncomingDecodedEvent(decoded, fromPublicRelay = false)) {
                                    newlyInserted++
                                }
                            }
                            "PEERS" -> {
                                val peerArr = arr.optJSONArray(1) ?: return@launch
                                val now = System.currentTimeMillis()
                                val myIps = detectLocalIps().toSet()
                                for (i in 0 until peerArr.length()) {
                                    val ep = MeshCrypto.normalizeEndpoint(peerArr.optString(i)) ?: continue
                                    if (ep.substringBefore(":") in myIps && ep.endsWith(":${relayServer.boundPort}")) continue
                                    val ex = db.meshDao().getAllPeers().firstOrNull { it.endpoint == ep }
                                    if (ex == null) {
                                        db.meshDao().upsertPeer(
                                            MeshPeerEntity(ep, "Peer $ep", "GOSSIP", false, now, 0L, 0)
                                        )
                                    }
                                }
                            }
                            "EOSE" -> {
                                if (!done.isCompleted) done.complete(newlyInserted)
                                webSocket.close(1000, "synced")
                            }
                        }
                    }
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    if (!done.isCompleted) done.complete(-1)
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    if (!done.isCompleted) done.complete(newlyInserted)
                }
            }
        )

        val result = withTimeoutOrNull(3500L) { done.await() } ?: -1
        runCatching { ws.cancel() }
        val now = System.currentTimeMillis()
        db.meshDao().upsertPeer(
            peer.copy(
                isOnline = result >= 0,
                lastSeenAt = if (result >= 0) now else peer.lastSeenAt,
                lastSyncAt = if (result >= 0) now else peer.lastSyncAt,
                syncedCount = if (result > 0) peer.syncedCount + result else peer.syncedCount
            )
        )
        return result
    }

    private suspend fun persistIncomingDecodedEvent(
        decoded: DecodedMeshEvent,
        fromPublicRelay: Boolean
    ): Boolean {
        if (db.meshDao().hasEvent(decoded.eventId)) return false

        val existingChannel = db.meshDao().getChannel(decoded.channelId)
        val plaintext = if (decoded.isEncrypted) {
            if (fromPublicRelay) return false // Never mix private rooms with public relays unless peer-synced
            if (existingChannel != null && existingChannel.secretKeyB64.isNotBlank()) {
                MeshCrypto.decryptText(decoded.content, existingChannel.secretKeyB64)
                    ?: "[Encrypted message — room key required]"
            } else {
                "[Encrypted relay envelope]"
            }
        } else {
            decoded.content
        }

        if (existingChannel == null && !decoded.isEncrypted) {
            val now = System.currentTimeMillis()
            db.meshDao().upsertChannel(
                MeshChannelEntity(
                    channelId = decoded.channelId,
                    name = "#${decoded.channelId}",
                    description = "Discovered via Nostr mesh",
                    isPrivate = false,
                    secretKeyB64 = "",
                    createdAt = now,
                    lastActivityAt = now
                )
            )
        } else if (existingChannel != null && !plaintext.startsWith("[Encrypted")) {
            db.meshDao().touchChannel(decoded.channelId, System.currentTimeMillis())
        }

        val proxyUri = if (decoded.isEncrypted && plaintext.startsWith("[Encrypted")) ""
        else decoded.proxyUri.ifBlank {
            UnifiedConfigParser.extractAllUris(plaintext).firstOrNull().orEmpty()
        }

        val inserted = db.meshDao().insertEvent(
            MeshEventEntity(
                eventId = decoded.eventId,
                channelId = decoded.channelId,
                authorId = decoded.authorId,
                authorName = decoded.authorName,
                kind = decoded.kind,
                plaintext = plaintext,
                rawJson = decoded.rawJson,
                createdAt = decoded.createdAt,
                hopCount = 1,
                attachedProxyUri = proxyUri
            )
        )
        return inserted > 0L
    }

    @Suppress("DEPRECATION")
    private fun registerMdns(port: Int) {
        val mgr = nsdManager ?: return
        runCatching { registrationListener?.let { mgr.unregisterService(it) } }
        val alias = currentIdentity?.alias?.replace(Regex("[^A-Za-z0-9_-]"), "")?.take(12).orEmpty().ifBlank { "Anon" }
        val activeType = if (stealthDiscoveryEnabled) {
            MeshCrypto.stealthMdnsServiceType()
        } else {
            STANDARD_MDNS_TYPE
        }
        val activeName = if (stealthDiscoveryEnabled) {
            val tag = MeshCrypto.sha256Hex("${alias}:$port".toByteArray()).take(6)
            "Device-$tag"
        } else {
            "MariaRay-$alias-$port"
        }
        val serviceInfo = NsdServiceInfo().apply {
            serviceName = activeName
            serviceType = activeType
            setPort(port)
        }
        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(info: NsdServiceInfo) {
                CrashAndLogStore.recordEvent("MESH_MDNS", "Registered mDNS (${info.serviceType}): ${info.serviceName}:$port")
            }
            override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
            override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) {}
            override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
        }
        registrationListener = listener
        runCatching { mgr.registerService(serviceInfo, NsdManager.PROTOCOL_DNS_SD, listener) }
    }

    @Suppress("DEPRECATION")
    private fun startMdnsDiscovery() {
        val mgr = nsdManager ?: return
        discoveryListeners.forEach { runCatching { mgr.stopServiceDiscovery(it) } }
        discoveryListeners.clear()

        val now = System.currentTimeMillis()
        val types = listOf(
            MeshCrypto.stealthMdnsServiceType(nowMs = now),
            MeshCrypto.stealthMdnsServiceType(nowMs = now - 600_000L),
            STANDARD_MDNS_TYPE
        ).distinct()

        for (targetType in types) {
            val listener = object : NsdManager.DiscoveryListener {
                override fun onDiscoveryStarted(regType: String) {}
                override fun onServiceFound(service: NsdServiceInfo) {
                    runCatching {
                        mgr.resolveService(service, object : NsdManager.ResolveListener {
                            override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
                            override fun onServiceResolved(resolved: NsdServiceInfo) {
                                val host = resolved.host?.hostAddress ?: return
                                val p = resolved.port
                                val myIps = detectLocalIps().toSet()
                                if (host in myIps && p == relayServer.boundPort) return
                                val ep = if (host.contains(":")) "[$host]:$p" else "$host:$p"
                                scope.launch {
                                    val ts = System.currentTimeMillis()
                                    db.meshDao().upsertPeer(
                                        MeshPeerEntity(
                                            endpoint = ep,
                                            label = resolved.serviceName.ifBlank { "LAN Peer" },
                                            discoverySource = if (targetType == STANDARD_MDNS_TYPE) "MDNS" else "MDNS_STEALTH",
                                            isOnline = true,
                                            lastSeenAt = ts,
                                            lastSyncAt = 0L,
                                            syncedCount = 0
                                        )
                                    )
                                }
                            }
                        })
                    }
                }
                override fun onServiceLost(service: NsdServiceInfo) {}
                override fun onDiscoveryStopped(serviceType: String) {}
                override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {}
                override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
            }
            discoveryListeners.add(listener)
            runCatching { mgr.discoverServices(targetType, NsdManager.PROTOCOL_DNS_SD, listener) }
        }
    }

    private fun stopMdns() {
        val mgr = nsdManager ?: return
        runCatching { registrationListener?.let { mgr.unregisterService(it) } }
        discoveryListeners.forEach { runCatching { mgr.stopServiceDiscovery(it) } }
        discoveryListeners.clear()
        registrationListener = null
    }

    private fun refreshStateSnapshot(syncMsg: String) {
        latestSyncSummary = syncMsg
        scope.launch(Dispatchers.IO) {
            emitStateSnapshot(syncMsg)
        }
    }

    private suspend fun emitStateSnapshot(syncMsg: String) {
        latestSyncSummary = syncMsg
        snapshotMutex.withLock {
            val ips = detectLocalIps()
            val port = if (relayServer.boundPort > 0) relayServer.boundPort else 4848
            val primaryIp = ips.firstOrNull { !it.contains(":") } ?: ips.firstOrNull() ?: "127.0.0.1"
            val primaryEp = if (primaryIp.contains(":")) "[$primaryIp]:$port" else "$primaryIp:$port"
            val beacon = MeshCrypto.encodeStealthBluetoothBeacon(primaryIp, port)
            val id = currentIdentity
            val bRunning = bridgeServer?.isRunning == true
            val bPort = bridgeServer?.boundPort ?: 5858
            val bEp = if (primaryIp.contains(":")) "[$primaryIp]:$bPort" else "$primaryIp:$bPort"
            val bToken = if (bRunning && bridgeSecretB64.isNotBlank()) {
                MeshCrypto.buildBridgeInviteToken(
                    bridgeId = MeshCrypto.sha256Hex(bEp.toByteArray()).take(10),
                    alias = id?.alias ?: "Anon-Bridge",
                    endpoint = bEp,
                    skin = preferredBridgeSkinName,
                    secretB64 = bridgeSecretB64
                )
            } else ""

            val customList = runCatching {
                prefs.settings.first().customMeshRelays
            }.getOrDefault(emptyList())
            val customSet = customList.toSet()
            val orderedUrls = (customList + PUBLIC_NOSTR_RELAYS).distinct()
            val statuses = orderedUrls.map { url ->
                relayStatusMap[url] ?: RelayEndpointStatus(
                    url = url,
                    isCustom = url in customSet,
                    status = if (livePublicRelays.containsKey(url)) RelayLinkStatus.CONNECTED else RelayLinkStatus.IDLE,
                    detail = if (livePublicRelays.containsKey(url)) "Connected" else "Idle"
                )
            }

            val lanOnline = runCatching { db.meshDao().getAllPeers().count { it.isOnline } }.getOrDefault(0)
            val pubCount = livePublicRelays.size
            val tier = when {
                !relayServer.isRunning -> MeshConnectionTier.DISCONNECTED
                isSyncingNow && pubCount == 0 && lanOnline == 0 -> MeshConnectionTier.CONNECTING
                pubCount > 0 && relayViaVpnMap.values.any { it } -> MeshConnectionTier.PUBLIC_RELAY_VPN
                pubCount > 0 -> MeshConnectionTier.PUBLIC_RELAY_DIRECT
                lanOnline > 0 -> MeshConnectionTier.LAN_MESH
                else -> MeshConnectionTier.LOCAL_ONLY
            }

            _state.value = MeshRelayState(
                isRunning = relayServer.isRunning,
                isSyncing = isSyncingNow,
                port = port,
                localIps = ips,
                primaryEndpoint = primaryEp,
                bluetoothBeacon = beacon,
                mdnsActive = registrationListener != null,
                isStealthDiscovery = stealthDiscoveryEnabled,
                bridgeRunning = bRunning,
                bridgePort = bPort,
                bridgeInviteToken = bToken,
                bridgeSkin = preferredBridgeSkinName,
                identityAlias = id?.alias ?: "Anon",
                identityShortPub = id?.pubIdHex?.take(12).orEmpty(),
                connectionTier = tier,
                connectedPublicRelays = pubCount,
                connectedLanPeers = lanOnline,
                activeRelayHosts = livePublicRelays.keys.map {
                    it.removePrefix("wss://").removePrefix("ws://")
                }.sorted(),
                relayStatuses = statuses,
                customRelays = customList,
                lastSyncMessage = syncMsg
            )
        }
    }

    fun detectLocalIps(): List<String> {
        val v4 = mutableListOf<String>()
        val v6 = mutableListOf<String>()
        runCatching {
            val ifaces = NetworkInterface.getNetworkInterfaces() ?: return@runCatching
            while (ifaces.hasMoreElements()) {
                val iface = ifaces.nextElement()
                if (!iface.isUp || iface.isLoopback) continue
                val name = iface.name.lowercase()
                if (name.startsWith("tun") || name.startsWith("ppp")) continue
                val addrs = iface.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (addr.isLoopbackAddress || addr.isLinkLocalAddress) continue
                    val host = addr.hostAddress?.substringBefore("%") ?: continue
                    if (addr is Inet4Address) v4.add(host)
                    else if (addr is Inet6Address && !host.startsWith("fe80")) v6.add(host)
                }
            }
        }
        return (v4 + v6).distinct()
    }

    companion object {
        private const val STANDARD_MDNS_TYPE = "_mariaray-nostr._tcp."
        val COMMON_HOTSPOT_GATEWAYS = listOf(
            "192.168.43.1",
            "192.168.49.1",
            "192.168.137.1"
        )
        val PUBLIC_NOSTR_RELAYS = listOf(
            "wss://relay.damus.io",
            "wss://nos.lol",
            "wss://relay.primal.net",
            "wss://nostr.mom",
            "wss://offchain.pub"
        )

        @Volatile private var singleton: MeshNetworkManager? = null

        fun getInstance(context: Context): MeshNetworkManager =
            singleton ?: synchronized(this) {
                singleton ?: MeshNetworkManager(context.applicationContext).also { singleton = it }
            }
    }
}
