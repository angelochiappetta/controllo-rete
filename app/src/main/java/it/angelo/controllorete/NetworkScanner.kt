package it.angelo.controllorete

import android.annotation.SuppressLint
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.net.ConnectException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

class NetworkScanner(private val context: Context) {

    /**
     * Le connessioni di prova sono bloccanti: Dispatchers.IO ne farebbe girare solo 64 alla
     * volta, che con tante porte per host rallenterebbe molto la scansione.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val ioPool = Dispatchers.IO.limitedParallelism(256)

    private val connectivity = context.getSystemService(ConnectivityManager::class.java)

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

    /**
     * Scansiona la sottorete e restituisce i dispositivi trovati.
     *
     * Funziona in più passaggi, perché molti dispositivi ignorano il ping:
     *  1. misura quanto è lenta la rete (tempo di risposta del router) e sceglie il timeout;
     *  2. "sveglia" tutti gli indirizzi con un pacchetto UDP, così il sistema risolve l'ARP
     *     e chi ha il Wi-Fi in risparmio energetico ha il tempo di rispondere;
     *  3. prova ping e molte porte TCP in parallelo su ogni indirizzo;
     *  4. riprova gli indirizzi muti con un timeout più lungo;
     *  5. aggiunge chi compare nella tabella ARP (solo dove Android la rende leggibile).
     * Chi risponde solo a mDNS/SSDP/NetBIOS viene aggiunto dopo, dal [MainViewModel].
     */
    suspend fun scan(
        net: NetworkInfo,
        onProgress: (done: Int, total: Int) -> Unit,
    ): List<Device> = withContext(Dispatchers.IO) {
        val localIp = net.localIp ?: return@withContext emptyList()
        val hosts = hostRange(localIp, net.prefixLength)
        val timeout = adaptiveTimeout(net.gateway)
        val retryHosts = if (hosts.size <= 254) hosts.size else 0
        val total = hosts.size + retryHosts
        // ~20 host alla volta x ~13 tentativi = circa 256 socket aperti, come il pool di thread.
        val semaphore = Semaphore(20)
        val done = AtomicInteger(0)
        val found = ConcurrentHashMap<String, Long>()

        wakeUp(hosts)

        suspend fun sweep(targets: List<String>, t: Int, ports: IntArray) = coroutineScope {
            targets.map { ip ->
                async {
                    semaphore.withPermit {
                        probeParallel(ip, t, ports)?.let { found[ip] = it }
                        onProgress(done.incrementAndGet(), total)
                    }
                }
            }.awaitAll()
        }

        sweep(hosts, timeout, sweepPorts)
        if (retryHosts > 0) {
            val missing = hosts.filter { !found.containsKey(it) }
            done.addAndGet(hosts.size - missing.size)
            onProgress(done.get(), total)
            sweep(missing, (timeout * 2).coerceAtMost(2500), retryPorts)
        }

        found.putIfAbsent(localIp, 0L)

        val arp = readArpTable()
        // Chi è nella tabella ARP ha risposto a livello Wi-Fi/Ethernet anche se blocca
        // ping e porte (tipico dei PC Windows e di molti telefoni).
        arp.keys.filter { inSubnet(it, localIp, net.prefixLength) }.forEach { found.putIfAbsent(it, -1L) }

        coroutineScope {
            found.map { (ip, latency) ->
                async {
                    val mac = arp[ip]
                    Device(
                        ip = ip,
                        mac = mac,
                        vendor = Vendors.lookup(mac),
                        hostname = resolveHostname(ip),
                        latencyMs = latency.takeIf { it >= 0 },
                        isGateway = ip == net.gateway,
                        isSelf = ip == localIp,
                    )
                }
            }.awaitAll()
        }.sortedBy { ipToLong(it.ip) }
    }

    /** Porte provate nella scansione: se una risponde (anche con "rifiutata") l'host è acceso. */
    private val sweepPorts = intArrayOf(80, 443, 22, 445, 139, 135, 62078, 8080, 7000, 8008,
        9100, 554, 49152)

    /** Nel secondo giro, con timeout più lungo, bastano le più comuni. */
    private val retryPorts = intArrayOf(80, 443, 445, 62078, 7000, 8080)

    /**
     * Sceglie il timeout in base alla rete: su una rete veloce basta poco e la scansione
     * è rapida, su un Wi-Fi lento o affollato serve aspettare di più.
     */
    private suspend fun adaptiveTimeout(gateway: String?): Int {
        if (gateway == null) return 1000
        val samples = (1..3).mapNotNull { probeParallel(gateway, 1500, intArrayOf(80, 443, 53)) }
        val best = samples.minOrNull() ?: return 1000
        return (best * 4 + 300).toInt().coerceIn(400, 1500)
    }

