package it.angelo.controllorete

import android.content.Context
import android.net.wifi.WifiManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.MulticastSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

/** Quello che siamo riusciti a scoprire su un dispositivo. */
data class Identity(
    val friendlyName: String? = null,
    val mdnsHost: String? = null,
    val netbiosName: String? = null,
    val manufacturer: String? = null,
    val model: String? = null,
    val webTitle: String? = null,
    val services: Set<String> = emptySet(),
    val ports: Set<Int> = emptySet(),
)

/**
 * Riconosce i dispositivi senza bisogno del MAC, interrogandoli con i protocolli
 * che usano per farsi trovare in rete:
 *  - mDNS/Bonjour (Apple, Chromecast, stampanti, Sonos, domotica…)
 *  - SSDP/UPnP (TV, router, NAS, console, media server)
 *  - NetBIOS (PC Windows e NAS)
 *  - porte aperte e titolo della pagina web (stampanti, videocamere, router)
 */
class Identifier(private val context: Context) {

    private val found = ConcurrentHashMap<String, Identity>()

    private fun merge(ip: String, f: (Identity) -> Identity) {
        found.compute(ip) { _, old -> f(old ?: Identity()) }
    }

    /** Da chiamare all'inizio di ogni scansione. */
    fun reset() = found.clear()

    /**
     * Ascolta chi si annuncia in rete (mDNS/Bonjour, SSDP/UPnP e NetBIOS in broadcast).
     * Trova anche i dispositivi che ignorano ping e porte TCP, quindi va eseguita
     * insieme alla scansione e i suoi indirizzi vanno aggiunti a quelli trovati.
     */
    suspend fun discover(broadcast: String?): Map<String, Identity> = withContext(Dispatchers.IO) {
        withMulticastLock {
            coroutineScope {
                listOf(
                    async { runCatching { mdnsBrowse() } },
                    async { runCatching { mdnsListen() } },
                    async { runCatching { ssdpDiscover() } },
                    async { broadcast?.let { runCatching { netbiosBroadcast(it) } } },
                ).awaitAll()
            }
        }
        HashMap(found)
    }

    /** Interroga uno per uno i dispositivi trovati per scoprire nome, modello e porte. */
    suspend fun identify(ips: List<String>): Map<String, Identity> = withContext(Dispatchers.IO) {
        withMulticastLock { perHost(ips) }
        HashMap(found)
    }

    private suspend fun <T> withMulticastLock(block: suspend () -> T): T {
        val wifi = context.applicationContext.getSystemService(WifiManager::class.java)
        val lock = wifi?.createMulticastLock("controllo-rete")?.apply { setReferenceCounted(true) }
        return try {
            runCatching { lock?.acquire() }
            block()
        } finally {
            runCatching { lock?.release() }
        }
    }

    private fun isIpv4(ip: String) = ip.count { it == '.' } == 3 && ':' !in ip

    private suspend fun perHost(ips: List<String>) = coroutineScope {
        val sem = Semaphore(24)
        ips.map { ip ->
            async {
                sem.withPermit {
                    runCatching { mdnsReverse(ip) }
                    runCatching { netbios(ip) }
                    runCatching { portsAndWeb(ip) }
                }
            }
        }.awaitAll()
    }

    // ---------------------------------------------------------------- mDNS

    private val serviceTypes = listOf(
        "_services._dns-sd._udp.local",
        "_googlecast._tcp.local", "_airplay._tcp.local", "_raop._tcp.local",
        "_companion-link._tcp.local", "_apple-mobdev2._tcp.local", "_device-info._tcp.local",
        "_ipp._tcp.local", "_ipps._tcp.local", "_printer._tcp.local", "_pdl-datastream._tcp.local",
        "_scanner._tcp.local", "_uscan._tcp.local",
        "_spotify-connect._tcp.local", "_sonos._tcp.local", "_hap._tcp.local", "_homekit._tcp.local",
        "_matter._tcp.local", "_matterc._udp.local", "_hue._tcp.local", "_esphomelib._tcp.local",
        "_amzn-wplay._tcp.local", "_androidtvremote2._tcp.local", "_adb-tls-connect._tcp.local",
        "_smb._tcp.local", "_afpovertcp._tcp.local", "_workstation._tcp.local", "_ssh._tcp.local",
        "_rtsp._tcp.local", "_http._tcp.local", "_nvstream._tcp.local", "_daap._tcp.local",
        "_touch-able._tcp.local", "_mqtt._tcp.local", "_miio._udp.local", "_elg._tcp.local",
    )

