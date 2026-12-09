package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.model.BitPreferences
import com.example.model.TvDevice
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.bitDataStore: DataStore<Preferences> by preferencesDataStore(name = "bit_remote_prefs")

class BitPreferencesRepository(private val context: Context) {

    private val moshi: Moshi = Moshi.Builder()
        .addLast(KotlinJsonAdapterFactory())
        .build()

    private val tvListType = Types.newParameterizedType(List::class.java, TvDevice::class.java)
    private val tvListAdapter = moshi.adapter<List<TvDevice>>(tvListType)

    private object Keys {
        val SAVED_TVS = stringPreferencesKey("saved_tvs_json")
        val HAPTIC_ENABLED = booleanPreferencesKey("haptic_enabled")
        val DARK_MODE = booleanPreferencesKey("dark_mode")
        val AMOLED_BLACK = booleanPreferencesKey("amoled_black")
        val KEEP_SCREEN_ON = booleanPreferencesKey("keep_screen_on")
        val LAST_SELECTED_TV_ID = stringPreferencesKey("last_selected_tv_id")
    }

    val savedTvsFlow: Flow<List<TvDevice>> = context.bitDataStore.data.map { prefs ->
        val raw = prefs[Keys.SAVED_TVS] ?: return@map emptyList()
        runCatching { tvListAdapter.fromJson(raw) }.getOrNull().orEmpty()
    }

    val preferencesFlow: Flow<BitPreferences> = context.bitDataStore.data.map { prefs ->
        BitPreferences(
            hapticEnabled = prefs[Keys.HAPTIC_ENABLED] ?: true,
            darkMode = prefs[Keys.DARK_MODE] ?: true,
            amoledBlack = prefs[Keys.AMOLED_BLACK] ?: false,
            keepScreenOn = prefs[Keys.KEEP_SCREEN_ON] ?: true,
            lastSelectedTvId = prefs[Keys.LAST_SELECTED_TV_ID]
        )
    }

    suspend fun saveOrUpdateTv(device: TvDevice) {
        context.bitDataStore.edit { prefs ->
            val current = prefs[Keys.SAVED_TVS]
                ?.let { runCatching { tvListAdapter.fromJson(it) }.getOrNull() }
                .orEmpty()
                .toMutableList()
            val updatedDevice = device.copy(isSaved = true, lastSeenMillis = System.currentTimeMillis())
            val existingIdx = current.indexOfFirst {
                it.id == updatedDevice.id ||
                    (it.ipAddress == updatedDevice.ipAddress && it.protocol == updatedDevice.protocol)
            }
            if (existingIdx >= 0) {
                val mergedToken = updatedDevice.authToken ?: current[existingIdx].authToken
                current[existingIdx] = updatedDevice.copy(authToken = mergedToken)
            } else {
                current.add(0, updatedDevice)
            }
            prefs[Keys.SAVED_TVS] = tvListAdapter.toJson(current)
            prefs[Keys.LAST_SELECTED_TV_ID] = updatedDevice.id
        }
    }

    suspend fun removeSavedTv(deviceId: String) {
        context.bitDataStore.edit { prefs ->
            val current = prefs[Keys.SAVED_TVS]
                ?.let { runCatching { tvListAdapter.fromJson(it) }.getOrNull() }
                .orEmpty()
                .filterNot { it.id == deviceId }
            prefs[Keys.SAVED_TVS] = tvListAdapter.toJson(current)
            if (prefs[Keys.LAST_SELECTED_TV_ID] == deviceId) {
                prefs.remove(Keys.LAST_SELECTED_TV_ID)
            }
        }
    }

    suspend fun updateAuthToken(deviceId: String, token: String) {
        context.bitDataStore.edit { prefs ->
            val current = prefs[Keys.SAVED_TVS]
                ?.let { runCatching { tvListAdapter.fromJson(it) }.getOrNull() }
                .orEmpty()
                .map { if (it.id == deviceId) it.copy(authToken = token) else it }
            prefs[Keys.SAVED_TVS] = tvListAdapter.toJson(current)
        }
    }

    suspend fun setLastSelectedTv(deviceId: String?) {
        context.bitDataStore.edit { prefs ->
            if (deviceId == null) {
                prefs.remove(Keys.LAST_SELECTED_TV_ID)
            } else {
                prefs[Keys.LAST_SELECTED_TV_ID] = deviceId
            }
        }
    }

    suspend fun updatePreferences(
        hapticEnabled: Boolean? = null,
        darkMode: Boolean? = null,
        amoledBlack: Boolean? = null,
        keepScreenOn: Boolean? = null
    ) {
        context.bitDataStore.edit { prefs ->
            hapticEnabled?.let { prefs[Keys.HAPTIC_ENABLED] = it }
            darkMode?.let { prefs[Keys.DARK_MODE] = it }
            amoledBlack?.let { prefs[Keys.AMOLED_BLACK] = it }
            keepScreenOn?.let { prefs[Keys.KEEP_SCREEN_ON] = it }
        }
    }
}
