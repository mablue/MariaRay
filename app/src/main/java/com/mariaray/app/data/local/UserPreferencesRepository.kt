package com.mariaray.app.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.mariaray.app.data.model.ChameleonSkin
import com.mariaray.app.data.model.DesyncMode
import com.mariaray.app.data.model.ProxySortConfig
import com.mariaray.app.data.model.RoutingMode
import com.mariaray.app.ui.i18n.AppLanguage
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "mariaray_prefs")

data class UserSettings(
    val routingMode: RoutingMode = RoutingMode.SMART_BYPASS,
    val utlsFingerprint: String = "chrome",
    val preferSingBox: Boolean = true,
    val enableMux: Boolean = false,
    val tcpConcurrency: Int = 64,
    val probeConcurrency: Int = 16,
    val maxServiceCheckCount: Int = 6,
    val autoConnectBest: Boolean = true,
    val requiredServices: Set<String> = emptySet(),
    val bypassApps: Set<String> = emptySet(),
    val githubToken: String = "",
    val githubUser: String = "",
    val githubClientId: String = "",
    val githubLastPublishedUrl: String = "",
    val customInput: String = "",
    val meshAlias: String = "",
    val meshPrivateKeyB64: String = "",
    val meshPublicKeyB64: String = "",
    val meshRelayPort: Int = 4848,
    val meshAutoRelay: Boolean = true,
    val antiDpiDesyncEnabled: Boolean = true,
    val preferredSkin: ChameleonSkin = ChameleonSkin.AUTO_ROTATE,
    val autoEvolveEnabled: Boolean = true,
    val stealthDiscoveryEnabled: Boolean = true,
    val pinnedDesyncMode: DesyncMode? = null,
    val bridgePort: Int = 5858,
    val autoRefreshProxies: Boolean = false,
    val autoRefreshIntervalMinutes: Int = 5,
    val proxySortConfig: ProxySortConfig = ProxySortConfig(),
    val appLanguage: AppLanguage = AppLanguage.SYSTEM,
    val customMeshRelays: List<String> = emptyList(),
    val sourcesSeeded: Boolean = false
)

class UserPreferencesRepository(private val context: Context) {
    private object Keys {
        val ROUTING_MODE = stringPreferencesKey("routing_mode")
        val UTLS_FP = stringPreferencesKey("utls_fp")
        val PREFER_SINGBOX = booleanPreferencesKey("prefer_singbox")
        val ENABLE_MUX = booleanPreferencesKey("enable_mux")
        val TCP_CONCURRENCY = intPreferencesKey("tcp_concurrency")
        val PROBE_CONCURRENCY = intPreferencesKey("probe_concurrency")
        val MAX_SERVICE_CHECK = intPreferencesKey("max_service_check")
        val AUTO_CONNECT = booleanPreferencesKey("auto_connect")
        val REQUIRED_SERVICES = stringSetPreferencesKey("required_services")
        val BYPASS_APPS = stringSetPreferencesKey("bypass_apps")
        val GH_TOKEN = stringPreferencesKey("gh_token")
        val GH_USER = stringPreferencesKey("gh_user")
        val GH_CLIENT_ID = stringPreferencesKey("gh_client_id")
        val GH_LAST_URL = stringPreferencesKey("gh_last_url")
        val CUSTOM_INPUT = stringPreferencesKey("custom_input")
        val MESH_ALIAS = stringPreferencesKey("mesh_alias")
        val MESH_PRIV = stringPreferencesKey("mesh_priv")
        val MESH_PUB = stringPreferencesKey("mesh_pub")
        val MESH_PORT = intPreferencesKey("mesh_port")
        val MESH_AUTO_RELAY = booleanPreferencesKey("mesh_auto_relay")
        val ANTI_DPI_DESYNC = booleanPreferencesKey("anti_dpi_desync")
        val PREFERRED_SKIN = stringPreferencesKey("preferred_skin")
        val AUTO_EVOLVE = booleanPreferencesKey("auto_evolve")
        val STEALTH_DISCOVERY = booleanPreferencesKey("stealth_discovery")
        val PINNED_DESYNC = stringPreferencesKey("pinned_desync")
        val BRIDGE_PORT = intPreferencesKey("bridge_port")
        val AUTO_REFRESH_PROXIES = booleanPreferencesKey("auto_refresh_proxies")
        val AUTO_REFRESH_INTERVAL_MIN = intPreferencesKey("auto_refresh_interval_min")
        val PROXY_SORT_CONFIG = stringPreferencesKey("proxy_sort_config")
        val APP_LANGUAGE = stringPreferencesKey("app_language")
        val CUSTOM_MESH_RELAYS = stringPreferencesKey("custom_mesh_relays")
        val SOURCES_SEEDED = booleanPreferencesKey("sources_seeded")
    }