    private fun mdnsBrowse() {
        DatagramSocket().use { sock ->
            sock.soTimeout = 300
            val group = InetAddress.getByName("224.0.0.251")
            val discovered = mutableSetOf<String>()
            fun send(types: Collection<String>) {
                types.chunked(8).forEach { chunk ->
                    val q = Dns.query(chunk, Dns.TYPE_PTR)
                    sock.send(DatagramPacket(q, q.size, group, 5353))
                }
            }
            send(serviceTypes)
            val buf = ByteArray(9000)
            val end = System.currentTimeMillis() + 3500
            var secondRound = false
            while (System.currentTimeMillis() < end) {
                if (!secondRound && System.currentTimeMillis() > end - 2000) {
                    secondRound = true
                    val extra = discovered - serviceTypes.toSet()
                    if (extra.isNotEmpty()) send(extra)
                    send(serviceTypes.drop(1)) // ripetiamo: l'UDP può perdere pacchetti
                }
                val p = DatagramPacket(buf, buf.size)
                try { sock.receive(p) } catch (_: SocketTimeoutException) { continue }
                val ip = p.address.hostAddress?.takeIf(::isIpv4) ?: continue
                val records = runCatching { Dns.parse(p.data.copyOf(p.length)) }.getOrNull() ?: continue
                handleMdns(ip, records, discovered)
            }
        }
    }

    /**
     * Molti dispositivi rispondono a mDNS solo in multicast (non al nostro indirizzo),
     * oppure si annunciano da soli: li ascoltiamo sulla porta 5353 del gruppo.
     */
    private fun mdnsListen() {
        val group = InetAddress.getByName("224.0.0.251")
        MulticastSocket(null).use { sock ->
            sock.reuseAddress = true
            sock.bind(InetSocketAddress(5353))
            sock.soTimeout = 300
            @Suppress("DEPRECATION")
            sock.joinGroup(group)
            val buf = ByteArray(9000)
            val discovered = mutableSetOf<String>()
            val end = System.currentTimeMillis() + 3500
            while (System.currentTimeMillis() < end) {
                val p = DatagramPacket(buf, buf.size)
                try { sock.receive(p) } catch (_: SocketTimeoutException) { continue }
                val ip = p.address.hostAddress?.takeIf(::isIpv4) ?: continue
                // Qui arrivano anche le domande degli altri dispositivi: teniamo solo le risposte.
                if (p.length < 12 || (p.data[2].toInt() and 0x80) == 0) continue
                val records = runCatching { Dns.parse(p.data.copyOf(p.length)) }.getOrNull() ?: continue
                handleMdns(ip, records, discovered)
            }
            @Suppress("DEPRECATION")
            runCatching { sock.leaveGroup(group) }
        }
    }

    private fun handleMdns(ip: String, records: List<Dns.Record>, discovered: MutableSet<String>) {
        for (r in records) {
            when (r.type) {
                Dns.TYPE_PTR -> {
                    val target = r.target ?: continue
                    if (r.name.equals("_services._dns-sd._udp.local", true)) {
                        discovered += target
                        continue
                    }
                    val service = serviceOf(r.name) ?: continue
                    val instance = target.removeSuffix("." + r.name).takeIf { it != target }
                    merge(ip) { id ->
                        id.copy(
                            services = id.services + service,
                            friendlyName = id.friendlyName ?: instance?.let(::cleanInstance)
                                ?.takeIf { service in friendlyServices },
                        )
                    }
                }
                Dns.TYPE_TXT -> {
                    val txt = r.txt
                    val fn = txt["fn"] ?: txt["n"]
                    val md = txt["md"] ?: txt["model"] ?: txt["ty"] ?: txt["product"]?.trim('(', ')')
                    val mf = txt["manufacturer"] ?: txt["usb_mfg"] ?: txt["mfg"]
                    if (fn != null || md != null || mf != null) merge(ip) { id ->
                        id.copy(
                            friendlyName = fn ?: id.friendlyName,
                            model = id.model ?: md,
                            manufacturer = id.manufacturer ?: mf,
                        )
                    }
                }
                Dns.TYPE_SRV -> r.target?.let { host ->
                    merge(ip) { it.copy(mdnsHost = it.mdnsHost ?: host.removeSuffix(".local")) }
                }
            }
        }
    }

