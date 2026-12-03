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
import com.mariaray.app.data.model.RoutingMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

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
    val customInput: String = ""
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
            customInput = p[Keys.CUSTOM_INPUT] ?: ""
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
}
