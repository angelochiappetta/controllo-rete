package it.angelo.controllorete

import android.annotation.SuppressLint
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.net.ConnectException
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URL

class NetworkScanner(private val context: Context) {

    private val connectivity = context.getSystemService(ConnectivityManager::class.java)

    // Porte comuni: se un host risponde (anche con "connessione rifiutata") è acceso.
    private val probePorts = intArrayOf(80, 443, 22, 445, 139, 53, 554, 8080, 62078, 5000, 7000, 9100)

    @SuppressLint("MissingPermission")
    fun currentNetwork(): NetworkInfo {
        val network = connectivity.activeNetwork ?: return NetworkInfo()
        val caps = connectivity.getNetworkCapabilities(network)
        val props = connectivity.getLinkProperties(network) ?: return NetworkInfo()
        val ipv4 = props.linkAddresses.firstOrNull { it.address is Inet4Address }
        val gateway = props.routes
            .firstOrNull { it.isDefaultRoute && it.gateway is Inet4Address }
            ?.gateway?.hostAddress
        val isWifi = caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true

        var ssid: String? = null
        var speed: Int? = null
        var rssi: Int? = null
        if (isWifi) {
            val info: WifiInfo? = wifiInfo(caps)
            info?.let {
                ssid = it.ssid?.trim('"')?.takeIf { s -> s.isNotBlank() && s != "<unknown ssid>" }
                speed = it.linkSpeed.takeIf { s -> s > 0 }
                rssi = it.rssi.takeIf { r -> r < 0 }
            }
        }
        return NetworkInfo(
            ssid = ssid,
            localIp = ipv4?.address?.hostAddress,
            prefixLength = ipv4?.prefixLength ?: 24,
            gateway = gateway,
            dns = props.dnsServers.mapNotNull { it.hostAddress },
            linkSpeedMbps = speed,
            signalDbm = rssi,
            isWifi = isWifi,
        )
    }

    @Suppress("DEPRECATION")
    private fun wifiInfo(caps: NetworkCapabilities?): WifiInfo? {
        // connectionInfo restituisce ancora l'SSID se c'è il permesso posizione;
        // transportInfo (Android 10+) lo nasconde, quindi è solo il ripiego.
        context.applicationContext.getSystemService(WifiManager::class.java)?.connectionInfo
            ?.let { return it }
        return if (Build.VERSION.SDK_INT >= 29) caps?.transportInfo as? WifiInfo else null
    }

    /** Scansiona la sottorete e restituisce i dispositivi trovati. */
    suspend fun scan(
        net: NetworkInfo,
        onProgress: (done: Int, total: Int) -> Unit,
    ): List<Device> = withContext(Dispatchers.IO) {
        val localIp = net.localIp ?: return@withContext emptyList()
        val hosts = hostRange(localIp, net.prefixLength)
        val semaphore = Semaphore(64)
        var done = 0
        val found = coroutineScope {
            hosts.map { ip ->
                async {
                    semaphore.withPermit {
                        val latency = probe(ip, 400)
                        synchronized(this@NetworkScanner) { done++; onProgress(done, hosts.size) }
                        latency?.let { ip to it }
                    }
                }
            }.awaitAll().filterNotNull()
        }.toMutableList()

        if (found.none { it.first == localIp }) found += localIp to 0L

        val arp = readArpTable()
        coroutineScope {
            found.map { (ip, latency) ->
                async {
                    val mac = arp[ip]
                    Device(
                        ip = ip,
                        mac = mac,
                        vendor = Vendors.lookup(mac),
                        hostname = resolveHostname(ip),
                        latencyMs = latency,
                        isGateway = ip == net.gateway,
                        isSelf = ip == localIp,
                    )
                }
            }.awaitAll()
        }.sortedBy { ipToLong(it.ip) }
    }

    /** Restituisce la latenza in ms se l'host risponde, altrimenti null. */
    suspend fun probe(ip: String, timeoutMs: Int = 800): Long? = withContext(Dispatchers.IO) {
        val addr = InetAddress.getByName(ip)
        val start = System.nanoTime()
        try {
            if (addr.isReachable(timeoutMs)) return@withContext elapsed(start)
        } catch (_: Exception) { }
        for (port in probePorts.take(4)) {
            tcpProbe(ip, port, timeoutMs / 2)?.let { return@withContext it }
        }
        null
    }