    /** Servizi il cui nome istanza è un buon nome leggibile ("TV Soggiorno", "HP LaserJet…"). */
    private val friendlyServices = setOf(
        "_airplay._tcp", "_raop._tcp", "_googlecast._tcp", "_ipp._tcp", "_ipps._tcp", "_printer._tcp",
        "_pdl-datastream._tcp", "_spotify-connect._tcp", "_hap._tcp", "_companion-link._tcp",
        "_smb._tcp", "_afpovertcp._tcp", "_device-info._tcp", "_amzn-wplay._tcp", "_sonos._tcp",
        "_androidtvremote2._tcp",
    )

    private fun serviceOf(name: String): String? {
        val m = Regex("(_[^.]+\\._(tcp|udp))\\.local\\.?$", RegexOption.IGNORE_CASE).find(name) ?: return null
        return m.groupValues[1].lowercase()
    }

    private fun cleanInstance(s: String): String =
        s.replace(Regex("^[0-9A-Fa-f]{12}@"), "") // AirPlay audio: "A1B2C3D4E5F6@Cucina"
            .replace(Regex("-[0-9a-f]{32}$"), "")  // Chromecast: "Chromecast-<id>"
            .trim()

    /** Chiede direttamente al dispositivo il suo nome ".local" (risponde quasi ogni Apple/Linux). */
    private fun mdnsReverse(ip: String) {
        val rev = ip.split(".").reversed().joinToString(".") + ".in-addr.arpa"
        DatagramSocket().use { sock ->
            sock.soTimeout = 700
            val q = Dns.query(listOf(rev), Dns.TYPE_PTR)
            sock.send(DatagramPacket(q, q.size, InetAddress.getByName(ip), 5353))
            val buf = ByteArray(4096)
            val p = DatagramPacket(buf, buf.size)
            sock.receive(p)
            Dns.parse(p.data.copyOf(p.length))
                .firstOrNull { it.type == Dns.TYPE_PTR && it.target != null }
                ?.let { r -> merge(ip) { it.copy(mdnsHost = r.target!!.removeSuffix(".local")) } }
        }
    }

    // ---------------------------------------------------------------- SSDP / UPnP

    private fun ssdpDiscover() {
        val msg = ("M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\n" +
            "MAN: \"ssdp:discover\"\r\nMX: 2\r\nST: ssdp:all\r\n\r\n").toByteArray()
        val locations = mutableMapOf<String, MutableSet<String>>()
        DatagramSocket().use { sock ->
            sock.soTimeout = 300
            val group = InetAddress.getByName("239.255.255.250")
            repeat(2) { sock.send(DatagramPacket(msg, msg.size, group, 1900)) }
            val buf = ByteArray(4096)
            val end = System.currentTimeMillis() + 3000
            while (System.currentTimeMillis() < end) {
                val p = DatagramPacket(buf, buf.size)
                try { sock.receive(p) } catch (_: SocketTimeoutException) { continue }
                val ip = p.address.hostAddress?.takeIf(::isIpv4) ?: continue
                val text = String(p.data, 0, p.length)
                Regex("(?im)^location:\\s*(\\S+)").find(text)?.groupValues?.get(1)?.let {
                    locations.getOrPut(ip) { mutableSetOf() } += it
                }
                merge(ip) { it.copy(services = it.services + "upnp") }
                Regex("(?im)^server:\\s*(.+)$").find(text)?.groupValues?.get(1)?.trim()?.let { server ->
                    if (server.contains("PlayStation", true) || server.contains("Xbox", true))
                        merge(ip) { it.copy(model = it.model ?: server) }
                }
            }
        }
        for ((ip, locs) in locations) {
            for (loc in locs.take(3)) {
                val xml = runCatching { httpGet(loc, 2000) }.getOrNull() ?: continue
                fun tag(t: String) = Regex("<$t>([^<]+)</$t>", RegexOption.IGNORE_CASE)
                    .find(xml)?.groupValues?.get(1)?.trim()?.let(::unescapeXml)?.takeIf { it.isNotBlank() }
                val type = tag("deviceType")
                merge(ip) { id ->
                    id.copy(
                        friendlyName = id.friendlyName ?: tag("friendlyName"),
                        manufacturer = id.manufacturer ?: tag("manufacturer"),
                        model = id.model ?: listOfNotNull(tag("modelName"), tag("modelNumber"))
                            .distinct().joinToString(" ").ifBlank { null },
                        services = id.services + listOfNotNull(type?.let { "upnp:" + it.lowercase() }),
                    )
                }
                if (tag("friendlyName") != null) break
            }
        }
    }

