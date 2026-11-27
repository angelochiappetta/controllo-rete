package it.angelo.controllorete

data class Device(
    val ip: String,
    val mac: String? = null,
    val vendor: String? = null,
    val hostname: String? = null,
    val customName: String? = null,
    val latencyMs: Long? = null,
    val online: Boolean = true,
    val isNew: Boolean = false,
    val isGateway: Boolean = false,
    val isSelf: Boolean = false,
    val lastSeen: Long = System.currentTimeMillis(),
    val friendlyName: String? = null,
    val model: String? = null,
    val manufacturer: String? = null,
    val type: DeviceType = DeviceType.UNKNOWN,
    val services: Set<String> = emptySet(),
    val ports: Set<Int> = emptySet(),
    val netbiosName: String? = null,
    val mdnsHost: String? = null,
    val webTitle: String? = null,
) {
    /** Chiave stabile per riconoscere il dispositivo tra una scansione e l'altra. */
    val key: String get() = mac?.takeIf { it != "00:00:00:00:00:00" } ?: ip

    val displayName: String
        get() = customName
            ?: friendlyName
            ?: netbiosName
            ?: mdnsHost?.let(::shortHost)
            ?: hostname?.let(::shortHost)
            ?: when {
                isSelf -> "Questo telefono"
                isGateway -> webTitle ?: "Router"
                else -> null
            }
            ?: model
            ?: webTitle
            ?: vendor?.takeIf { !it.startsWith("MAC") }
            ?: if (type != DeviceType.UNKNOWN) type.label else "Dispositivo sconosciuto"

    /** Riga descrittiva: produttore e modello, se li conosciamo. */
    val details: String?
        get() = listOfNotNull(manufacturer ?: vendor?.takeIf { !it.startsWith("MAC") }, model)
            .distinct()
            .filter { it != displayName }
            .joinToString(" ")
            .ifBlank { null }
}

data class NetworkInfo(
    val ssid: String? = null,
    val localIp: String? = null,
    val prefixLength: Int = 24,
    val gateway: String? = null,
    val dns: List<String> = emptyList(),
    val linkSpeedMbps: Int? = null,
    val signalDbm: Int? = null,
    val isWifi: Boolean = false,
)

data class SpeedResult(
    val downloadMbps: Double? = null,
    val internetPingMs: Long? = null,
    val error: String? = null,
)

data class PingStats(
    val sent: Int,
    val received: Int,
    val minMs: Long?,
    val avgMs: Long?,
    val maxMs: Long?,
) {
    val lossPercent: Int get() = if (sent == 0) 0 else ((sent - received) * 100) / sent
}

/** "Galaxy-S21.fritz.box" -> "Galaxy-S21"; lascia stare gli indirizzi IP. */
fun shortHost(h: String): String? {
    if (h.isBlank() || h.first().isDigit() && h.count { it == '.' } == 3) return null
    return h.substringBefore('.').takeIf { it.isNotBlank() && !it.equals("localhost", true) }
}
