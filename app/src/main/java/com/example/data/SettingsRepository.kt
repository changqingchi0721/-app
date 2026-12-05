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

private val Context.kikimoraDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "kikimora_companion_prefs"
)

class SettingsRepository(private val context: Context) {

    private object Keys {
        val SERVER_URL = stringPreferencesKey("server_url")
        val AUTH_TOKEN = stringPreferencesKey("auth_token")
        val USE_DEMO_MODE = booleanPreferencesKey("use_demo_mode")
        val AUTO_PLAY_VOICE = booleanPreferencesKey("auto_play_voice")
        val PET_SCALE = floatPreferencesKey("pet_scale")
        val DRAG_INTERACTION_ENABLED = booleanPreferencesKey("drag_interaction_enabled")
        val STAGE_SCENE = stringPreferencesKey("stage_scene")
        val STAGE_OUTFIT = stringPreferencesKey("stage_outfit")
    }

    val configFlow: Flow<ConnectionConfig> = context.kikimoraDataStore.data.map { prefs ->
        val url = prefs[Keys.SERVER_URL].orEmpty()
        val token = prefs[Keys.AUTH_TOKEN].orEmpty()
        val useDemo = prefs[Keys.USE_DEMO_MODE] ?: url.isBlank()
        val autoPlay = prefs[Keys.AUTO_PLAY_VOICE] ?: true
        val petScale = (prefs[Keys.PET_SCALE] ?: 1.0f).coerceIn(0.65f, 1.35f)
        val dragEnabled = prefs[Keys.DRAG_INTERACTION_ENABLED] ?: false
        val stageSceneId = prefs[Keys.STAGE_SCENE] ?: StageScene.BEDROOM.id
        ConnectionConfig(
            serverUrl = url,
            token = token,
            useDemoMode = useDemo,
            autoPlayVoice = autoPlay,
            petScale = petScale,
            dragInteractionEnabled = dragEnabled,
            stageSceneId = stageSceneId,
            stageOutfit = StageOutfit.fromId(prefs[Keys.STAGE_OUTFIT])
        )
    }

    suspend fun saveConnection(serverUrl: String, token: String, useDemoMode: Boolean) {
        context.kikimoraDataStore.edit { prefs ->
            prefs[Keys.SERVER_URL] = serverUrl.trim().trimEnd('/')
            prefs[Keys.AUTH_TOKEN] = token.trim()
            prefs[Keys.USE_DEMO_MODE] = useDemoMode
        }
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

    suspend fun setStageOutfit(outfit: StageOutfit) {
        context.kikimoraDataStore.edit { it[Keys.STAGE_OUTFIT] = outfit.id }
    }
}