    // ---------------------------------------------------------------- NetBIOS

    private val nbstatQuery = ByteArrayOutputStream().apply {
        write(byteArrayOf(0x13, 0x37, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0))
        write(0x20)
        write("CKAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA".toByteArray()) // "*" codificato
        write(0)
        write(byteArrayOf(0, 0x21, 0, 1)) // NBSTAT, IN
    }.toByteArray()

    private fun netbios(ip: String) {
        if (found[ip]?.netbiosName != null) return // già risposto al broadcast
        DatagramSocket().use { sock ->
            sock.soTimeout = 600
            sock.send(DatagramPacket(nbstatQuery, nbstatQuery.size, InetAddress.getByName(ip), 137))
            val buf = ByteArray(1024)
            val p = DatagramPacket(buf, buf.size)
            sock.receive(p)
            parseNbstat(ip, p.data, p.length)
        }
    }

    /** Una sola domanda all'indirizzo di broadcast: rispondono tutti i PC Windows e i NAS. */
    private fun netbiosBroadcast(broadcast: String) {
        DatagramSocket().use { sock ->
            sock.broadcast = true
            sock.soTimeout = 300
            val addr = InetAddress.getByName(broadcast)
            repeat(2) { sock.send(DatagramPacket(nbstatQuery, nbstatQuery.size, addr, 137)) }
            val buf = ByteArray(1024)
            val end = System.currentTimeMillis() + 2500
            while (System.currentTimeMillis() < end) {
                val p = DatagramPacket(buf, buf.size)
                try { sock.receive(p) } catch (_: SocketTimeoutException) { continue }
                val ip = p.address.hostAddress?.takeIf(::isIpv4) ?: continue
                runCatching { parseNbstat(ip, p.data, p.length) }
            }
        }
    }

    private fun parseNbstat(ip: String, d: ByteArray, length: Int) {
        if (length < 57) return
        val count = d[56].toInt() and 0xFF
        merge(ip) { it.copy(services = it.services + "netbios") }
        for (i in 0 until count) {
            val off = 57 + i * 18
            if (off + 18 > length) break
            val name = String(d, off, 15, Charsets.US_ASCII).trim()
            val suffix = d[off + 15].toInt() and 0xFF
            val group = (d[off + 16].toInt() and 0x80) != 0
            if (suffix == 0 && !group && name.isNotBlank()) {
                merge(ip) { it.copy(netbiosName = it.netbiosName ?: name) }
                break
            }
        }
    }

    // ---------------------------------------------------------------- porte e pagina web

    private val hintPorts = intArrayOf(22, 80, 443, 445, 515, 554, 631, 1883, 3389, 5000, 5001,
        8008, 8009, 8080, 8443, 9100, 32400, 62078, 49152, 7000, 8554, 37777, 34567)

    private suspend fun portsAndWeb(ip: String) = coroutineScope {
        val open = hintPorts.map { port ->
            async(Dispatchers.IO) {
                try {
                    Socket().use { it.connect(InetSocketAddress(ip, port), 400) }
                    port
                } catch (_: Exception) { null }
            }
        }.awaitAll().filterNotNull().toSet()
        merge(ip) { it.copy(ports = it.ports + open) }

        val web = when {
            80 in open -> "http://$ip/"
            8080 in open -> "http://$ip:8080/"
            else -> null
        }
        web?.let { url ->
            runCatching { httpGet(url, 1500) }.getOrNull()?.let { html ->
                Regex("<title[^>]*>([^<]{1,80})</title>", RegexOption.IGNORE_CASE).find(html)
                    ?.groupValues?.get(1)?.trim()?.let(::unescapeXml)?.takeIf { it.isNotBlank() }
                    ?.let { t -> merge(ip) { it.copy(webTitle = t) } }
            }
        }
    }