    private fun tcpProbe(ip: String, port: Int, timeoutMs: Int): Long? {
        val start = System.nanoTime()
        return try {
            Socket().use { it.connect(InetSocketAddress(ip, port), timeoutMs) }
            elapsed(start)
        } catch (e: ConnectException) {
            // "Connection refused" = l'host esiste ma la porta è chiusa.
            if (e.message?.contains("ECONNREFUSED") == true) elapsed(start) else null
        } catch (_: SocketTimeoutException) {
            null
        } catch (_: Exception) {
            null
        }
    }

    suspend fun ping(ip: String, count: Int = 10): PingStats = withContext(Dispatchers.IO) {
        val times = (1..count).mapNotNull { probe(ip, 1000) }
        PingStats(
            sent = count,
            received = times.size,
            minMs = times.minOrNull(),
            avgMs = times.takeIf { it.isNotEmpty() }?.average()?.toLong(),
            maxMs = times.maxOrNull(),
        )
    }

    suspend fun openPorts(ip: String): List<Int> = withContext(Dispatchers.IO) {
        val ports = listOf(21, 22, 23, 25, 53, 80, 110, 139, 143, 443, 445, 554, 631, 1883,
            3389, 5000, 5353, 8008, 8009, 8080, 8443, 9100, 32400, 62078)
        coroutineScope {
            ports.map { port ->
                async {
                    try {
                        Socket().use { it.connect(InetSocketAddress(ip, port), 500) }
                        port
                    } catch (_: Exception) { null }
                }
            }.awaitAll().filterNotNull()
        }
    }

    suspend fun speedTest(): SpeedResult = withContext(Dispatchers.IO) {
        try {
            val ping = tcpProbe("1.1.1.1", 443, 2000)
            val bytes = 15_000_000
            val conn = URL("https://speed.cloudflare.com/__down?bytes=$bytes").openConnection()
            conn.connectTimeout = 5000
            conn.readTimeout = 10000
            val start = System.nanoTime()
            var total = 0L
            conn.getInputStream().use { input ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    total += n
                }
            }
            val seconds = (System.nanoTime() - start) / 1e9
            SpeedResult(downloadMbps = total * 8 / seconds / 1e6, internetPingMs = ping)
        } catch (e: Exception) {
            SpeedResult(error = "Test non riuscito: ${e.message ?: "errore di rete"}")
        }
    }

    private fun resolveHostname(ip: String): String? = try {
        InetAddress.getByName(ip).canonicalHostName.takeIf { it != ip }
    } catch (_: Exception) { null }

    /**
     * Legge la tabella ARP. Da Android 10 in poi il sistema la nasconde alle app,
     * quindi su molti telefoni il MAC non sarà disponibile.
     */
    private fun readArpTable(): Map<String, String> {
        val result = mutableMapOf<String, String>()
        try {
            File("/proc/net/arp").readLines().drop(1).forEach { line ->
                val parts = line.split(Regex("\\s+"))
                if (parts.size >= 4 && parts[3] != "00:00:00:00:00:00") {
                    result[parts[0]] = parts[3].uppercase()
                }
            }
        } catch (_: Exception) { }
        if (result.isEmpty()) {
            try {
                val proc = Runtime.getRuntime().exec(arrayOf("ip", "neigh", "show"))
                proc.inputStream.bufferedReader().readLines().forEach { line ->
                    val m = Regex("^(\\S+) .*lladdr (\\S+)").find(line)
                    if (m != null) result[m.groupValues[1]] = m.groupValues[2].uppercase()
                }
            } catch (_: Exception) { }
        }
        return result
    }

    private fun hostRange(localIp: String, prefix: Int): List<String> {
        // Per reti molto grandi scansioniamo solo il /24 del telefono.
        val p = prefix.coerceIn(24, 30)
        val ip = ipToLong(localIp)
        val mask = (0xFFFFFFFFL shl (32 - p)) and 0xFFFFFFFFL
        val network = ip and mask
        val broadcast = network or (mask.inv() and 0xFFFFFFFFL)
        return ((network + 1) until broadcast).map { longToIp(it) }
    }

    private fun elapsed(start: Long) = (System.nanoTime() - start) / 1_000_000

    companion object {
        fun ipToLong(ip: String): Long =
            ip.split(".").fold(0L) { acc, part -> (acc shl 8) or (part.toLongOrNull() ?: 0L) }

        fun longToIp(v: Long): String =
            "${(v shr 24) and 255}.${(v shr 16) and 255}.${(v shr 8) and 255}.${v and 255}"
    }
}
