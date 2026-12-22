package com.example.data.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.data.model.MapLayerStyle
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.roomlyDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "roomly_preferences"
)

class MapPreferencesStore(private val context: Context) {
    private val mapStyleKey = stringPreferencesKey("last_map_layer_style")
    private val speakerphoneDefaultKey = booleanPreferencesKey("speakerphone_default")
    private val coordinateGridKey = booleanPreferencesKey("show_coordinate_grid")
    private val showEstablishmentsKey = booleanPreferencesKey("show_establishments_pois")

    val selectedMapStyle: Flow<MapLayerStyle> =
        context.roomlyDataStore.data.map { prefs ->
            MapLayerStyle.fromId(prefs[mapStyleKey])
        }

    val speakerphoneDefault: Flow<Boolean> =
        context.roomlyDataStore.data.map { prefs ->
            prefs[speakerphoneDefaultKey] ?: true
        }

    val showCoordinateGrid: Flow<Boolean> =
        context.roomlyDataStore.data.map { prefs ->
            prefs[coordinateGridKey] ?: true
        }

    val showEstablishments: Flow<Boolean> =
        context.roomlyDataStore.data.map { prefs ->
            prefs[showEstablishmentsKey] ?: true
        }

    suspend fun saveMapStyle(style: MapLayerStyle) {
        context.roomlyDataStore.edit { prefs ->
            prefs[mapStyleKey] = style.id
        }
    }

    suspend fun saveSpeakerphoneDefault(enabled: Boolean) {
        context.roomlyDataStore.edit { prefs ->
            prefs[speakerphoneDefaultKey] = enabled
        }
    }

    suspend fun saveShowCoordinateGrid(enabled: Boolean) {
        context.roomlyDataStore.edit { prefs ->
            prefs[coordinateGridKey] = enabled
        }
    }

    suspend fun saveShowEstablishments(enabled: Boolean) {
        context.roomlyDataStore.edit { prefs ->
            prefs[showEstablishmentsKey] = enabled
        }
    }
}
