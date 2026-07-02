package com.corelink.sniffer.data

import android.content.Context
import com.corelink.sniffer.model.CaptureConfig
import com.corelink.sniffer.model.PollItem
import com.corelink.sniffer.model.SerialConfig
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Durable persistence for everything the app must remember across restarts
 * (ColdTap A1): serial settings, framing tuning, the poll list, the slave
 * number, and the selected decode profile. Same SharedPreferences + JSON
 * approach as [ShortcutStore] to avoid extra build dependencies.
 */
class SettingsStore(context: Context) {

    private val prefs = context.getSharedPreferences("coldtap_settings", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun loadSerial(): SerialConfig = decode(KEY_SERIAL) ?: SerialConfig()

    fun saveSerial(config: SerialConfig) = put(KEY_SERIAL, json.encodeToString(config))

    /** Writes stay OFF on every launch for safety; the rest of the config persists. */
    fun loadCapture(): CaptureConfig =
        (decode(KEY_CAPTURE) ?: CaptureConfig()).copy(writesEnabled = false)

    fun saveCapture(config: CaptureConfig) =
        put(KEY_CAPTURE, json.encodeToString(config.copy(writesEnabled = false)))

    fun loadPollList(): List<PollItem> =
        decode(KEY_POLL_LIST) ?: listOf(PollItem())

    fun savePollList(list: List<PollItem>) = put(KEY_POLL_LIST, json.encodeToString(list))

    fun loadSlave(): Int = prefs.getInt(KEY_SLAVE, 8)

    fun saveSlave(value: Int) { prefs.edit().putInt(KEY_SLAVE, value).apply() }

    fun loadProfileAsset(default: String): String = prefs.getString(KEY_PROFILE, null) ?: default

    fun saveProfileAsset(name: String) { prefs.edit().putString(KEY_PROFILE, name).apply() }

    private inline fun <reified T> decode(key: String): T? {
        val text = prefs.getString(key, null) ?: return null
        return runCatching { json.decodeFromString<T>(text) }.getOrNull()
    }

    private fun put(key: String, value: String) {
        prefs.edit().putString(key, value).apply()
    }

    private companion object {
        const val KEY_SERIAL = "serial"
        const val KEY_CAPTURE = "capture"
        const val KEY_POLL_LIST = "poll_list"
        const val KEY_SLAVE = "slave"
        const val KEY_PROFILE = "profile_asset"
    }
}
