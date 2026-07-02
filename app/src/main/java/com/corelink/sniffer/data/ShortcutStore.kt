package com.corelink.sniffer.data

import android.content.Context
import com.corelink.sniffer.model.PollShortcut
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Persists Quick Poll shortcuts across restarts (ColdTap Section 3.1). Uses
 * SharedPreferences + JSON rather than Room/DataStore to avoid extra build
 * dependencies; the persistence guarantee is the same.
 */
class ShortcutStore(context: Context) {

    private val prefs = context.getSharedPreferences("coldtap_shortcuts", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }

    /** Load the saved shortcuts, seeding the default CoreLink set on first run. */
    fun load(): List<PollShortcut> {
        if (!prefs.getBoolean(KEY_SEEDED, false)) {
            val defaults = seedDefaults()
            save(defaults)
            prefs.edit().putBoolean(KEY_SEEDED, true).apply()
            return defaults
        }
        val text = prefs.getString(KEY_LIST, null) ?: return emptyList()
        return runCatching { json.decodeFromString<List<PollShortcut>>(text) }
            .getOrDefault(emptyList())
            .sortedBy { it.order }
    }

    fun save(list: List<PollShortcut>) {
        prefs.edit().putString(KEY_LIST, json.encodeToString(list)).apply()
    }

    companion object {
        private const val KEY_LIST = "list"
        private const val KEY_SEEDED = "seeded"

        /** First-run CoreLink shortcut set (ColdTap Section 3.5), all slave 8. */
        fun seedDefaults(slave: Int = 8): List<PollShortcut> {
            val seed = listOf(
                "Ctrl Temp" to 40481,
                "Disch 1" to 40464,
                "Disch 2" to 40465,
                "Disch 3" to 40466,
                "Return 1" to 40471,
                "Return 2" to 40472,
                "Return 3" to 40473,
                "Coil 1" to 40458,
                "Coil 2" to 40459,
                "Coil 3" to 40460,
                "SH 1" to 40484,
                "SH 2" to 40485,
                "SH 3" to 40486,
                "Defrost Cnt" to 49164,
                "Ctrl Status" to 28201,
                "Setpoint 1" to 36868,
            )
            return seed.mapIndexed { i, (label, reg) ->
                PollShortcut(id = "seed-$reg", label = label, slaveAddress = slave, register = reg, order = i)
            }
        }
    }
}