    val settings: Flow<UserSettings> = context.dataStore.data.map { p ->
        UserSettings(
            routingMode = runCatching {
                RoutingMode.valueOf(p[Keys.ROUTING_MODE] ?: RoutingMode.SMART_BYPASS.name)
            }.getOrDefault(RoutingMode.SMART_BYPASS),
            utlsFingerprint = p[Keys.UTLS_FP] ?: "chrome",
            preferSingBox = p[Keys.PREFER_SINGBOX] ?: true,
            enableMux = p[Keys.ENABLE_MUX] ?: false,
            tcpConcurrency = p[Keys.TCP_CONCURRENCY] ?: 64,
            probeConcurrency = p[Keys.PROBE_CONCURRENCY] ?: 16,
            maxServiceCheckCount = p[Keys.MAX_SERVICE_CHECK] ?: 6,
            autoConnectBest = p[Keys.AUTO_CONNECT] ?: true,
            requiredServices = p[Keys.REQUIRED_SERVICES] ?: emptySet(),
            bypassApps = p[Keys.BYPASS_APPS] ?: emptySet(),
            githubToken = p[Keys.GH_TOKEN] ?: "",
            githubUser = p[Keys.GH_USER] ?: "",
            githubClientId = p[Keys.GH_CLIENT_ID] ?: "",
            githubLastPublishedUrl = p[Keys.GH_LAST_URL] ?: "",
            customInput = p[Keys.CUSTOM_INPUT] ?: "",
            meshAlias = p[Keys.MESH_ALIAS] ?: "",
            meshPrivateKeyB64 = p[Keys.MESH_PRIV] ?: "",
            meshPublicKeyB64 = p[Keys.MESH_PUB] ?: "",
            meshRelayPort = p[Keys.MESH_PORT] ?: 4848,
            meshAutoRelay = p[Keys.MESH_AUTO_RELAY] ?: true,
            antiDpiDesyncEnabled = p[Keys.ANTI_DPI_DESYNC] ?: true,
            preferredSkin = runCatching {
                ChameleonSkin.valueOf(p[Keys.PREFERRED_SKIN] ?: ChameleonSkin.AUTO_ROTATE.name)
            }.getOrDefault(ChameleonSkin.AUTO_ROTATE),
            autoEvolveEnabled = p[Keys.AUTO_EVOLVE] ?: true,
            stealthDiscoveryEnabled = p[Keys.STEALTH_DISCOVERY] ?: true,
            pinnedDesyncMode = p[Keys.PINNED_DESYNC]?.takeIf { it.isNotBlank() }?.let {
                runCatching { DesyncMode.valueOf(it) }.getOrNull()
            },
            bridgePort = p[Keys.BRIDGE_PORT] ?: 5858,
            autoRefreshProxies = p[Keys.AUTO_REFRESH_PROXIES] ?: false,
            autoRefreshIntervalMinutes = (p[Keys.AUTO_REFRESH_INTERVAL_MIN] ?: 5).coerceIn(3, 30),
            proxySortConfig = p[Keys.PROXY_SORT_CONFIG]?.let { raw ->
                runCatching { Json.decodeFromString<ProxySortConfig>(raw) }.getOrNull()
            } ?: ProxySortConfig(),
            appLanguage = p[Keys.APP_LANGUAGE]?.let { code ->
                AppLanguage.entries.firstOrNull { it.code == code || it.name == code }
            } ?: AppLanguage.SYSTEM,
            customMeshRelays = p[Keys.CUSTOM_MESH_RELAYS]?.let { raw ->
                runCatching { Json.decodeFromString<List<String>>(raw) }.getOrNull()
            } ?: emptyList(),
            sourcesSeeded = p[Keys.SOURCES_SEEDED] ?: false
        )
    }

    suspend fun setRoutingMode(mode: RoutingMode) {
        context.dataStore.edit { it[Keys.ROUTING_MODE] = mode.name }
    }

    suspend fun setUtlsFingerprint(fp: String) {
        context.dataStore.edit { it[Keys.UTLS_FP] = fp }
    }

    suspend fun setPreferSingBox(prefer: Boolean) {
        context.dataStore.edit { it[Keys.PREFER_SINGBOX] = prefer }
    }

    suspend fun setEnableMux(enable: Boolean) {
        context.dataStore.edit { it[Keys.ENABLE_MUX] = enable }
    }

    suspend fun setConcurrency(tcp: Int, probe: Int) {
        context.dataStore.edit {
            it[Keys.TCP_CONCURRENCY] = tcp.coerceIn(16, 128)
            it[Keys.PROBE_CONCURRENCY] = probe.coerceIn(4, 32)
        }
    }

