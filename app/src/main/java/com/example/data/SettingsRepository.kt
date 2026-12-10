package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.data.model.ConnectionConfig
import com.example.data.model.StageOutfit
import com.example.data.model.StageScene
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

private val Context.kikimoraDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "kikimora_companion_prefs"
)

internal fun rememberLanUrls(preferred: String, saved: List<String>): List<String> =
    (listOf(preferred) + saved).mapNotNull { it.trim().toHttpUrlOrNull()?.toString()?.trimEnd('/') }
        .filter(BackendRoutes::isLanAddress).distinct().take(4)

internal fun isQuickTunnelUrl(raw: String): Boolean {
    val url = raw.toHttpUrlOrNull() ?: return false
    return url.scheme == "https" && Regex("[a-z0-9-]+[.]trycloudflare[.]com").matches(url.host) &&
        url.port == 443 && url.encodedPath == "/" && url.query == null && url.fragment == null &&
        url.username.isEmpty() && url.password.isEmpty()
}

internal fun refreshPublicUrl(current: String, candidate: String?): String =
    if (candidate != null && isQuickTunnelUrl(candidate) && (current.isBlank() || isQuickTunnelUrl(current))) {
        candidate.removeSuffix("/")
    } else current

class SettingsRepository(private val context: Context) {

    private object Keys {
        val SERVER_URL = stringPreferencesKey("server_url")
        val LAN_SERVER_URL = stringPreferencesKey("lan_server_url")
        val SAVED_LAN_URLS = stringPreferencesKey("saved_lan_urls")
        val PUBLIC_SERVER_URL = stringPreferencesKey("public_server_url")
        val AUTH_TOKEN = stringPreferencesKey("auth_token")
        val USE_DEMO_MODE = booleanPreferencesKey("use_demo_mode")
        val AUTO_PLAY_VOICE = booleanPreferencesKey("auto_play_voice")
        val PET_SCALE = floatPreferencesKey("pet_scale")
        val DRAG_INTERACTION_ENABLED = booleanPreferencesKey("drag_interaction_enabled")
        val STAGE_SCENE = stringPreferencesKey("stage_scene")
        val BEDROOM_LIGHTS_OFF = booleanPreferencesKey("bedroom_lights_off")
        val HEARTBEAT_KEEPALIVE = booleanPreferencesKey("heartbeat_keepalive")
        val STAGE_OUTFIT = stringPreferencesKey("stage_outfit")
    }

    val configFlow: Flow<ConnectionConfig> = context.kikimoraDataStore.data.map { prefs ->
        val url = prefs[Keys.SERVER_URL].orEmpty()
        val lan = prefs[Keys.LAN_SERVER_URL] ?: url.takeIf { BackendRoutes.isLanAddress(it) }.orEmpty()
        val remote = prefs[Keys.PUBLIC_SERVER_URL] ?: url.takeUnless { BackendRoutes.isLanAddress(it) }.orEmpty()
        val token = prefs[Keys.AUTH_TOKEN].orEmpty()
        val useDemo = prefs[Keys.USE_DEMO_MODE] ?: (lan.isBlank() && remote.isBlank())
        val autoPlay = prefs[Keys.AUTO_PLAY_VOICE] ?: true
        val petScale = (prefs[Keys.PET_SCALE] ?: 1.0f).coerceIn(0.65f, 1.35f)
        val dragEnabled = prefs[Keys.DRAG_INTERACTION_ENABLED] ?: false
        val stageSceneId = prefs[Keys.STAGE_SCENE] ?: StageScene.BEDROOM.id
        val bedroomLightsOff = prefs[Keys.BEDROOM_LIGHTS_OFF] ?: false
        ConnectionConfig(
            serverUrl = "",
            token = token,
            useDemoMode = useDemo,
            autoPlayVoice = autoPlay,
            petScale = petScale,
            dragInteractionEnabled = dragEnabled,
            stageSceneId = stageSceneId,
            bedroomLightsOff = bedroomLightsOff,
            stageOutfit = StageOutfit.fromId(prefs[Keys.STAGE_OUTFIT]),
            lanServerUrl = lan,
            publicServerUrl = remote,
            savedLanUrls = rememberLanUrls(lan, prefs[Keys.SAVED_LAN_URLS].orEmpty().lines())
        )
    }

