package com.mariaray.app.core.mesh

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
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
import java.net.NetworkInterface
import java.util.concurrent.TimeUnit

data class MeshRelayState(
    val isRunning: Boolean = false,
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
    val lastSyncMessage: String = "Relay ready"
)

class MeshNetworkManager(context: Context) {
    private val appContext = context.applicationContext
    private val db = MariaDatabase.get(appContext)
    private val prefs = UserPreferencesRepository(appContext)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val nsdManager = appContext.getSystemService(Context.NSD_SERVICE) as? NsdManager

    private val wsClient = OkHttpClient.Builder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(6, TimeUnit.SECONDS)
        .writeTimeout(4, TimeUnit.SECONDS)
        .build()

    private val _state = MutableStateFlow(MeshRelayState())
    val state: StateFlow<MeshRelayState> = _state.asStateFlow()

    @Volatile private var currentIdentity: MeshIdentity? = null
    @Volatile private var stealthDiscoveryEnabled: Boolean = true
    @Volatile private var bridgeServer: com.mariaray.app.core.stealth.FreedomBridgeServer? = null
    @Volatile private var bridgeSecretB64: String = ""
    @Volatile private var preferredBridgeSkinName: String = "AUTO_ROTATE"
    private var syncLoopJob: Job? = null
    private var registrationListener: NsdManager.RegistrationListener? = null
    private var discoveryListener: NsdManager.DiscoveryListener? = null

    private val relayServer = LocalNostrRelayServer(
        onIncomingEvent = { decoded -> persistIncomingDecodedEvent(decoded) },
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
                            label = "Gossip $ep",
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
        ) ?: MeshCrypto.generateIdentity("Node-${Build.MODEL.take(8)}").also { gen ->
            prefs.saveMeshIdentity(gen.alias, gen.privateKeyB64, gen.publicKeyB64)
        }
        currentIdentity = loaded

        // Seed core public survival channels if missing
        val now = System.currentTimeMillis()
        db.meshDao().insertChannelsIfMissing(
            listOf(
                MeshChannelEntity(
                    channelId = "iran-survive",
                    name = "#iran-survive",
                    description = "Open intranet & offline survival broadcast (signed Nostr gossip)",
                    isPrivate = false,
                    secretKeyB64 = "",
                    createdAt = now,
                    lastActivityAt = now
                ),
                MeshChannelEntity(
                    channelId = "proxy-drop",
                    name = "#proxy-drop",
                    description = "Share working VPN/anti-DPI configs peer-to-peer during blackouts",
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
            refreshStateSnapshot("Initialized")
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
            refreshStateSnapshot("Relay listening on :$port (Stealth=${stealthDiscoveryEnabled})")

            syncLoopJob?.cancel()
            syncLoopJob = scope.launch {
                while (isActive && relayServer.isRunning) {
                    syncAllPeersOnce()
                    delay(10_000L)
                }
            }
        }
    }

    fun stopRelay() {
        syncLoopJob?.cancel()
        stopMdns()
        relayServer.stop()
        refreshStateSnapshot("Relay paused")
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
            refreshStateSnapshot("Freedom Bridge ON :${srv.boundPort} (${settings.preferredSkin.badge})")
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
        refreshStateSnapshot("Alias updated to $clean")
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
        val kind = if (ch.isPrivate) 44 else if (attachedProxyUri.isNotBlank()) 43 else 42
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
        scope.launch { syncAllPeersOnce() }
        return true
    }

    suspend fun createChannel(name: String, isPrivate: Boolean): MeshChannelEntity {
        val cleanName = name.trim().ifBlank { if (isPrivate) "Secure Group" else "channel" }
        val formattedName = if (!isPrivate && !cleanName.startsWith("#")) "#$cleanName" else cleanName
        val id = if (isPrivate) MeshCrypto.generateRoomId()
        else formattedName.lowercase().replace(Regex("[^a-z0-9_-]"), "-").trim('-').ifBlank { MeshCrypto.generateRoomId() }
        val secret = if (isPrivate) MeshCrypto.generateRoomSecret() else ""
        val now = System.currentTimeMillis()
        val entity = MeshChannelEntity(
            channelId = id,
            name = formattedName,
            description = if (isPrivate) "AES-256-GCM Encrypted Private Mesh Group" else "Open P2P Nostr Channel",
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
            ?: return "Unrecognized format. Paste IP:Port, stealth BT tag, st1:... bridge, or mray:// invite."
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
                scope.launch { syncAllPeersOnce() }
                "Added peer ${parsed.endpoint} (${parsed.source})"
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
                "Added Freedom Bridge '${parsed.alias}' (${parsed.endpoint}) [${parsed.skin}]"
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
                scope.launch { syncAllPeersOnce() }
                "Joined ${parsed.name}"
            }
        }
    }

    suspend fun removePeer(endpoint: String) {
        db.meshDao().deletePeer(endpoint)
    }