    suspend fun toggleRequiredService(serviceId: String) {
        context.dataStore.edit { prefs ->
            val cur = prefs[Keys.REQUIRED_SERVICES] ?: emptySet()
            prefs[Keys.REQUIRED_SERVICES] = if (serviceId in cur) cur - serviceId else cur + serviceId
        }
    }

    suspend fun toggleBypassApp(packageName: String) {
        context.dataStore.edit { prefs ->
            val cur = prefs[Keys.BYPASS_APPS] ?: emptySet()
            prefs[Keys.BYPASS_APPS] = if (packageName in cur) cur - packageName else cur + packageName
        }
    }

    suspend fun saveGitHubAuth(token: String, username: String) {
        context.dataStore.edit {
            it[Keys.GH_TOKEN] = token
            it[Keys.GH_USER] = username
        }
    }

    suspend fun saveGitHubClientId(clientId: String) {
        context.dataStore.edit { it[Keys.GH_CLIENT_ID] = clientId.trim() }
    }

    suspend fun saveLastPublishedUrl(url: String) {
        context.dataStore.edit { it[Keys.GH_LAST_URL] = url }
    }

    suspend fun saveCustomInput(input: String) {
        context.dataStore.edit { it[Keys.CUSTOM_INPUT] = input }
    }

    suspend fun saveMeshIdentity(alias: String, privB64: String, pubB64: String) {
        context.dataStore.edit {
            it[Keys.MESH_ALIAS] = alias
            it[Keys.MESH_PRIV] = privB64
            it[Keys.MESH_PUB] = pubB64
        }
    }

    suspend fun setMeshAlias(alias: String) {
        context.dataStore.edit { it[Keys.MESH_ALIAS] = alias.trim().take(24) }
    }

    suspend fun setMeshAutoRelay(enabled: Boolean) {
        context.dataStore.edit { it[Keys.MESH_AUTO_RELAY] = enabled }
    }

    suspend fun setAntiDpiDesync(enabled: Boolean) {
        context.dataStore.edit { it[Keys.ANTI_DPI_DESYNC] = enabled }
    }

    suspend fun setPreferredSkin(skin: ChameleonSkin) {
        context.dataStore.edit { it[Keys.PREFERRED_SKIN] = skin.name }
    }

    suspend fun setAutoEvolve(enabled: Boolean) {
        context.dataStore.edit { it[Keys.AUTO_EVOLVE] = enabled }
    }

    suspend fun setStealthDiscovery(enabled: Boolean) {
        context.dataStore.edit { it[Keys.STEALTH_DISCOVERY] = enabled }
    }

    suspend fun setPinnedDesyncMode(mode: DesyncMode?) {
        context.dataStore.edit { it[Keys.PINNED_DESYNC] = mode?.name ?: "" }
    }

    suspend fun setAutoRefreshProxies(enabled: Boolean) {
        context.dataStore.edit { it[Keys.AUTO_REFRESH_PROXIES] = enabled }
    }

    suspend fun setAutoRefreshIntervalMinutes(minutes: Int) {
        context.dataStore.edit { it[Keys.AUTO_REFRESH_INTERVAL_MIN] = minutes.coerceIn(3, 30) }
    }

    suspend fun setProxySortConfig(config: ProxySortConfig) {
        context.dataStore.edit { it[Keys.PROXY_SORT_CONFIG] = Json.encodeToString(config) }
    }

    suspend fun setAppLanguage(language: AppLanguage) {
        context.dataStore.edit { it[Keys.APP_LANGUAGE] = language.code }
    }

    suspend fun addCustomMeshRelay(url: String) {
        context.dataStore.edit { prefs ->
            val current = prefs[Keys.CUSTOM_MESH_RELAYS]?.let { raw ->
                runCatching { Json.decodeFromString<List<String>>(raw) }.getOrNull()
            } ?: emptyList()
            val updated = (listOf(url) + current.filterNot { it.equals(url, ignoreCase = true) }).take(20)
            prefs[Keys.CUSTOM_MESH_RELAYS] = Json.encodeToString(updated)
        }
    }

    suspend fun removeCustomMeshRelay(url: String) {
        context.dataStore.edit { prefs ->
            val current = prefs[Keys.CUSTOM_MESH_RELAYS]?.let { raw ->
                runCatching { Json.decodeFromString<List<String>>(raw) }.getOrNull()
            } ?: emptyList()
            val updated = current.filterNot { it.equals(url, ignoreCase = true) }
            prefs[Keys.CUSTOM_MESH_RELAYS] = Json.encodeToString(updated)
        }
    }

    suspend fun markSourcesSeeded() {
        context.dataStore.edit { it[Keys.SOURCES_SEEDED] = true }
    }
}
