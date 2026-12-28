package com.rt950pro.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

enum class AppThemeMode { DARK, LIGHT }
enum class AppDensity { COMFORTABLE, COMPACT }
enum class AppLanguage { PL, EN, RU }
enum class UpdateChannel { BETA, STABLE }

data class ConnectionHistoryEntry(
    val address: String,
    val name: String?,
    val timestampMs: Long,
    val rssi: Int?,
    val firmware: String?,
    val mode: String,
)

data class AppPreferencesState(
    val lastDeviceAddress: String? = null,
    val lastDeviceName: String? = null,
    val lastFirmware: String? = null,
    val lastConnectedAtMs: Long? = null,
    val autoReconnectEnabled: Boolean = true,
    val themeMode: AppThemeMode = AppThemeMode.DARK,
    val density: AppDensity = AppDensity.COMFORTABLE,
    val language: AppLanguage = AppLanguage.EN,
    val updateChannel: UpdateChannel = UpdateChannel.BETA,
    val onboardingDone: Boolean = false,
    val devToolsEnabled: Boolean = false,
    val history: List<ConnectionHistoryEntry> = emptyList(),
)

/**
 * Persists non-sensitive user preferences and last connected BLE device metadata
 * (never stores PINs or secrets).
 */
class AppPrefs(context: Context) {
    private val sp = context.getSharedPreferences("ferrite_console_mobile_prefs", Context.MODE_PRIVATE)

    fun load(): AppPreferencesState = AppPreferencesState(
        lastDeviceAddress = sp.getString(KEY_LAST_ADDR, null),
        lastDeviceName = sp.getString(KEY_LAST_NAME, null),
        lastFirmware = sp.getString(KEY_LAST_FW, null),
        lastConnectedAtMs = sp.getLong(KEY_LAST_TS, 0L).takeIf { it > 0L },
        autoReconnectEnabled = sp.getBoolean(KEY_AUTO_RECONNECT, true),
        themeMode = runCatching {
            AppThemeMode.valueOf(sp.getString(KEY_THEME, AppThemeMode.DARK.name) ?: AppThemeMode.DARK.name)
        }.getOrDefault(AppThemeMode.DARK),
        density = runCatching {
            AppDensity.valueOf(sp.getString(KEY_DENSITY, AppDensity.COMFORTABLE.name) ?: AppDensity.COMFORTABLE.name)
        }.getOrDefault(AppDensity.COMFORTABLE),
        language = runCatching {
            AppLanguage.valueOf(sp.getString(KEY_LANG, AppLanguage.EN.name) ?: AppLanguage.EN.name)
        }.getOrDefault(AppLanguage.EN),
        updateChannel = runCatching {
            UpdateChannel.valueOf(sp.getString(KEY_UPDATE_CHANNEL, UpdateChannel.BETA.name) ?: UpdateChannel.BETA.name)
        }.getOrDefault(UpdateChannel.BETA),
        onboardingDone = sp.getBoolean(KEY_ONBOARDING, false),
        devToolsEnabled = sp.getBoolean(KEY_DEV_TOOLS, false),
        history = loadHistory(),
    )

    fun saveLastDevice(address: String, name: String?, rssi: Int?, firmware: String?, mode: String) {
        val now = System.currentTimeMillis()
        val existing = loadHistory().filterNot { it.address == address && it.mode == mode }
        val updated = (listOf(ConnectionHistoryEntry(address, name, now, rssi, firmware, mode)) + existing).take(10)
        sp.edit()
            .putString(KEY_LAST_ADDR, if (mode == "BLE") address else sp.getString(KEY_LAST_ADDR, null))
            .putString(KEY_LAST_NAME, if (mode == "BLE") name else sp.getString(KEY_LAST_NAME, null))
            .putString(KEY_LAST_FW, firmware ?: sp.getString(KEY_LAST_FW, null))
            .putLong(KEY_LAST_TS, now)
            .putString(KEY_HISTORY, encodeHistory(updated))
            .apply()
    }

    fun saveUpdateChannel(channel: UpdateChannel) {
        sp.edit().putString(KEY_UPDATE_CHANNEL, channel.name).apply()
    }

    fun setAutoReconnect(enabled: Boolean) {
        sp.edit().putBoolean(KEY_AUTO_RECONNECT, enabled).apply()
    }

    fun setThemeMode(mode: AppThemeMode) {
        sp.edit().putString(KEY_THEME, mode.name).apply()
    }

    fun setDensity(density: AppDensity) {
        sp.edit().putString(KEY_DENSITY, density.name).apply()
    }

    fun setLanguage(lang: AppLanguage) {
        sp.edit().putString(KEY_LANG, lang.name).apply()
    }

    fun setOnboardingDone(done: Boolean) {
        sp.edit().putBoolean(KEY_ONBOARDING, done).apply()
    }

    fun setDevToolsEnabled(enabled: Boolean) {
        sp.edit().putBoolean(KEY_DEV_TOOLS, enabled).apply()
    }

    fun clearHistory() {
        sp.edit().remove(KEY_HISTORY).apply()
    }

    fun resetAll() {
        sp.edit().clear().apply()
    }

    private fun loadHistory(): List<ConnectionHistoryEntry> {
        val raw = sp.getString(KEY_HISTORY, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { idx ->
                val o = arr.optJSONObject(idx) ?: return@mapNotNull null
                ConnectionHistoryEntry(
                    address = o.optString("addr"),
                    name = o.optString("name").ifEmpty { null },
                    timestampMs = o.optLong("ts"),
                    rssi = if (o.has("rssi") && !o.isNull("rssi")) o.optInt("rssi") else null,
                    firmware = o.optString("fw").ifEmpty { null },
                    mode = o.optString("mode", "BLE"),
                )
            }
        }.getOrDefault(emptyList())
    }

    private fun encodeHistory(list: List<ConnectionHistoryEntry>): String {
        val arr = JSONArray()
        list.forEach { e ->
            val o = JSONObject()
                .put("addr", e.address)
                .put("name", e.name.orEmpty())
                .put("ts", e.timestampMs)
                .put("fw", e.firmware.orEmpty())
                .put("mode", e.mode)
            if (e.rssi != null) o.put("rssi", e.rssi)
            arr.put(o)
        }
        return arr.toString()
    }

    companion object {
        private const val KEY_LAST_ADDR = "last_addr"
        private const val KEY_LAST_NAME = "last_name"
        private const val KEY_LAST_FW = "last_fw"
        private const val KEY_LAST_TS = "last_ts"
        private const val KEY_AUTO_RECONNECT = "auto_reconnect"
        private const val KEY_THEME = "theme_mode"
        private const val KEY_DENSITY = "ui_density"
        private const val KEY_LANG = "ui_lang"
        private const val KEY_UPDATE_CHANNEL = "update_channel"
        private const val KEY_ONBOARDING = "onboarding_done"
        private const val KEY_DEV_TOOLS = "dev_tools"
        private const val KEY_HISTORY = "conn_history"
    }
}