    val heartbeatKeepalive: Flow<Boolean> = context.kikimoraDataStore.data.map {
        it[Keys.HEARTBEAT_KEEPALIVE] ?: false
    }

    suspend fun setHeartbeatKeepalive(enabled: Boolean) {
        context.kikimoraDataStore.edit { it[Keys.HEARTBEAT_KEEPALIVE] = enabled }
    }

    suspend fun saveConnection(config: ConnectionConfig) {
        context.kikimoraDataStore.edit { prefs ->
            val remembered = if (prefs[Keys.AUTH_TOKEN].orEmpty() == config.token) {
                listOf(prefs[Keys.LAN_SERVER_URL].orEmpty()) + prefs[Keys.SAVED_LAN_URLS].orEmpty().lines()
            } else emptyList()
            prefs[Keys.LAN_SERVER_URL] = config.lanServerUrl
            prefs[Keys.SAVED_LAN_URLS] = rememberLanUrls(config.lanServerUrl, remembered).joinToString("\n")
            prefs[Keys.PUBLIC_SERVER_URL] = config.publicServerUrl
            prefs[Keys.AUTH_TOKEN] = config.token
            prefs[Keys.USE_DEMO_MODE] = config.useDemoMode
        }
    }

    internal suspend fun rememberVerifiedLan(token: String, lanUrl: String, tunnelUrl: String?): Boolean {
        var saved = false
        context.kikimoraDataStore.edit { prefs ->
            if (prefs[Keys.AUTH_TOKEN].orEmpty() != token) return@edit
            val legacy = prefs[Keys.SERVER_URL].orEmpty()
            val previous = prefs[Keys.LAN_SERVER_URL] ?: legacy.takeIf(BackendRoutes::isLanAddress).orEmpty()
            val remembered = listOf(previous) + prefs[Keys.SAVED_LAN_URLS].orEmpty().lines()
            val publicUrl = prefs[Keys.PUBLIC_SERVER_URL] ?: legacy.takeUnless(BackendRoutes::isLanAddress).orEmpty()
            prefs[Keys.LAN_SERVER_URL] = lanUrl
            prefs[Keys.SAVED_LAN_URLS] = rememberLanUrls(lanUrl, remembered).joinToString("\n")
            prefs[Keys.PUBLIC_SERVER_URL] = refreshPublicUrl(publicUrl, tunnelUrl)
            saved = true
        }
        return saved
    }

    suspend fun setDemoMode(enabled: Boolean) {
        context.kikimoraDataStore.edit { prefs ->
            prefs[Keys.USE_DEMO_MODE] = enabled
        }
    }

    suspend fun setAutoPlayVoice(enabled: Boolean) {
        context.kikimoraDataStore.edit { prefs ->
            prefs[Keys.AUTO_PLAY_VOICE] = enabled
        }
    }

    suspend fun setPetScale(scale: Float) {
        context.kikimoraDataStore.edit { prefs ->
            prefs[Keys.PET_SCALE] = scale.coerceIn(0.65f, 1.35f)
        }
    }

    suspend fun setDragInteractionEnabled(enabled: Boolean) {
        context.kikimoraDataStore.edit { prefs ->
            prefs[Keys.DRAG_INTERACTION_ENABLED] = enabled
        }
    }

    suspend fun setStageSceneId(id: String) {
        context.kikimoraDataStore.edit { prefs ->
            prefs[Keys.STAGE_SCENE] = id
        }
    }

    suspend fun setBedroomLightsOff(off: Boolean) {
        context.kikimoraDataStore.edit { prefs ->
            prefs[Keys.BEDROOM_LIGHTS_OFF] = off
        }
    }

    suspend fun setStageOutfit(outfit: StageOutfit) {
        context.kikimoraDataStore.edit { it[Keys.STAGE_OUTFIT] = outfit.id }
    }
}