    suspend fun syncAllPeersOnce() {
        val peers = db.meshDao().getAllPeers()
        if (peers.isEmpty()) return
        val myIps = detectLocalIps().toSet()
        val myPort = relayServer.boundPort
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
        val msg = if (syncedPeers > 0) {
            "Synced $syncedPeers/${peers.size} peers (+$totalNew new msgs)"
        } else {
            "Scanning ${peers.size} peers on intranet/LAN..."
        }
        refreshStateSnapshot(msg)
    }

    private suspend fun syncWithSinglePeer(peer: MeshPeerEntity): Int {
        val wsUrl = "ws://${peer.endpoint}/"
        val done = CompletableDeferred<Int>()
        var newlyInserted = 0
        val recentEvents = db.meshDao().getEventsSince(0L, 60)
        val knownPeers = db.meshDao().getAllPeers().map { it.endpoint }.take(20)

        val ws = wsClient.newWebSocket(
            Request.Builder().url(wsUrl).build(),
            object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    val since = ((peer.lastSyncAt / 1000L) - 3600L).coerceAtLeast(0L)
                    webSocket.send(
                        JSONArray().put("REQ").put("sync1").put(JSONObject().put("since", since)).toString()
                    )
                    for (ev in recentEvents) {
                        runCatching {
                            webSocket.send(JSONArray().put("EVENT").put(JSONObject(ev.rawJson)).toString())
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
                                if (persistIncomingDecodedEvent(decoded)) {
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
                                            MeshPeerEntity(ep, "Gossip $ep", "GOSSIP", false, now, 0L, 0)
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

        val result = withTimeoutOrNull(4500L) { done.await() } ?: -1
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

    private suspend fun persistIncomingDecodedEvent(decoded: DecodedMeshEvent): Boolean {
        if (db.meshDao().hasEvent(decoded.eventId)) return false

        val existingChannel = db.meshDao().getChannel(decoded.channelId)
        val plaintext = if (decoded.isEncrypted) {
            if (existingChannel != null && existingChannel.secretKeyB64.isNotBlank()) {
                MeshCrypto.decryptText(decoded.content, existingChannel.secretKeyB64)
                    ?: "[Encrypted message — room key required]"
            } else {
                // Blind store-and-forward relay for unknown private rooms!
                "[Encrypted relay envelope]"
            }
        } else {
            decoded.content
        }

        // Only auto-create public channels when receiving unknown open channel IDs
        if (existingChannel == null && !decoded.isEncrypted) {
            val now = System.currentTimeMillis()
            db.meshDao().upsertChannel(
                MeshChannelEntity(
                    channelId = decoded.channelId,
                    name = "#${decoded.channelId}",
                    description = "Discovered via P2P Nostr mesh",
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
        val alias = currentIdentity?.alias?.replace(Regex("[^A-Za-z0-9_-]"), "")?.take(12).orEmpty().ifBlank { "Node" }
        val activeType = if (stealthDiscoveryEnabled) {
            MeshCrypto.stealthMdnsServiceType()
        } else {
            "_mariaray-nostr._tcp."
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
        runCatching { discoveryListener?.let { mgr.stopServiceDiscovery(it) } }
        val targetType = if (stealthDiscoveryEnabled) {
            MeshCrypto.stealthMdnsServiceType()
        } else {
            "_mariaray-nostr._tcp."
        }
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) {}
            override fun onServiceFound(service: NsdServiceInfo) {
                val foundType = service.serviceType
                val matchesTarget = foundType.contains(targetType.trimEnd('.')) || foundType.contains("mariaray-nostr")
                if (!matchesTarget) return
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
                                val now = System.currentTimeMillis()
                                db.meshDao().upsertPeer(
                                    MeshPeerEntity(
                                        endpoint = ep,
                                        label = resolved.serviceName.ifBlank { "LAN Peer" },
                                        discoverySource = if (stealthDiscoveryEnabled) "MDNS_STEALTH" else "MDNS",
                                        isOnline = true,
                                        lastSeenAt = now,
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
        discoveryListener = listener
        runCatching { mgr.discoverServices(targetType, NsdManager.PROTOCOL_DNS_SD, listener) }
    }

    private fun stopMdns() {
        val mgr = nsdManager ?: return
        runCatching { registrationListener?.let { mgr.unregisterService(it) } }
        runCatching { discoveryListener?.let { mgr.stopServiceDiscovery(it) } }
        registrationListener = null
        discoveryListener = null
    }

    private fun refreshStateSnapshot(syncMsg: String) {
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
                alias = id?.alias ?: "BridgeNode",
                endpoint = bEp,
                skin = preferredBridgeSkinName,
                secretB64 = bridgeSecretB64
            )
        } else ""
        _state.value = MeshRelayState(
            isRunning = relayServer.isRunning,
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
            identityAlias = id?.alias ?: "MariaNode",
            identityShortPub = id?.pubIdHex?.take(12).orEmpty(),
            lastSyncMessage = syncMsg
        )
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
}
