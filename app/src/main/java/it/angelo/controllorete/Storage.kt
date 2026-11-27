package it.angelo.controllorete

import android.content.Context

/** Ricorda i dispositivi già visti e i nomi personalizzati. */
class Storage(context: Context) {
    private val prefs = context.getSharedPreferences("controllo_rete", Context.MODE_PRIVATE)

    fun knownKeys(network: String): Set<String> =
        prefs.getStringSet("known_$network", emptySet()) ?: emptySet()

    fun addKnown(network: String, keys: Collection<String>) {
        prefs.edit().putStringSet("known_$network", knownKeys(network) + keys).apply()
    }

    fun customName(key: String): String? = prefs.getString("name_$key", null)

    fun setCustomName(key: String, name: String?) {
        prefs.edit().apply {
            if (name.isNullOrBlank()) remove("name_$key") else putString("name_$key", name.trim())
        }.apply()
    }

    var alertsEnabled: Boolean
        get() = prefs.getBoolean("alerts", true)
        set(v) = prefs.edit().putBoolean("alerts", v).apply()
}
