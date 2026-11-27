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
) {
    /** Chiave stabile per riconoscere il dispositivo tra una scansione e l'altra. */
    val key: String get() = mac?.takeIf { it != "00:00:00:00:00:00" } ?: ip

    val displayName: String
        get() = customName
            ?: hostname?.takeIf { it != ip }
            ?: when {
                isSelf -> "Questo telefono"
                isGateway -> "Router"
                vendor != null -> vendor
                else -> "Dispositivo sconosciuto"
            }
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
