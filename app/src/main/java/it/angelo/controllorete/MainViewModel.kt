package it.angelo.controllorete

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

data class UiState(
    val network: NetworkInfo = NetworkInfo(),
    val devices: List<Device> = emptyList(),
    val scanning: Boolean = false,
    val identifying: Boolean = false,
    val progress: Float = 0f,
    val monitoring: Boolean = false,
    val alertsEnabled: Boolean = true,
    val speed: SpeedResult? = null,
    val speedRunning: Boolean = false,
    val lastScan: Long? = null,
)

data class DetailState(
    val device: Device,
    val ping: PingStats? = null,
    val pinging: Boolean = false,
    val ports: List<Int>? = null,
    val scanningPorts: Boolean = false,
)

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val scanner = NetworkScanner(app)
    private val storage = Storage(app)
    private val notifier = Notifier(app)
    private val identifier = Identifier(app)

    private val _state = MutableStateFlow(UiState(alertsEnabled = storage.alertsEnabled))
    val state: StateFlow<UiState> = _state.asStateFlow()

    private val _detail = MutableStateFlow<DetailState?>(null)
    val detail: StateFlow<DetailState?> = _detail.asStateFlow()

    private var monitorJob: Job? = null

    private val networkKey: String
        get() = _state.value.network.let { it.ssid ?: it.gateway ?: "rete" }

    fun refreshNetwork() {
        _state.update { it.copy(network = scanner.currentNetwork()) }
    }

    fun scan() {
        if (_state.value.scanning) return
        viewModelScope.launch {
            refreshNetwork()
            _state.update { it.copy(scanning = true, progress = 0f) }
            val net = _state.value.network
            identifier.reset()
            // mDNS, SSDP e NetBIOS girano in parallelo alla scansione degli indirizzi:
            // trovano anche chi non risponde né al ping né sulle porte TCP.
            val discovery = async {
                net.localIp?.let { identifier.discover(NetworkScanner.broadcastOf(it, net.prefixLength)) }
                    ?: emptyMap()
            }
            val scanned = scanner.scan(net) { done, total ->
                _state.update { it.copy(progress = done.toFloat() / total) }
            }
            val announced = discovery.await()
            val found = (scanned + extraDevices(net, scanned, announced.keys))
                .sortedBy { NetworkScanner.ipToLong(it.ip) }
            _state.update { it.copy(identifying = true) }
            val ids = identifier.identify(found.map { it.ip })
            val identified = found.map { d -> applyIdentity(d, ids[d.ip]) }
            val known = storage.knownKeys(networkKey)
            val firstScan = known.isEmpty()
            val devices = identified.map {
                it.copy(
                    customName = storage.customName(it.key),
                    isNew = !firstScan && it.key !in known,
                )
            }
            val previous = _state.value.devices.filter { old -> devices.none { it.key == old.key } }
                .map { it.copy(online = false, latencyMs = null) }

            notifyNew(devices.filter { it.isNew })
            storage.addKnown(networkKey, devices.map { it.key })
            _state.update {
                it.copy(
                    devices = devices + previous,
                    scanning = false,
                    identifying = false,
                    progress = 1f,
                    lastScan = System.currentTimeMillis(),
                )
            }
        }
    }

    /** Controlla ogni 30 secondi i dispositivi trovati e avvisa se cambiano stato. */
    fun toggleMonitoring() {
        if (monitorJob?.isActive == true) {
            monitorJob?.cancel()
            _state.update { it.copy(monitoring = false) }
            return
        }
        _state.update { it.copy(monitoring = true) }
        monitorJob = viewModelScope.launch {
            var cycle = 0
            while (isActive) {
                val current = _state.value.devices
                val updated = current.map { d ->
                    async {
                        val latency = scanner.probe(d.ip, 800)
                        // Chi è stato trovato solo via mDNS/SSDP/NetBIOS/ARP non risponde ai probe:
                        // lo consideriamo online finché la prossima scansione completa lo ritrova.
                        val silent = d.latencyMs == null && d.online
                        d.copy(
                            online = latency != null || silent,
                            latencyMs = latency,
                            lastSeen = if (latency != null) System.currentTimeMillis() else d.lastSeen,
                        )
                    }
                }.awaitAll()
                updated.forEach { u ->
                    val before = current.firstOrNull { it.key == u.key } ?: return@forEach
                    if (before.online && !u.online && !u.isSelf) alert("Dispositivo offline", "${u.displayName} (${u.ip}) non risponde")
                    if (!before.online && u.online) alert("Dispositivo di nuovo online", "${u.displayName} (${u.ip})")
                }
                _state.update { it.copy(devices = updated) }
                // Ogni 5 cicli (circa 2,5 minuti) rifà la scansione completa per trovare nuovi dispositivi.
                if (++cycle % 5 == 0) scan()
                delay(30_000)
            }
        }
    }

    fun setAlerts(enabled: Boolean) {
        storage.alertsEnabled = enabled
        _state.update { it.copy(alertsEnabled = enabled) }
    }

    fun runSpeedTest() {
        if (_state.value.speedRunning) return
        viewModelScope.launch {
            _state.update { it.copy(speedRunning = true, speed = null) }
            val r = scanner.speedTest()
            _state.update { it.copy(speedRunning = false, speed = r) }
        }
    }

    fun openDetail(device: Device) { _detail.value = DetailState(device) }
    fun closeDetail() { _detail.value = null }

    fun pingDetail() {
        val d = _detail.value ?: return
        viewModelScope.launch {
            _detail.value = d.copy(pinging = true, ping = null)
            val stats = scanner.ping(d.device.ip, 10)
            _detail.update { it?.copy(pinging = false, ping = stats) }
        }
    }

    fun scanPorts() {
        val d = _detail.value ?: return
        viewModelScope.launch {
            _detail.value = d.copy(scanningPorts = true, ports = null)
            val ports = scanner.openPorts(d.device.ip)
            _detail.update { it?.copy(scanningPorts = false, ports = ports) }
        }
    }

    fun rename(device: Device, name: String) {
        storage.setCustomName(device.key, name)
        val newName = name.takeIf { it.isNotBlank() }?.trim()
        _state.update { s ->
            s.copy(devices = s.devices.map { if (it.key == device.key) it.copy(customName = newName) else it })
        }
        _detail.update { it?.copy(device = it.device.copy(customName = newName)) }
    }

    /** Dispositivi che si sono fatti vivi solo tramite mDNS/SSDP/NetBIOS. */
    private fun extraDevices(net: NetworkInfo, scanned: List<Device>, announced: Set<String>): List<Device> {
        val local = net.localIp ?: return emptyList()
        val known = scanned.map { it.ip }.toSet()
        return announced
            .filter { it !in known && NetworkScanner.inSubnet(it, local, net.prefixLength) }
            .sortedBy { NetworkScanner.ipToLong(it) }
            .map { ip -> Device(ip = ip, isGateway = ip == net.gateway, isSelf = ip == local) }
    }

    private fun applyIdentity(d: Device, id: Identity?): Device {
        val base = d.copy(
            friendlyName = id?.friendlyName,
            model = id?.model,
            manufacturer = id?.manufacturer,
            netbiosName = id?.netbiosName,
            mdnsHost = id?.mdnsHost,
            webTitle = id?.webTitle,
            services = id?.services ?: emptySet(),
            ports = id?.ports ?: emptySet(),
        )
        return base.copy(type = Identifier.guessType(base, id))
    }

    private fun notifyNew(newOnes: List<Device>) {
        if (newOnes.isEmpty()) return
        val text = newOnes.joinToString { "${it.displayName} (${it.ip})" }
        alert(if (newOnes.size == 1) "Nuovo dispositivo in rete" else "${newOnes.size} nuovi dispositivi in rete", text)
    }

    private fun alert(title: String, text: String) {
        if (_state.value.alertsEnabled) notifier.notify(title, text)
    }
}
