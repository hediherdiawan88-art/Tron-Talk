package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.domain.AudioOutputMode
import com.example.domain.LcdColorMode
import com.example.domain.RadioSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.tronDataStore: DataStore<Preferences> by preferencesDataStore(name = "tron_talk_prefs")

class PreferencesRepository(private val context: Context) {

    private object Keys {
        val CALL_SIGN = stringPreferencesKey("call_sign")
        val VOLUME = floatPreferencesKey("volume")
        val MIC_SENSITIVITY = floatPreferencesKey("mic_sensitivity")
        val NOISE_SUPPRESSION = booleanPreferencesKey("noise_suppression")
        val AUDIO_OUTPUT = stringPreferencesKey("audio_output")
        val ROGER_BEEP = booleanPreferencesKey("roger_beep")
        val HAPTICS = booleanPreferencesKey("haptics")
        val LCD_COLOR = stringPreferencesKey("lcd_color")
        val DARK_THEME = booleanPreferencesKey("dark_theme")
        val BATTERY_SAVER = booleanPreferencesKey("battery_saver")
        val KEEP_SCREEN_ON = booleanPreferencesKey("keep_screen_on")
        val AUTO_RECONNECT = booleanPreferencesKey("auto_reconnect")
        val LAST_HOST_IP = stringPreferencesKey("last_host_ip")
        val LAST_ROOM_CODE = stringPreferencesKey("last_room_code")
    }

    val settingsFlow: Flow<RadioSettings> = context.tronDataStore.data.map { prefs ->
        RadioSettings(
            callSign = prefs[Keys.CALL_SIGN] ?: "UNIT-01",
            volume = prefs[Keys.VOLUME] ?: 0.8f,
            micSensitivity = prefs[Keys.MIC_SENSITIVITY] ?: 1.0f,
            noiseSuppression = prefs[Keys.NOISE_SUPPRESSION] ?: true,
            audioOutput = prefs[Keys.AUDIO_OUTPUT]?.let {
                runCatching { AudioOutputMode.valueOf(it) }.getOrNull()
            } ?: AudioOutputMode.SPEAKER,
            rogerBeepEnabled = prefs[Keys.ROGER_BEEP] ?: true,
            hapticsEnabled = prefs[Keys.HAPTICS] ?: true,
            lcdColor = prefs[Keys.LCD_COLOR]?.let {
                runCatching { LcdColorMode.valueOf(it) }.getOrNull()
            } ?: LcdColorMode.GREEN,
            isDarkTheme = prefs[Keys.DARK_THEME] ?: true,
            batterySaver = prefs[Keys.BATTERY_SAVER] ?: false,
            keepScreenOn = prefs[Keys.KEEP_SCREEN_ON] ?: true,
            autoReconnect = prefs[Keys.AUTO_RECONNECT] ?: true,
            lastHostIp = prefs[Keys.LAST_HOST_IP] ?: "",
            lastRoomCode = prefs[Keys.LAST_ROOM_CODE] ?: "",
        )
    }

    suspend fun saveSettings(settings: RadioSettings) {
        context.tronDataStore.edit { prefs ->
            prefs[Keys.CALL_SIGN] = settings.callSign
            prefs[Keys.VOLUME] = settings.volume
            prefs[Keys.MIC_SENSITIVITY] = settings.micSensitivity
            prefs[Keys.NOISE_SUPPRESSION] = settings.noiseSuppression
            prefs[Keys.AUDIO_OUTPUT] = settings.audioOutput.name
            prefs[Keys.ROGER_BEEP] = settings.rogerBeepEnabled
            prefs[Keys.HAPTICS] = settings.hapticsEnabled
            prefs[Keys.LCD_COLOR] = settings.lcdColor.name
            prefs[Keys.DARK_THEME] = settings.isDarkTheme
            prefs[Keys.BATTERY_SAVER] = settings.batterySaver
            prefs[Keys.KEEP_SCREEN_ON] = settings.keepScreenOn
            prefs[Keys.AUTO_RECONNECT] = settings.autoReconnect
            prefs[Keys.LAST_HOST_IP] = settings.lastHostIp
            prefs[Keys.LAST_ROOM_CODE] = settings.lastRoomCode
        }
    }
}
