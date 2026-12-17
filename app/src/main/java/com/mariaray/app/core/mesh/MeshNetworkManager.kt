package com.mariaray.app.core.mesh

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import com.mariaray.app.MariaVpnService
import com.mariaray.app.core.diagnostics.CrashAndLogStore
import com.mariaray.app.core.engine.DualCoreRunner
import com.mariaray.app.core.engine.TemporaryProxyHandle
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
import kotlinx.coroutines.channels.Channel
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
    val globalIpv6Endpoint: String = "",
    val dynamicPublicEndpoint: String = "",
    val stunPublicIp: String = "",
    val natSummary: String = "Local Only",
    val udpBeaconActive: Boolean = false,
    val advertisedEndpoints: List<String> = emptyList(),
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
    private val dynamicDiscovery = MeshDynamicDiscovery(appContext)

    private val syncMutex = Mutex()
    private val snapshotMutex = Mutex()
    private val mdnsResolveMutex = Mutex()
    private val natProbeMutex = Mutex()
    private val tempProxyMutex = Mutex()

    private val wsClient: OkHttpClient by lazy {
        RelaySocketBuilders.buildDirectClient(connectTimeoutSec = 6L)
    }

    private val lanPeerClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(3, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .writeTimeout(5, TimeUnit.SECONDS)
            .pingInterval(20, TimeUnit.SECONDS)
            .build()
    }

    @Volatile private var cachedSocksClient: Pair<Int, OkHttpClient>? = null
    @Volatile private var meshTempProxyHandle: TemporaryProxyHandle? = null

    private fun getSocksAwareClient(socksPort: Int): OkHttpClient {
        if (socksPort <= 0) return wsClient
        cachedSocksClient?.let { (port, client) ->
            if (port == socksPort) return client
        }
        val created = RelaySocketBuilders.buildSocks5RemoteDnsClient(socksPort, connectTimeoutSec = 6L)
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

    @Volatile private var lastUpnpResult: UpnpMappingResult? = null
    @Volatile private var lastStunResult: StunResult? = null
    @Volatile private var lastNatProbeAtMs: Long = 0L
    @Volatile private var lastPresencePublishedKey: String = ""
    @Volatile private var lastPresencePublishedAtMs: Long = 0L
    @Volatile private var lastObservedIpSignature: String = ""

    private var syncLoopJob: Job? = null
    private var deepScanJob: Job? = null
    private var networkChangeDebounceJob: Job? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var registrationListener: NsdManager.RegistrationListener? = null
    private val discoveryListeners = mutableListOf<NsdManager.DiscoveryListener>()
    private val livePublicRelays = ConcurrentHashMap<String, WebSocket>()
    private val livePeerSockets = ConcurrentHashMap<String, WebSocket>()
    private val relayViaVpnMap = ConcurrentHashMap<String, Boolean>()
    private val relayTunnelPortMap = ConcurrentHashMap<String, Int>()
    private val relayCooldownUntil = ConcurrentHashMap<String, Long>()
    private val relayStatusMap = ConcurrentHashMap<String, RelayEndpointStatus>()

    fun localRelayPort(): Int = relayServer.boundPort
    fun isLocalRelayRunning(): Boolean = relayServer.isRunning
    fun activeIdentitySnapshot(): MeshIdentity? = currentIdentity
    fun dynamicDiscoveryHelper(): MeshDynamicDiscovery = dynamicDiscovery

    private val relayServer = LocalNostrRelayServer(
        onIncomingEvent = { decoded -> persistIncomingDecodedEvent(decoded, fromPublicRelay = false) },
        onQueryEventsSince = { sinceSec ->
            db.meshDao().getEventsSince(sinceSec, 200).map { it.rawJson }
        },
        onQueryKnownPeers = {
            val myEps = _state.value.advertisedEndpoints
            val peers = db.meshDao().getAllPeers().map { it.endpoint }
            (myEps + peers).distinct().take(24)
        },
        onIncomingPeers = { endpoints ->
            val now = System.currentTimeMillis()
            val myIps = detectLocalIps().toSet()
            val port = _state.value.port
            for (raw in endpoints) {
                val ep = MeshCrypto.normalizeEndpoint(raw) ?: continue
                val host = MeshCrypto.extractHostFromEndpoint(ep)
                val epPort = MeshCrypto.extractPortFromEndpoint(ep, 4848)
                if (!MeshCrypto.isValidRemotePeerHost(host, myIps)) continue
                if (host in myIps && epPort == port) continue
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
                    description = "Public survival room • auto-syncs via Nostr Relays, Dynamic IP P2P, LAN & Hotspot",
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

        db.meshDao().purgeInvalidLocalPeers()
        if (settings.meshAutoRelay && !relayServer.isRunning) {
            startRelay(settings.meshRelayPort)
        } else {
            emitStateSnapshot("Ready")
        }
    }

    fun startRelay(preferredPort: Int = 4848) {
        scope.launch {
            initializeAndStartRelayInternal(preferredPort)
        }
    }

    suspend fun connectAndSyncNow(preferredPort: Int = 4848, deepLanScan: Boolean = true) {
        if (!relayServer.isRunning) {
            initializeAndStartRelayInternal(preferredPort)
        } else {
            relayCooldownUntil.clear()
            scope.launch {
                dynamicDiscovery.broadcastNow()
                probeDynamicWanAndAdvertise(force = true)
            }
            syncAllPeersOnce(deepLanScan = deepLanScan)
        }
    }

    private suspend fun initializeAndStartRelayInternal(preferredPort: Int) {
        val settings = prefs.settings.first()
        stealthDiscoveryEnabled = settings.stealthDiscoveryEnabled
        preferredBridgeSkinName = settings.preferredSkin.name
        if (currentIdentity == null) ensureInitializedAndMaybeStart()

        val port = relayServer.start(preferredPort)
        lastObservedIpSignature = detectLocalIps().sorted().joinToString(",")

        // Acquire MulticastLock & launch serverless UDP Multicast/Broadcast beacon
        startServerlessUdpBeacon()
        registerMdns(port)
        startMdnsDiscovery()
        registerNetworkChangeWatcher()
        emitStateSnapshot("Advertising dynamic IP & connecting...")

        // Non-blocking UPnP + STUN dynamic public IP discovery
        scope.launch {
            probeDynamicWanAndAdvertise(force = true)
        }

        syncLoopJob?.cancel()
        syncLoopJob = scope.launch {
            var pass = 0
            while (isActive && relayServer.isRunning) {
                syncAllPeersOnce(deepLanScan = (pass == 0))
                if (pass > 0 && pass % 5 == 0) {
                    scope.launch { probeDynamicWanAndAdvertise(force = false) }
                }
                pass++
                delay(18_000L)
            }
        }
    }

    fun stopRelay() {
        syncLoopJob?.cancel()
        deepScanJob?.cancel()
        networkChangeDebounceJob?.cancel()
        unregisterNetworkChangeWatcher()
        stopMdns()
        dynamicDiscovery.stopUdpBeacon()
        closePublicRelays()
        closeLivePeerSockets()
        closeMeshTempProxy()
        relayServer.stop()
        refreshStateSnapshot("Mesh paused")
    }

    private fun startServerlessUdpBeacon() {
        dynamicDiscovery.startUdpBeacon(
            scope = scope,
            payloadProvider = {
                val id = currentIdentity ?: return@startUdpBeacon null
                val port = if (relayServer.boundPort > 0) relayServer.boundPort else 4848
                val eps = buildAdvertisedEndpoints(detectLocalIps(), port)
                UdpBeaconPayload(
                    pubShort = id.pubIdHex.take(12),
                    alias = id.alias,
                    relayPort = port,
                    endpoints = eps
                )
            },
            onPeerDiscovered = { endpoints, alias, sourceIp ->
                scope.launch {
                    val myIps = detectLocalIps().toSet()
                    val myPort = if (relayServer.boundPort > 0) relayServer.boundPort else 4848
                    val now = System.currentTimeMillis()
                    var discoveredNewPeer: MeshPeerEntity? = null

                    for (ep in endpoints) {
                        val host = MeshCrypto.extractHostFromEndpoint(ep)
                        val epPort = MeshCrypto.extractPortFromEndpoint(ep, 4848)
                        if (!MeshCrypto.isValidRemotePeerHost(host, myIps)) continue
                        if (host in myIps && epPort == myPort) continue

                        val existing = db.meshDao().getAllPeers().firstOrNull { it.endpoint == ep }
                        val entity = MeshPeerEntity(
                            endpoint = ep,
                            label = if (alias.isNotBlank()) "$alias ($host)" else "UDP $host",
                            discoverySource = "UDP_P2P",
                            isOnline = existing?.isOnline ?: false,
                            lastSeenAt = now,
                            lastSyncAt = existing?.lastSyncAt ?: 0L,
                            syncedCount = existing?.syncedCount ?: 0
                        )
                        db.meshDao().upsertPeer(entity)
                        if (discoveredNewPeer == null && !livePeerSockets.containsKey(ep)) {
                            discoveredNewPeer = entity
                        }
                    }

                    if (discoveredNewPeer != null) {
                        CrashAndLogStore.recordEvent(
                            "MESH_UDP_PEER",
                            "Discovered peer '${alias}' at ${discoveredNewPeer.endpoint} (src=$sourceIp)"
                        )
                        connectOrSyncPeer(discoveredNewPeer)
                        emitStateSnapshot(null)
                    }
                }
            }
        )
    }

    private fun registerNetworkChangeWatcher() {
        val cm = connManager ?: return
        unregisterNetworkChangeWatcher()
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                onDynamicNetworkChanged("available")
            }

            override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
                onDynamicNetworkChanged("link-changed")
            }

            override fun onLost(network: Network) {
                onDynamicNetworkChanged("lost")
            }
        }
        networkCallback = cb
        runCatching { cm.registerDefaultNetworkCallback(cb) }
    }

    private fun unregisterNetworkChangeWatcher() {
        val cm = connManager ?: return
        val cb = networkCallback ?: return
        runCatching { cm.unregisterNetworkCallback(cb) }
        networkCallback = null
    }

    private fun onDynamicNetworkChanged(reason: String) {
        if (!relayServer.isRunning) return
        networkChangeDebounceJob?.cancel()
        networkChangeDebounceJob = scope.launch {
            delay(1_200L)
            if (!relayServer.isRunning) return@launch
            val newSig = detectLocalIps().sorted().joinToString(",")
            if (newSig != lastObservedIpSignature || reason == "available") {
                lastObservedIpSignature = newSig
                relayCooldownUntil.clear()
                CrashAndLogStore.recordEvent("MESH_NET", "Dynamic IP/network changed ($reason): $newSig")
                // Re-bind UDP multicast & mDNS on updated interface and announce new dynamic IP immediately
                startServerlessUdpBeacon()
                registerMdns(relayServer.boundPort)
                startMdnsDiscovery()
                dynamicDiscovery.broadcastNow()
                probeDynamicWanAndAdvertise(force = true)
                syncAllPeersOnce(deepLanScan = false)
            }
        }
    }

    suspend fun probeDynamicWanAndAdvertise(force: Boolean = false) {
        natProbeMutex.withLock {
            val now = System.currentTimeMillis()
            if (!force && now - lastNatProbeAtMs < 120_000L) return
            lastNatProbeAtMs = now

            val ips = detectLocalIps()
            val port = if (relayServer.boundPort > 0) relayServer.boundPort else 4848
            val lanIpv4 = ips.firstOrNull { MeshCrypto.isPrivateLanIpv4(it) }

            coroutineScope {
                val upnpJob = async {
                    if (lanIpv4 != null) dynamicDiscovery.tryUpnpPortMapping(lanIpv4, port) else null
                }
                val stunJob = async {
                    dynamicDiscovery.queryStunPublicAddress()
                }
                lastUpnpResult = upnpJob.await()
                lastStunResult = stunJob.await()
            }

            dynamicDiscovery.broadcastNow()
            emitStateSnapshot(null)
            publishPeerPresenceOnNostrIfNeeded()
        }
    }

    private suspend fun publishPeerPresenceOnNostrIfNeeded() {
        val id = currentIdentity ?: return
        if (livePublicRelays.isEmpty()) return
        val port = if (relayServer.boundPort > 0) relayServer.boundPort else 4848
        val ips = detectLocalIps()

        // Only advertise globally routable dynamic endpoints on public Nostr relays (never leak private 192.168.x.x there)
        val routableEps = buildList {
            lastUpnpResult?.takeIf { it.mappedOk && MeshCrypto.isPublicRoutableIpv4(it.externalIp) }
                ?.let { add(it.endpoint) }
            ips.firstOrNull { MeshCrypto.isPublicRoutableIpv4(it) }
                ?.let { add(MeshCrypto.formatEndpoint(it, port)) }
            ips.firstOrNull { MeshCrypto.isGloballyRoutableIpv6(it) }
                ?.let { add(MeshCrypto.formatEndpoint(it, port)) }
        }.distinct()

        if (routableEps.isEmpty()) return
        val key = routableEps.joinToString(",")
        val now = System.currentTimeMillis()
        if (key == lastPresencePublishedKey && now - lastPresencePublishedAtMs < 10 * 60_000L) return

        val ev = MeshCrypto.createPeerPresenceEvent(id, routableEps)
        val frame = """["EVENT",${ev.rawJson}]"""
        livePublicRelays.values.forEach { ws ->
            runCatching { ws.send(frame) }
        }
        lastPresencePublishedKey = key
        lastPresencePublishedAtMs = now
        CrashAndLogStore.recordEvent("MESH_PRESENCE", "Advertised dynamic endpoint(s) via Nostr: $key")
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
                refreshStateSnapshot(null)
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
        refreshStateSnapshot(null)
    }

    fun refreshLocalIps() {
        scope.launch {
            dynamicDiscovery.broadcastNow()
            probeDynamicWanAndAdvertise(force = true)
        }
    }

    suspend fun updateAlias(newAlias: String) {
        val clean = newAlias.trim().take(24).ifBlank { return }
        prefs.setMeshAlias(clean)
        currentIdentity = currentIdentity?.copy(alias = clean)
        dynamicDiscovery.broadcastNow()
        refreshStateSnapshot("ID: $clean")
    }

    suspend fun regenerateAnonymousIdentity(): MeshIdentity {
        val fresh = MeshCrypto.generateIdentity(null)
        prefs.saveMeshIdentity(fresh.alias, fresh.privateKeyB64, fresh.publicKeyB64)
        currentIdentity = fresh
        dynamicDiscovery.broadcastNow()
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
        val firstProxyUri = UnifiedConfigParser.extractAllUris(attachedProxyUri).firstOrNull()
            ?: attachedProxyUri.trim()
        val signed = MeshCrypto.createSignedEvent(
            identity = id,
            channelId = ch.channelId,
            kind = kind,
            content = wireContent,
            isEncrypted = ch.isPrivate,
            proxyUri = if (ch.isPrivate) "" else firstProxyUri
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

        val wireFrame = """["EVENT",${signed.rawJson}]"""
        if (relayServer.isRunning) {
            relayServer.broadcastEventJson(signed.rawJson)
        }
        // Push immediately to all live dynamic-IP / LAN P2P peer sockets
        livePeerSockets.values.forEach { ws ->
            runCatching { ws.send(wireFrame) }
        }
        // Only broadcast non-private (public) channel events to public Nostr relays
        if (!ch.isPrivate) {
            scope.launch {
                if (livePublicRelays.isEmpty()) {
                    connectPublicRelaysAndSync()
                }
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
            ?: return "Unrecognized format. Paste IP:Port, [IPv6]:Port, BT tag, st1:... bridge, or mray:// invite."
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
        relayCooldownUntil.remove(norm)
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
        relayTunnelPortMap.remove(url)
        relayCooldownUntil.remove(url)
        if (url !in PUBLIC_NOSTR_RELAYS) {
            relayStatusMap.remove(url)
        }
        emitStateSnapshot(latestSyncSummary)
    }

    suspend fun removePeer(endpoint: String) {
        livePeerSockets.remove(endpoint)?.let { ws -> runCatching { ws.close(1000, "removed") } }
        db.meshDao().deletePeer(endpoint)
        emitStateSnapshot(latestSyncSummary)
    }

    /**
     * Fast ordered + parallel multi-fallback connect & sync:
     * 1) Immediate UDP Multicast/Broadcast self-advertisement + Hotspot/Gateway/Saved dynamic-IP peer sync
     * 2) Custom/Domestic Nostr Relays + Public Nostr Relays (VPN SOCKS5 / Direct / Cached-Proxy fallback)
     * 3) Optional non-blocking /24 LAN sweep in the background when requested
     */
    suspend fun syncAllPeersOnce(deepLanScan: Boolean = false) {
        if (deepLanScan) {
            relayCooldownUntil.clear()
        }
        syncMutex.withLock {
            isSyncingNow = true
            emitStateSnapshot("Advertising & connecting Mesh/Nostr...")
            var finalSummary = "Local Relay & UDP Beacon Ready • Waiting for peers/relays"
            try {
                // Always announce ourselves on local UDP broadcast/multicast immediately
                scope.launch { dynamicDiscovery.broadcastNow() }

                coroutineScope {
                    val lanJob = async { syncFastLanAndSavedPeers() }
                    val publicJob = async { connectPublicRelaysAndSync() }
                    val (lanOnline, lanNew) = lanJob.await()
                    val publicConnected = publicJob.await()

                    if (publicConnected > 0) {
                        scope.launch { publishPeerPresenceOnNostrIfNeeded() }
                    }

                    finalSummary = when {
                        publicConnected > 0 && lanOnline > 0 ->
                            "Connected: $publicConnected relay(s) + $lanOnline P2P peer(s)"
                        publicConnected > 0 ->
                            if (lastConnectedViaVpn) "Connected: $publicConnected Nostr relay(s) via tunnel"
                            else "Connected: $publicConnected Nostr relay(s) direct"
                        lanOnline > 0 ->
                            "P2P Mesh connected ($lanOnline peer(s), +$lanNew new)"
                        else ->
                            "Local Relay & UDP Beacon Ready • Waiting for peers/relays"
                    }
                }

                // Run /24 LAN subnet scan asynchronously so it NEVER delays Nostr/UI connection
                if (deepLanScan && relayServer.isRunning) {
                    launchBackgroundLanSweep()
                }
            } catch (t: Throwable) {
                finalSummary = "Retry queued (${t.message?.take(30) ?: "offline"})"
            } finally {
                isSyncingNow = false
                emitStateSnapshot(finalSummary)
            }
        }
    }

    private fun launchBackgroundLanSweep() {
        if (deepScanJob?.isActive == true) return
        deepScanJob = scope.launch {
            val myIps = detectLocalIps().toSet()
            val myPort = if (relayServer.boundPort > 0) relayServer.boundPort else 4848
            val found = sweepLocalSubnets(myIps, myPort)
            if (found.isEmpty()) return@launch
            val now = System.currentTimeMillis()
            for (ip in found) {
                val ep = MeshCrypto.formatEndpoint(ip, myPort)
                if (db.meshDao().getAllPeers().none { it.endpoint == ep }) {
                    val peer = MeshPeerEntity(
                        endpoint = ep,
                        label = "LAN $ip",
                        discoverySource = "LAN_SCAN",
                        isOnline = false,
                        lastSeenAt = now,
                        lastSyncAt = 0L,
                        syncedCount = 0
                    )
                    db.meshDao().upsertPeer(peer)
                    connectOrSyncPeer(peer)
                }
            }
            emitStateSnapshot(latestSyncSummary)
        }
    }

    private suspend fun syncFastLanAndSavedPeers(): Pair<Int, Int> {
        val myIps = detectLocalIps().toSet()
        val myPort = if (relayServer.boundPort > 0) relayServer.boundPort else 4848

        val candidateIps = LinkedHashSet<String>()
        candidateIps.addAll(COMMON_HOTSPOT_GATEWAYS)
        candidateIps.addAll(detectActiveGateways())
        candidateIps.addAll(dynamicDiscovery.readHotspotNeighborIps())
        val probed = probeTcpPort4848(candidateIps.toList(), myIps, myPort, timeoutMs = 240)

        val now = System.currentTimeMillis()
        for (ip in probed) {
            val ep = MeshCrypto.formatEndpoint(ip, myPort)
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

        val results = coroutineScope {
            val sem = Semaphore(6)
            peers.mapNotNull { peer ->
                val host = MeshCrypto.extractHostFromEndpoint(peer.endpoint)
                if (!MeshCrypto.isValidRemotePeerHost(host, myIps)) return@mapNotNull null
                async {
                    sem.withPermit {
                        connectOrSyncPeer(peer)
                    }
                }
            }.awaitAll()
        }

        var syncedPeers = 0
        var totalNew = 0
        for (res in results) {
            if (res >= 0) {
                syncedPeers++
                totalNew += res
            }
        }
        return syncedPeers to totalNew
    }

    private suspend fun sweepLocalSubnets(myIps: Set<String>, port: Int): List<String> {
        val targets = mutableListOf<String>()
        val ipv4s = myIps.filter { MeshCrypto.isPrivateLanIpv4(it) }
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
        for (gw in COMMON_HOTSPOT_GATEWAYS) {
            if (gw !in myIps && gw !in targets) targets.add(gw)
        }
        return probeTcpPort4848(targets, myIps, port, timeoutMs = 200)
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
        hosts.filter { MeshCrypto.isValidRemotePeerHost(it, myIps) }.map { ip ->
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
        val myIps = detectLocalIps().toSet()
        val out = mutableListOf<String>()
        runCatching {
            val lp = cm.getLinkProperties(cm.activeNetwork) ?: return@runCatching
            for (route in lp.routes) {
                val gw = route.gateway as? Inet4Address ?: continue
                val addr = gw.hostAddress ?: continue
                if (!gw.isAnyLocalAddress && !gw.isLoopbackAddress && MeshCrypto.isValidRemotePeerHost(addr, myIps)) {
                    out.add(addr)
                }
            }
            for (dns in lp.dnsServers) {
                val v4 = dns as? Inet4Address ?: continue
                val d = v4.hostAddress ?: continue
                if (!v4.isAnyLocalAddress && !v4.isLoopbackAddress &&
                    MeshCrypto.isValidRemotePeerHost(d, myIps) &&
                    MeshCrypto.isPrivateLanIpv4(d)
                ) {
                    out.add(d)
                }
            }
        }
        return out.distinct()
    }

    private fun isLocalOrPrivateHost(url: String): Boolean {
        val host = MeshCrypto.extractHostFromEndpoint(url)
        if (host.equals("localhost", ignoreCase = true) || host.endsWith(".local", ignoreCase = true)) return true
        return MeshCrypto.isPrivateLanIpv4(host) || host.startsWith("127.")
    }

    /**
     * Multi-fallback Nostr WebSocket relay connection:
     * 1) Local/Intranet (`ws://` or private IP) relays always connect directly.
     * 2) Public `wss://` relays:
     *    - If VPN is ON: try VPN SOCKS5 (with ATYP=0x03 remote DNS), then fast Direct fallback per failed relay.
     *    - If VPN is OFF: try Direct first; if 0 public relays connect (e.g., direct Nostr blocked on ISP),
     *      automatically spin up a lightweight temporary SOCKS5 proxy from verified cached proxies in DB
     *      and tunnel Nostr relays cleanly until VPN starts or Mesh stops!
     */
    private suspend fun connectPublicRelaysAndSync(): Int = coroutineScope {
        val vpnSocksPort = MariaVpnService.activeSocksPortForBridge.takeIf { it > 0 } ?: 0
        if (vpnSocksPort > 0) {
            closeMeshTempProxy()
        }
        val activeTunnelPort = vpnSocksPort.takeIf { it > 0 } ?: (meshTempProxyHandle?.socksPort ?: 0)
        val useTunnelRoute = activeTunnelPort > 0

        val customRelays = prefs.settings.first().customMeshRelays
            .mapNotNull { MeshCrypto.normalizeRelayUrl(it) }
            .distinct()
        val customSet = customRelays.toSet()
        val allRelays = (customRelays + PUBLIC_NOSTR_RELAYS).distinct()

        // Drop removed relays or relays whose route/SOCKS5 port changed (VPN <-> Direct or VPN server switch)
        livePublicRelays.keys.toList().forEach { openUrl ->
            if (openUrl !in allRelays) {
                livePublicRelays.remove(openUrl)?.let { ws -> runCatching { ws.close(1000, "removed") } }
                relayViaVpnMap.remove(openUrl)
                relayTunnelPortMap.remove(openUrl)
            } else if (!isLocalOrPrivateHost(openUrl) && !openUrl.startsWith("ws://", true)) {
                val connectedPort = relayTunnelPortMap[openUrl] ?: 0
                if (connectedPort != activeTunnelPort) {
                    livePublicRelays.remove(openUrl)?.let { ws -> runCatching { ws.close(1000, "route-change") } }
                    relayViaVpnMap.remove(openUrl)
                    relayTunnelPortMap.remove(openUrl)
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

        val nowMs = System.currentTimeMillis()
        val hasHealthyRelays = livePublicRelays.size >= 2
        val pending = allRelays.filter { url ->
            if (livePublicRelays.containsKey(url)) return@filter false
            if (hasHealthyRelays && url !in customSet) {
                val until = relayCooldownUntil[url] ?: 0L
                if (nowMs < until) return@filter false
            }
            true
        }
        if (pending.isEmpty()) {
            lastConnectedViaVpn = relayViaVpnMap.values.any { it }
            return@coroutineScope livePublicRelays.size
        }

        val directOnly = pending.filter { isLocalOrPrivateHost(it) || it.startsWith("ws://", ignoreCase = true) }
        val tunneled = pending.filter { it !in directOnly }

        if (useTunnelRoute) {
            coroutineScope {
                val jDirect = async {
                    if (directOnly.isNotEmpty()) {
                        connectRelayBatch(directOnly, customSet, wsClient, viaVpn = false, recentPublic = recentPublic)
                    }
                }
                val jTunnel = async {
                    if (tunneled.isNotEmpty()) {
                        connectRelayBatch(
                            tunneled,
                            customSet,
                            getSocksAwareClient(activeTunnelPort),
                            viaVpn = true,
                            tunnelPort = activeTunnelPort,
                            recentPublic = recentPublic
                        )
                    }
                }
                jDirect.await()
                jTunnel.await()
            }
            // Fast per-relay Direct fallback for any non-private relay that failed over tunnel
            val retryDirect = tunneled.filter { !livePublicRelays.containsKey(it) }
            if (retryDirect.isNotEmpty()) {
                connectRelayBatch(retryDirect, customSet, wsClient, viaVpn = false, recentPublic = recentPublic)
            }
        } else {
            connectRelayBatch(pending, customSet, wsClient, viaVpn = false, recentPublic = recentPublic)

            // If VPN is OFF and ALL public relays failed direct (e.g. ISP blocks Nostr), try cached verified proxy!
            val failedPublic = tunneled.filter { !livePublicRelays.containsKey(it) }
            if (livePublicRelays.isEmpty() && failedPublic.isNotEmpty()) {
                val tempPort = acquireOrReuseMeshTempProxyPort()
                if (tempPort > 0) {
                    CrashAndLogStore.recordEvent(
                        "MESH_PROXY_FALLBACK",
                        "Direct Nostr unreachable; tunneling ${failedPublic.size} relays via cached proxy :$tempPort"
                    )
                    connectRelayBatch(
                        failedPublic,
                        customSet,
                        getSocksAwareClient(tempPort),
                        viaVpn = true,
                        tunnelPort = tempPort,
                        recentPublic = recentPublic
                    )
                    if (livePublicRelays.isEmpty()) {
                        closeMeshTempProxy()
                    }
                }
            }
        }

        lastConnectedViaVpn = relayViaVpnMap.values.any { it }
        livePublicRelays.size
    }

    private suspend fun acquireOrReuseMeshTempProxyPort(): Int = tempProxyMutex.withLock {
        meshTempProxyHandle?.let { existing ->
            if (existing.socksPort > 0) return existing.socksPort
        }
        val candidates = runCatching {
            db.proxyDao().observeVerified().first()
                .filter { it.pingMs > 0 }
                .take(2)
        }.getOrDefault(emptyList())
        if (candidates.isEmpty()) return 0

        val runner = DualCoreRunner(appContext)
        for (entity in candidates) {
            val parsed = UnifiedConfigParser.parse(entity.rawUri) ?: continue
            val handle = runCatching { runner.startTemporarySocksProxy(parsed, "chrome") }.getOrNull()
            if (handle != null && handle.socksPort > 0) {
                meshTempProxyHandle = handle
                return handle.socksPort
            }
        }
        0
    }

    private fun closeMeshTempProxy() {
        val h = meshTempProxyHandle ?: return
        meshTempProxyHandle = null
        runCatching { h.close() }
    }

    private suspend fun connectRelayBatch(
        urls: List<String>,
        customSet: Set<String>,
        client: OkHttpClient,
        viaVpn: Boolean,
        tunnelPort: Int = 0,
        recentPublic: List<String>
    ): Int = coroutineScope {
        if (urls.isEmpty()) return@coroutineScope 0
        val connectedCount = AtomicInteger(0)
        val channelIds = db.meshDao().getAllChannels().filter { !it.isPrivate }.map { it.channelId }
        val chatTagFilters = (listOf("mariaray-mesh") + channelIds.map { "mariaray-$it" }).distinct()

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
                    detail = if (viaVpn) "Connecting via tunnel..." else "Connecting direct...",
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
                            relayTunnelPortMap[url] = if (viaVpn) tunnelPort else 0
                            relayCooldownUntil.remove(url)
                            connectedCount.incrementAndGet()
                            relayStatusMap[url] = RelayEndpointStatus(
                                url = url,
                                isCustom = isCustom,
                                viaVpn = viaVpn,
                                status = RelayLinkStatus.CONNECTED,
                                latencyMs = latency,
                                detail = if (viaVpn) "Connected via tunnel (${latency}ms)" else "Connected direct (${latency}ms)",
                                updatedAtMs = System.currentTimeMillis()
                            )
                            CrashAndLogStore.recordEvent(
                                "MESH_PUBLIC",
                                "Connected relay $url (viaTunnel=$viaVpn, ${latency}ms)"
                            )
                            val sinceSec = ((System.currentTimeMillis() / 1000L) - 7 * 86_400L).coerceAtLeast(0L)
                            val chatFilter = JSONObject().apply {
                                put("kinds", JSONArray().put(1).put(42).put(43))
                                put("#t", JSONArray(chatTagFilters))
                                put("since", sinceSec)
                                put("limit", 80)
                            }
                            webSocket.send(JSONArray().put("REQ").put("mray_pub").put(chatFilter).toString())

                            // Also subscribe to NIP-78 dynamic-IP peer presence beacons (last 2 hours)
                            val peerSinceSec = ((System.currentTimeMillis() / 1000L) - 7_200L).coerceAtLeast(0L)
                            val peerFilter = JSONObject().apply {
                                put("kinds", JSONArray().put(30078))
                                put("#t", JSONArray().put("mariaray-peer"))
                                put("since", peerSinceSec)
                                put("limit", 25)
                            }
                            webSocket.send(JSONArray().put("REQ").put("mray_peers").put(peerFilter).toString())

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
                                        // Handle NIP-78 dynamic-IP peer presence discovery
                                        if (obj.optInt("kind", -1) == 30078) {
                                            handleIncomingPeerPresence(obj)
                                            return@launch
                                        }
                                        if (!MeshCrypto.isMariaRayTaggedEvent(obj)) return@launch
                                        val decoded = MeshCrypto.verifyAndDecodeEvent(obj) ?: return@launch
                                        val isNew = persistIncomingDecodedEvent(decoded, fromPublicRelay = true)
                                        if (isNew && relayServer.isRunning) {
                                            relayServer.broadcastEventJson(decoded.rawJson)
                                            val frame = """["EVENT",${decoded.rawJson}]"""
                                            livePeerSockets.values.forEach { pws -> runCatching { pws.send(frame) } }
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
                            relayTunnelPortMap.remove(url)
                            relayCooldownUntil[url] = System.currentTimeMillis() + 180_000L
                            val detail = buildString {
                                if (response != null) append("HTTP ${response.code} ${response.message}".trim())
                                else append("${t.javaClass.simpleName}: ${t.message?.take(64) ?: "connection error"}")
                            }
                            CrashAndLogStore.recordEvent("MESH_ERR", "$url failed (viaTunnel=$viaVpn): $detail")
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
                            relayTunnelPortMap.remove(url)
                            relayCooldownUntil[url] = System.currentTimeMillis() + 60_000L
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
                val ok = withTimeoutOrNull(4_500L) { ready.await() } ?: false
                if (!ok) {
                    livePublicRelays.remove(url)
                    relayViaVpnMap.remove(url)
                    relayTunnelPortMap.remove(url)
                    relayCooldownUntil[url] = System.currentTimeMillis() + 180_000L
                    val cur = relayStatusMap[url]
                    if (cur == null || cur.status == RelayLinkStatus.CONNECTING) {
                        val routeStr = if (viaVpn) "tunnel" else "direct"
                        relayStatusMap[url] = RelayEndpointStatus(
                            url = url,
                            isCustom = isCustom,
                            viaVpn = viaVpn,
                            status = RelayLinkStatus.ERROR,
                            latencyMs = System.currentTimeMillis() - startedAt,
                            detail = "Timeout ($routeStr 5s)",
                            updatedAtMs = System.currentTimeMillis()
                        )
                        CrashAndLogStore.recordEvent("MESH_ERR", "$url timed out ($routeStr 5s)")
                    }
                    runCatching { ws.cancel() }
                }
            }
        }.awaitAll()

        livePublicRelays.size
    }

    private suspend fun handleIncomingPeerPresence(obj: JSONObject) {
        val myPub = currentIdentity?.pubIdHex
        if (!myPub.isNullOrBlank() && obj.optString("pubkey").equals(myPub, ignoreCase = true)) return
        val (alias, endpoints) = MeshCrypto.extractPeerPresenceEndpoints(obj) ?: return
        val myIps = detectLocalIps().toSet()
        val now = System.currentTimeMillis()

        for (ep in endpoints) {
            val host = MeshCrypto.extractHostFromEndpoint(ep)
            if (!MeshCrypto.isValidRemotePeerHost(host, myIps)) continue
            val existing = db.meshDao().getAllPeers().firstOrNull { it.endpoint == ep }
            if (existing == null) {
                val peer = MeshPeerEntity(
                    endpoint = ep,
                    label = "$alias (Dynamic IP)",
                    discoverySource = "NOSTR_DYN_IP",
                    isOnline = false,
                    lastSeenAt = now,
                    lastSyncAt = 0L,
                    syncedCount = 0
                )
                db.meshDao().upsertPeer(peer)
                CrashAndLogStore.recordEvent("MESH_DYN_PEER", "Learned dynamic-IP peer $alias -> $ep")
                scope.launch { connectOrSyncPeer(peer) }
            }
        }
    }

    private suspend fun getRecentPublicRawEvents(limit: Int): List<String> {
        val publicChannelIds = db.meshDao().getAllChannels().filter { !it.isPrivate }.map { it.channelId }.toSet()
        val sinceSec = ((System.currentTimeMillis() / 1000L) - 86_400L).coerceAtLeast(0L)
        return db.meshDao().getEventsSince(sinceSec, 60)
            .filter {
                it.channelId in publicChannelIds &&
                    !it.plaintext.startsWith("[Encrypted") &&
                    MeshCrypto.isStrictNip01EventJson(it.rawJson)
            }
            .take(limit)
            .map { it.rawJson }
    }

    private fun closePublicRelays() {
        livePublicRelays.values.toList().forEach { ws -> runCatching { ws.close(1000, "paused") } }
        livePublicRelays.clear()
        relayViaVpnMap.clear()
        relayTunnelPortMap.clear()
        relayStatusMap.replaceAll { _, s ->
            if (s.status == RelayLinkStatus.CONNECTED || s.status == RelayLinkStatus.CONNECTING) {
                s.copy(status = RelayLinkStatus.IDLE, detail = "Paused", updatedAtMs = System.currentTimeMillis())
            } else s
        }
    }

    private fun closeLivePeerSockets() {
        livePeerSockets.values.toList().forEach { ws -> runCatching { ws.close(1000, "paused") } }
        livePeerSockets.clear()
    }

    /**
     * Persistent race-free P2P peer WebSocket:
     * - If a live WebSocket already exists for this peer, pushes recent events & gossip immediately.
     * - Otherwise opens a persistent WebSocket, processes frames in strict order via a Channel
     *   (eliminating the EOSE-before-insert race), and keeps the socket alive for instant P2P delivery!
     */
    private suspend fun connectOrSyncPeer(peer: MeshPeerEntity): Int {
        val existingWs = livePeerSockets[peer.endpoint]
        val recentEvents = db.meshDao().getEventsSince(0L, 40)
        val knownPeers = (
            _state.value.advertisedEndpoints +
                db.meshDao().getAllPeers().map { it.endpoint }
            ).distinct().take(20)

        if (existingWs != null) {
            val sent = runCatching {
                for (ev in recentEvents.take(15)) {
                    existingWs.send("""["EVENT",${ev.rawJson}]""")
                }
                if (knownPeers.isNotEmpty()) {
                    existingWs.send(JSONArray().put("PEERS").put(JSONArray(knownPeers)).toString())
                }
                true
            }.getOrDefault(false)
            if (sent) {
                val now = System.currentTimeMillis()
                db.meshDao().upsertPeer(peer.copy(isOnline = true, lastSeenAt = now, lastSyncAt = now))
                return 0
            } else {
                livePeerSockets.remove(peer.endpoint, existingWs)
                runCatching { existingWs.cancel() }
            }
        }

        val wsUrl = "ws://${peer.endpoint}/"
        val initialSyncDone = CompletableDeferred<Int>()
        val incomingChannel = Channel<String>(capacity = 128)
        var newlyInserted = 0

        val processorJob = scope.launch {
            for (text in incomingChannel) {
                val arr = runCatching { JSONArray(text) }.getOrNull() ?: continue
                when (arr.optString(0)) {
                    "EVENT" -> {
                        val obj = arr.optJSONObject(2) ?: continue
                        val decoded = MeshCrypto.verifyAndDecodeEvent(obj) ?: continue
                        if (persistIncomingDecodedEvent(decoded, fromPublicRelay = false)) {
                            newlyInserted++
                            if (relayServer.isRunning) {
                                relayServer.broadcastEventJson(decoded.rawJson)
                            }
                        }
                    }
                    "PEERS" -> {
                        val peerArr = arr.optJSONArray(1) ?: continue
                        val now = System.currentTimeMillis()
                        val myIps = detectLocalIps().toSet()
                        val myPort = if (relayServer.boundPort > 0) relayServer.boundPort else 4848
                        for (i in 0 until peerArr.length()) {
                            val ep = MeshCrypto.normalizeEndpoint(peerArr.optString(i)) ?: continue
                            val host = MeshCrypto.extractHostFromEndpoint(ep)
                            val epPort = MeshCrypto.extractPortFromEndpoint(ep, 4848)
                            if (!MeshCrypto.isValidRemotePeerHost(host, myIps)) continue
                            if (host in myIps && epPort == myPort) continue
                            val ex = db.meshDao().getAllPeers().firstOrNull { it.endpoint == ep }
                            if (ex == null) {
                                db.meshDao().upsertPeer(
                                    MeshPeerEntity(ep, "Peer $ep", "GOSSIP", false, now, 0L, 0)
                                )
                            }
                        }
                    }
                    "EOSE" -> {
                        if (!initialSyncDone.isCompleted) initialSyncDone.complete(newlyInserted)
                    }
                }
            }
        }

        val ws = lanPeerClient.newWebSocket(
            Request.Builder().url(wsUrl).build(),
            object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    livePeerSockets[peer.endpoint] = webSocket
                    val since = ((peer.lastSyncAt / 1000L) - 3600L).coerceAtLeast(0L)
                    webSocket.send(
                        JSONArray().put("REQ").put("sync1").put(JSONObject().put("since", since)).toString()
                    )
                    for (ev in recentEvents) {
                        runCatching { webSocket.send("""["EVENT",${ev.rawJson}]""") }
                    }
                    if (knownPeers.isNotEmpty()) {
                        webSocket.send(JSONArray().put("PEERS").put(JSONArray(knownPeers)).toString())
                    }
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    incomingChannel.trySend(text)
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    livePeerSockets.remove(peer.endpoint, webSocket)
                    incomingChannel.close()
                    if (!initialSyncDone.isCompleted) initialSyncDone.complete(-1)
                    scope.launch {
                        db.meshDao().upsertPeer(peer.copy(isOnline = false))
                        refreshStateSnapshot(latestSyncSummary)
                    }
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    livePeerSockets.remove(peer.endpoint, webSocket)
                    incomingChannel.close()
                    if (!initialSyncDone.isCompleted) initialSyncDone.complete(newlyInserted)
                    scope.launch {
                        db.meshDao().upsertPeer(peer.copy(isOnline = false))
                        refreshStateSnapshot(latestSyncSummary)
                    }
                }
            }
        )

        val result = withTimeoutOrNull(2_500L) { initialSyncDone.await() }
        val resolvedResult = when {
            result != null -> result
            livePeerSockets[peer.endpoint] === ws -> newlyInserted // Open socket, just slow EOSE
            else -> -1
        }
        if (resolvedResult < 0) {
            livePeerSockets.remove(peer.endpoint, ws)
            incomingChannel.close()
            processorJob.cancel()
            runCatching { ws.cancel() }
        }

        val now = System.currentTimeMillis()
        db.meshDao().upsertPeer(
            peer.copy(
                isOnline = resolvedResult >= 0,
                lastSeenAt = if (resolvedResult >= 0) now else peer.lastSeenAt,
                lastSyncAt = if (resolvedResult >= 0) now else peer.lastSyncAt,
                syncedCount = if (resolvedResult > 0) peer.syncedCount + resolvedResult else peer.syncedCount
            )
        )
        return resolvedResult
    }

    private suspend fun persistIncomingDecodedEvent(
        decoded: DecodedMeshEvent,
        fromPublicRelay: Boolean
    ): Boolean {
        if (decoded.kind == 30078) return false
        if (db.meshDao().hasEvent(decoded.eventId)) return false

        val existingChannel = db.meshDao().getChannel(decoded.channelId)
        val plaintext = if (decoded.isEncrypted) {
            if (fromPublicRelay) return false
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
                CrashAndLogStore.recordEvent("MESH_MDNS", "Registered mDNS ($activeType): ${info.serviceName}:$port")
            }
            override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                CrashAndLogStore.recordEvent("MESH_MDNS_ERR", "mDNS register failed code=$errorCode")
            }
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
                    // Serialize NsdManager.resolveService with a Mutex to avoid FAILURE_ALREADY_ACTIVE!
                    scope.launch {
                        val resolved = resolveMdnsSerialized(mgr, service) ?: return@launch
                        val host = resolved.host?.hostAddress?.substringBefore("%") ?: return@launch
                        val p = resolved.port.takeIf { it in 1..65535 } ?: return@launch
                        val myIps = detectLocalIps().toSet()
                        if (!MeshCrypto.isValidRemotePeerHost(host, myIps)) return@launch
                        if (host in myIps && p == relayServer.boundPort) return@launch
                        val ep = MeshCrypto.formatEndpoint(host, p)
                        val ts = System.currentTimeMillis()
                        val peer = MeshPeerEntity(
                            endpoint = ep,
                            label = resolved.serviceName.ifBlank { "LAN Peer" },
                            discoverySource = if (targetType == STANDARD_MDNS_TYPE) "MDNS" else "MDNS_STEALTH",
                            isOnline = false,
                            lastSeenAt = ts,
                            lastSyncAt = 0L,
                            syncedCount = 0
                        )
                        db.meshDao().upsertPeer(peer)
                        connectOrSyncPeer(peer)
                        emitStateSnapshot(latestSyncSummary)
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

    @Suppress("DEPRECATION")
    private suspend fun resolveMdnsSerialized(
        mgr: NsdManager,
        service: NsdServiceInfo
    ): NsdServiceInfo? = mdnsResolveMutex.withLock {
        val deferred = CompletableDeferred<NsdServiceInfo?>()
        runCatching {
            mgr.resolveService(service, object : NsdManager.ResolveListener {
                override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                    if (!deferred.isCompleted) deferred.complete(null)
                }

                override fun onServiceResolved(resolved: NsdServiceInfo) {
                    if (!deferred.isCompleted) deferred.complete(resolved)
                }
            })
        }.onFailure {
            if (!deferred.isCompleted) deferred.complete(null)
        }
        withTimeoutOrNull(2_500L) { deferred.await() }
    }

    private fun stopMdns() {
        val mgr = nsdManager ?: return
        runCatching { registrationListener?.let { mgr.unregisterService(it) } }
        discoveryListeners.forEach { runCatching { mgr.stopServiceDiscovery(it) } }
        discoveryListeners.clear()
        registrationListener = null
    }

    private fun buildAdvertisedEndpoints(ips: List<String>, port: Int): List<String> {
        val out = LinkedHashSet<String>()
        ips.firstOrNull { MeshCrypto.isPrivateLanIpv4(it) }?.let {
            out.add(MeshCrypto.formatEndpoint(it, port))
        }
        ips.firstOrNull { MeshCrypto.isPublicRoutableIpv4(it) }?.let {
            out.add(MeshCrypto.formatEndpoint(it, port))
        }
        lastUpnpResult?.takeIf { it.mappedOk }?.let {
            out.add(it.endpoint)
        }
        ips.firstOrNull { MeshCrypto.isGloballyRoutableIpv6(it) }?.let {
            out.add(MeshCrypto.formatEndpoint(it, port))
        }
        return out.toList()
    }

    private fun refreshStateSnapshot(syncMsg: String? = null) {
        if (syncMsg != null) latestSyncSummary = syncMsg
        scope.launch(Dispatchers.IO) {
            emitStateSnapshot(syncMsg)
        }
    }

    private suspend fun emitStateSnapshot(syncMsg: String? = null) {
        val resolvedSyncMsg = syncMsg ?: latestSyncSummary
        if (syncMsg != null) latestSyncSummary = syncMsg
        snapshotMutex.withLock {
            val ips = detectLocalIps()
            val port = if (relayServer.boundPort > 0) relayServer.boundPort else 4848
            val primaryIp = ips.firstOrNull { MeshCrypto.isPrivateLanIpv4(it) }
                ?: ips.firstOrNull { !it.contains(":") }
                ?: ips.firstOrNull()
                ?: "127.0.0.1"
            val primaryEp = MeshCrypto.formatEndpoint(primaryIp, port)
            val globalV6Ip = ips.firstOrNull { MeshCrypto.isGloballyRoutableIpv6(it) }.orEmpty()
            val globalV6Ep = if (globalV6Ip.isNotBlank()) MeshCrypto.formatEndpoint(globalV6Ip, port) else ""
            val upnp = lastUpnpResult
            val stun = lastStunResult
            val publicV4Direct = ips.firstOrNull { MeshCrypto.isPublicRoutableIpv4(it) }
            val dynamicPublicEp = when {
                upnp != null && upnp.mappedOk -> upnp.endpoint
                publicV4Direct != null -> MeshCrypto.formatEndpoint(publicV4Direct, port)
                globalV6Ep.isNotBlank() -> globalV6Ep
                else -> ""
            }
            val natSummary = when {
                upnp != null && upnp.mappedOk -> "UPnP WAN Direct"
                publicV4Direct != null -> "Public IPv4 Direct"
                globalV6Ep.isNotBlank() -> "Global IPv6 Direct"
                stun != null -> "NAT/CGNAT (STUN ${stun.publicIp})"
                ips.any { MeshCrypto.isPrivateLanIpv4(it) } -> "Intranet / LAN Direct"
                else -> "Local Only"
            }
            val advertised = buildAdvertisedEndpoints(ips, port)

            val beacon = MeshCrypto.encodeStealthBluetoothBeacon(primaryIp, port)
            val id = currentIdentity
            val bRunning = bridgeServer?.isRunning == true
            val bPort = bridgeServer?.boundPort ?: 5858
            val bEp = MeshCrypto.formatEndpoint(primaryIp, bPort)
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

            val lanOnline = maxOf(
                livePeerSockets.size,
                runCatching { db.meshDao().getAllPeers().count { it.isOnline } }.getOrDefault(0)
            )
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
                globalIpv6Endpoint = globalV6Ep,
                dynamicPublicEndpoint = dynamicPublicEp,
                stunPublicIp = stun?.publicIp.orEmpty(),
                natSummary = natSummary,
                udpBeaconActive = dynamicDiscovery.isUdpBeaconActive,
                advertisedEndpoints = advertised,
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
                lastSyncMessage = resolvedSyncMsg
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
                if (name.startsWith("tun") || name.startsWith("ppp") || name.startsWith("dummy")) continue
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
            "wss://nos.lol",
            "wss://relay.primal.net",
            "wss://relay.snort.social",
            "wss://relay.damus.io",
            "wss://offchain.pub",
            "wss://nostr.mom"
        )

        @Volatile private var singleton: MeshNetworkManager? = null

        fun getInstance(context: Context): MeshNetworkManager =
            singleton ?: synchronized(this) {
                singleton ?: MeshNetworkManager(context.applicationContext).also { singleton = it }
            }
    }
}