    /**
     * Manda un piccolo pacchetto UDP a ogni indirizzo. Non serve una risposta: basta che il
     * sistema risolva l'ARP (così la tabella si riempie anche coi dispositivi che non
     * rispondono a nulla) e che i dispositivi in risparmio energetico si sveglino.
     */
    private suspend fun wakeUp(hosts: List<String>) {
        try {
            DatagramSocket().use { sock ->
                val payload = ByteArray(1)
                for (ip in hosts) {
                    runCatching {
                        val addr = InetAddress.getByName(ip)
                        sock.send(DatagramPacket(payload, payload.size, addr, 9))
                        sock.send(DatagramPacket(payload, payload.size, addr, 137))
                    }
                }
            }
        } catch (_: Exception) { }
        delay(300)
    }

    /** Restituisce la latenza in ms se l'host risponde, altrimenti null. */
    suspend fun probe(ip: String, timeoutMs: Int = 800): Long? =
        probeParallel(ip, timeoutMs, retryPorts)

    /** Ping e porte TCP tutti insieme: il tempo massimo è un solo timeout, non uno per porta. */
    private suspend fun probeParallel(ip: String, timeoutMs: Int, ports: IntArray): Long? =
        withContext(Dispatchers.IO) {
            val start = System.nanoTime()
            val attempts = buildList {
                add(async(ioPool) {
                    try {
                        if (InetAddress.getByName(ip).isReachable(timeoutMs)) elapsed(start) else null
                    } catch (_: Exception) { null }
                })
                ports.forEach { port -> add(async(ioPool) { tcpProbe(ip, port, timeoutMs) }) }
            }
            attempts.awaitAll().filterNotNull().minOrNull()
        }

    private fun tcpProbe(ip: String, port: Int, timeoutMs: Int): Long? {
        val start = System.nanoTime()
        return try {
            Socket().use { it.connect(InetSocketAddress(ip, port), timeoutMs) }
            elapsed(start)
        } catch (e: ConnectException) {
            // "Connection refused" = l'host esiste ma la porta è chiusa.
            // "No route to host" / "Host unreachable" invece vuol dire che non c'è nessuno.
            if (e.message?.contains("ECONNREFUSED") == true ||
                e.message?.contains("refused", ignoreCase = true) == true
            ) elapsed(start) else null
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
                // flag 0x2 = voce completa (il dispositivo ha risposto all'ARP)
                if (parts.size >= 4 && parts[2] != "0x0" && parts[3] != "00:00:00:00:00:00") {
                    result[parts[0]] = parts[3].uppercase()
                }
            }
        } catch (_: Exception) { }
        if (result.isEmpty()) {
            try {
                val proc = Runtime.getRuntime().exec(arrayOf("ip", "neigh", "show"))
                proc.inputStream.bufferedReader().readLines().forEach { line ->
                    if (line.contains("FAILED") || line.contains("INCOMPLETE")) return@forEach
                    val m = Regex("^(\\S+) .*lladdr (\\S+)").find(line)
                    if (m != null) result[m.groupValues[1]] = m.groupValues[2].uppercase()
                }
            } catch (_: Exception) { }
        }
        return result
    }

    /**
     * Indirizzi da scansionare. Fino a /22 (1022 indirizzi) scansioniamo tutta la rete;
     * oltre sarebbe troppo lento, quindi prendiamo il /22 attorno al telefono.
     * Chi sta fuori viene comunque trovato da mDNS/SSDP/NetBIOS se risponde.
     */
    fun hostRange(localIp: String, prefix: Int): List<String> {
        val p = prefix.coerceIn(MIN_PREFIX, 30)
        val ip = ipToLong(localIp)
        val mask = maskOf(p)
        val network = ip and mask
        val broadcast = network or (mask.inv() and 0xFFFFFFFFL)
        return ((network + 1) until broadcast).map { longToIp(it) }
    }

    private fun elapsed(start: Long) = (System.nanoTime() - start) / 1_000_000

    companion object {
        /** La rete più grande che scansioniamo indirizzo per indirizzo. */
        const val MIN_PREFIX = 22

        fun maskOf(prefix: Int): Long = (0xFFFFFFFFL shl (32 - prefix)) and 0xFFFFFFFFL

        /** Vero se [ip] è un IPv4 nella stessa rete del telefono (non rete/broadcast). */
        fun inSubnet(ip: String, localIp: String, prefix: Int): Boolean {
            if (!Regex("^\\d{1,3}(\\.\\d{1,3}){3}$").matches(ip)) return false
            val p = prefix.coerceIn(8, 30)
            val mask = maskOf(p)
            val v = ipToLong(ip)
            val host = v and mask.inv() and 0xFFFFFFFFL
            return (v and mask) == (ipToLong(localIp) and mask) &&
                host != 0L && host != (mask.inv() and 0xFFFFFFFFL)
        }

        /** Indirizzo di broadcast della rete del telefono. */
        fun broadcastOf(localIp: String, prefix: Int): String {
            val mask = maskOf(prefix.coerceIn(8, 30))
            return longToIp((ipToLong(localIp) and mask) or (mask.inv() and 0xFFFFFFFFL))
        }

        fun ipToLong(ip: String): Long =
            ip.split(".").fold(0L) { acc, part -> (acc shl 8) or (part.toLongOrNull() ?: 0L) }

        fun longToIp(v: Long): String =
            "${(v shr 24) and 255}.${(v shr 16) and 255}.${(v shr 8) and 255}.${v and 255}"
    }
}
