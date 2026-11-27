package it.angelo.controllorete.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import it.angelo.controllorete.Device
import it.angelo.controllorete.MainViewModel
import it.angelo.controllorete.UiState
import java.text.DateFormat
import java.util.Date

private val Online = Color(0xFF2E7D32)
private val Offline = Color(0xFFC62828)

@Composable
fun App(vm: MainViewModel) {
    val scheme = if (androidx.compose.foundation.isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()
    MaterialTheme(colorScheme = scheme) {
        val state by vm.state.collectAsStateWithLifecycle()
        val detail by vm.detail.collectAsStateWithLifecycle()
        var tab by rememberSaveable { mutableIntStateOf(0) }

        Scaffold(
            bottomBar = {
                NavigationBar {
                    NavigationBarItem(tab == 0, { tab = 0 }, { Icon(Icons.Default.Devices, null) }, label = { Text("Dispositivi") })
                    NavigationBarItem(tab == 1, { tab = 1 }, { Icon(Icons.Default.Wifi, null) }, label = { Text("Rete") })
                }
            },
        ) { pad ->
            Box(Modifier.padding(pad).fillMaxSize()) {
                when (tab) {
                    0 -> DevicesScreen(state, vm)
                    else -> NetworkScreen(state, vm)
                }
            }
        }
        detail?.let { DeviceDetailDialog(it, vm) }
    }
}

@Composable
private fun DevicesScreen(state: UiState, vm: MainViewModel) {
    Column(Modifier.fillMaxSize()) {
        Surface(tonalElevation = 2.dp) {
            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                Text(state.network.ssid ?: "Rete locale", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                val online = state.devices.count { it.online }
                Text(
                    "$online dispositivi online" +
                        (state.lastScan?.let { " · ultima scansione " + DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(it)) } ?: ""),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = vm::scan, enabled = !state.scanning) {
                        Icon(Icons.Default.Search, null); Spacer(Modifier.width(6.dp)); Text("Scansiona")
                    }
                    FilledTonalButton(onClick = vm::toggleMonitoring, enabled = state.devices.isNotEmpty()) {
                        Icon(if (state.monitoring) Icons.Default.Stop else Icons.Default.MonitorHeart, null)
                        Spacer(Modifier.width(6.dp))
                        Text(if (state.monitoring) "Ferma" else "Monitora")
                    }
                }
                if (state.scanning) {
                    Spacer(Modifier.height(12.dp))
                    LinearProgressIndicator(progress = { state.progress }, modifier = Modifier.fillMaxWidth())
                }
                if (state.network.localIp != null && !state.network.isWifi) {
                    Spacer(Modifier.height(8.dp))
                    Text("Non sei connesso al Wi-Fi: la scansione funziona solo sulla rete locale.", color = Offline)
                }
            }
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 8.dp)) {
            items(state.devices, key = { it.key + it.ip }) { d -> DeviceRow(d) { vm.openDetail(d) } }
            if (state.devices.isEmpty() && !state.scanning) {
                item {
                    Text("Premi Scansiona per cercare i dispositivi collegati.", Modifier.padding(24.dp))
                }
            }
        }
    }
}

@Composable
private fun DeviceRow(d: Device, onClick: () -> Unit) {
    ListItem(
        modifier = Modifier.clickable(onClick = onClick),
        leadingContent = {
            Box(
                Modifier.size(40.dp).clip(CircleShape).background(MaterialTheme.colorScheme.secondaryContainer),
                contentAlignment = Alignment.Center,
            ) { Icon(iconFor(d), null) }
        },
        headlineContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(d.displayName, fontWeight = FontWeight.SemiBold)
                if (d.isNew) {
                    Spacer(Modifier.width(8.dp))
                    Badge(containerColor = MaterialTheme.colorScheme.tertiary) { Text("NUOVO") }
                }
            }
        },
        supportingContent = {
            Text(listOfNotNull(d.ip, d.mac, d.vendor?.takeIf { it != d.displayName }).joinToString(" · "))
        },
        trailingContent = {
            Column(horizontalAlignment = Alignment.End) {
                Box(Modifier.size(10.dp).clip(CircleShape).background(if (d.online) Online else Offline))
                Text(d.latencyMs?.let { "$it ms" } ?: "offline", style = MaterialTheme.typography.labelSmall)
            }
        },
    )
}

private fun iconFor(d: Device): ImageVector = when {
    d.isGateway -> Icons.Default.Router
    d.isSelf -> Icons.Default.Smartphone
    else -> {
        val n = (d.displayName + " " + (d.vendor ?: "")).lowercase()
        when {
            listOf("iphone", "android", "galaxy", "pixel", "phone").any { it in n } -> Icons.Default.PhoneAndroid
            listOf("tv", "chromecast", "roku", "firetv").any { it in n } -> Icons.Default.Tv
            listOf("printer", "epson", "brother", "hp").any { it in n } -> Icons.Default.Print
            listOf("pc", "desktop", "laptop", "macbook", "windows").any { it in n } -> Icons.Default.Computer
            listOf("sonos", "speaker", "echo", "nest").any { it in n } -> Icons.Default.Speaker
            listOf("espressif", "iot", "hue", "plug").any { it in n } -> Icons.Default.Lightbulb
            else -> Icons.Default.DevicesOther
        }
    }
}

@Composable
private fun NetworkScreen(state: UiState, vm: MainViewModel) {
    LaunchedEffect(Unit) { vm.refreshNetwork() }
    val n = state.network
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("La tua rete", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                InfoRow("Nome Wi-Fi", n.ssid ?: if (n.isWifi) "Nascosto (serve il permesso posizione)" else "Non su Wi-Fi")
                InfoRow("IP del telefono", n.localIp?.let { "$it/${n.prefixLength}" } ?: "-")
                InfoRow("Router (gateway)", n.gateway ?: "-")
                InfoRow("DNS", n.dns.joinToString().ifEmpty { "-" })
                InfoRow("Velocità collegamento", n.linkSpeedMbps?.let { "$it Mbps" } ?: "-")
                InfoRow("Segnale", n.signalDbm?.let { "$it dBm (${signalLabel(it)})" } ?: "-")
            }
        }
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Test di velocità", style = MaterialTheme.typography.titleMedium)
                val s = state.speed
                when {
                    state.speedRunning -> LinearProgressIndicator(Modifier.fillMaxWidth())
                    s?.error != null -> Text(s.error, color = Offline)
                    s != null -> {
                        InfoRow("Download", "%.1f Mbps".format(s.downloadMbps ?: 0.0))
                        InfoRow("Ping Internet", s.internetPingMs?.let { "$it ms" } ?: "-")
                    }
                }
                Button(onClick = vm::runSpeedTest, enabled = !state.speedRunning) { Text("Avvia test") }
                Text("Scarica circa 15 MB da Cloudflare.", style = MaterialTheme.typography.labelSmall)
            }
        }
        Card(Modifier.fillMaxWidth()) {
            Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Notifiche", style = MaterialTheme.typography.titleMedium)
                    Text("Avvisa quando entra un nuovo dispositivo o uno va offline", style = MaterialTheme.typography.bodySmall)
                }
                Switch(checked = state.alertsEnabled, onCheckedChange = vm::setAlerts)
            }
        }
    }
}

private fun signalLabel(dbm: Int) = when {
    dbm >= -55 -> "ottimo"
    dbm >= -67 -> "buono"
    dbm >= -75 -> "discreto"
    else -> "debole"
}

@Composable
internal fun InfoRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth()) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
    }
}