    private fun httpGet(url: String, timeoutMs: Int): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = timeoutMs
        c.readTimeout = timeoutMs
        c.instanceFollowRedirects = true
        return try {
            c.inputStream.use { input ->
                val out = ByteArrayOutputStream()
                val b = ByteArray(4096)
                while (out.size() < 32_000) {
                    val n = input.read(b)
                    if (n < 0) break
                    out.write(b, 0, n)
                }
                out.toString("UTF-8")
            }
        } finally { c.disconnect() }
    }

    private fun unescapeXml(s: String) = s.replace("&amp;", "&").replace("&lt;", "<")
        .replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'").replace("&apos;", "'")

    companion object {
        /** Deduce il tipo di dispositivo da tutto quello che sappiamo. */
        fun guessType(d: Device, id: Identity?): DeviceType {
            if (d.isGateway) return DeviceType.ROUTER
            if (d.isSelf) return DeviceType.PHONE
            val s = id?.services ?: emptySet()
            val p = id?.ports ?: emptySet()
            val text = listOfNotNull(id?.friendlyName, id?.model, id?.manufacturer, id?.mdnsHost,
                id?.netbiosName, id?.webTitle, d.hostname, d.vendor).joinToString(" ").lowercase()
            fun has(vararg w: String) = w.any { it in text }
            return when {
                has("playstation", "xbox", "nintendo", "switch") -> DeviceType.CONSOLE
                s.any { it in setOf("_ipp._tcp", "_ipps._tcp", "_printer._tcp", "_pdl-datastream._tcp") } ||
                    9100 in p || 515 in p || has("printer", "laserjet", "deskjet", "officejet", "epson", "brother", "canon") ->
                    DeviceType.PRINTER
                has("iphone", "ipad", "android", "galaxy", "pixel", "redmi", "oneplus", "huawei-", "xiaomi") ||
                    62078 in p || "_apple-mobdev2._tcp" in s || "_adb-tls-connect._tcp" in s -> DeviceType.PHONE
                s.any { it in setOf("_googlecast._tcp", "_amzn-wplay._tcp", "_androidtvremote2._tcp") } ||
                    s.any { it.contains("mediarenderer") } ||
                    has("tv", "chromecast", "bravia", "roku", "fire tv", "firetv", "apple tv", "appletv") ->
                    DeviceType.TV
                s.any { it in setOf("_sonos._tcp", "_spotify-connect._tcp", "_raop._tcp") } ||
                    has("sonos", "echo", "speaker", "homepod", "nest audio", "nest mini", "bose", "denon") ->
                    DeviceType.SPEAKER
                554 in p || 8554 in p || 37777 in p || 34567 in p || "_rtsp._tcp" in s ||
                    has("camera", "ipcam", "hikvision", "dahua", "reolink", "ezviz", "tapo c", "imou") ->
                    DeviceType.CAMERA
                has("synology", "diskstation", "qnap", "nas", "truenas", "freebox") || 5000 in p && 5001 in p ->
                    DeviceType.NAS
                s.any { it in setOf("_hap._tcp", "_homekit._tcp", "_matter._tcp", "_matterc._udp", "_hue._tcp",
                    "_esphomelib._tcp", "_mqtt._tcp", "_miio._udp") } || 1883 in p ||
                    has("espressif", "esp_", "esp-", "shelly", "tasmota", "hue", "tuya", "smart plug", "lamp") ->
                    DeviceType.IOT
                3389 in p || "netbios" in s || "_smb._tcp" in s || "_workstation._tcp" in s ||
                    "_afpovertcp._tcp" in s || has("macbook", "imac", "desktop-", "laptop-", "-pc", "windows") ->
                    DeviceType.COMPUTER
                "_companion-link._tcp" in s || "_airplay._tcp" in s -> DeviceType.PHONE
                has("router", "fritz", "gateway", "repeater", "access point", "mesh", "deco") -> DeviceType.ROUTER
                22 in p -> DeviceType.COMPUTER
                else -> DeviceType.UNKNOWN
            }
        }
    }
}
