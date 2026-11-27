package it.angelo.controllorete.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import it.angelo.controllorete.DetailState
import it.angelo.controllorete.MainViewModel

private val portNames = mapOf(
    21 to "FTP", 22 to "SSH", 23 to "Telnet", 25 to "SMTP", 53 to "DNS", 80 to "Web",
    110 to "POP3", 139 to "NetBIOS", 143 to "IMAP", 443 to "Web sicuro", 445 to "Condivisione file",
    515 to "Stampa", 554 to "Video (RTSP)", 631 to "Stampa (IPP)", 1883 to "MQTT", 3389 to "Desktop remoto",
    5000 to "NAS / UPnP", 5001 to "NAS", 5353 to "mDNS", 7000 to "AirPlay", 8008 to "Chromecast",
    8009 to "Chromecast", 8080 to "Web alt.", 8443 to "Web sicuro alt.", 8554 to "Video", 9100 to "Stampa",
    32400 to "Plex", 49152 to "UPnP", 62078 to "iPhone/iPad", 37777 to "Videocamera", 34567 to "Videocamera",
)

private val serviceNames = mapOf(
    "_googlecast._tcp" to "Chromecast", "_airplay._tcp" to "AirPlay", "_raop._tcp" to "AirPlay audio",
    "_companion-link._tcp" to "Apple", "_apple-mobdev2._tcp" to "iPhone/iPad", "_ipp._tcp" to "Stampante",
    "_ipps._tcp" to "Stampante", "_printer._tcp" to "Stampante", "_pdl-datastream._tcp" to "Stampante",
    "_scanner._tcp" to "Scanner", "_uscan._tcp" to "Scanner", "_spotify-connect._tcp" to "Spotify Connect",
    "_sonos._tcp" to "Sonos", "_hap._tcp" to "HomeKit", "_homekit._tcp" to "HomeKit", "_matter._tcp" to "Matter",
    "_matterc._udp" to "Matter", "_hue._tcp" to "Philips Hue", "_esphomelib._tcp" to "ESPHome",
    "_amzn-wplay._tcp" to "Fire TV", "_androidtvremote2._tcp" to "Android TV", "_adb-tls-connect._tcp" to "Android",
    "_smb._tcp" to "Condivisione file", "_afpovertcp._tcp" to "Mac (file)", "_workstation._tcp" to "Computer",
    "_ssh._tcp" to "SSH", "_rtsp._tcp" to "Video", "_http._tcp" to "Pagina web", "_nvstream._tcp" to "NVIDIA",
    "_daap._tcp" to "iTunes", "_mqtt._tcp" to "MQTT", "_miio._udp" to "Xiaomi", "_device-info._tcp" to "Bonjour",
    "netbios" to "Windows/NetBIOS", "upnp" to "UPnP",
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun DeviceDetailSheet(s: DetailState, vm: MainViewModel) {
    val d = s.device
    var name by remember(d.key) { mutableStateOf(d.customName ?: "") }
    ModalBottomSheet(
        onDismissRequest = vm::closeDetail,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 32.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TypeBadge(d, size = 64)
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    Text(d.displayName, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    Text(listOfNotNull(d.type.label, d.details).joinToString(" · "),
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(6.dp))
                    StatusPill(d)
                }
            }
            Spacer(Modifier.height(16.dp))
            SectionTitle("Informazioni")
            InfoLine(Icons.Default.Lan, "Indirizzo IP", d.ip)
            InfoLine(Icons.Default.Fingerprint, "MAC", d.mac ?: "non disponibile")
            d.manufacturer?.let { InfoLine(Icons.Default.Factory, "Produttore", it) }
            d.model?.let { InfoLine(Icons.Default.Info, "Modello", it) }
            (d.mdnsHost ?: d.netbiosName ?: d.hostname)?.let { InfoLine(Icons.Default.Badge, "Nome di rete", it) }
            d.webTitle?.let { InfoLine(Icons.Default.Language, "Pagina web", it) }

            val services = d.services.mapNotNull { serviceNames[it] ?: if (it.startsWith("upnp:")) null else it }.distinct()
            if (services.isNotEmpty()) {
                Spacer(Modifier.height(12.dp))
                SectionTitle("Servizi trovati")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    services.forEach { SuggestionChip(onClick = {}, label = { Text(it) }) }
                }
            }

            Spacer(Modifier.height(12.dp))
            SectionTitle("Nome personalizzato")
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = name, onValueChange = { name = it }, singleLine = true,
                    placeholder = { Text("Es. TV del salotto") }, modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                FilledTonalIconButton(onClick = { vm.rename(d, name) }) { Icon(Icons.Default.Check, "Salva") }
            }

            Spacer(Modifier.height(16.dp))
            SectionTitle("Strumenti")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(onClick = vm::pingDetail, enabled = !s.pinging, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Default.NetworkPing, null); Spacer(Modifier.width(6.dp)); Text("Ping x10")
                }
                FilledTonalButton(onClick = vm::scanPorts, enabled = !s.scanningPorts, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Default.Search, null); Spacer(Modifier.width(6.dp)); Text("Porte")
                }
            }
            if (s.pinging || s.scanningPorts) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 12.dp))
            s.ping?.let { p ->
                Spacer(Modifier.height(8.dp))
                InfoLine(Icons.Default.CheckCircle, "Risposte", "${p.received}/${p.sent} (perdita ${p.lossPercent}%)")
                InfoLine(Icons.Default.Timer, "Min / media / max", "${p.minMs ?: "-"} / ${p.avgMs ?: "-"} / ${p.maxMs ?: "-"} ms")
            }
            s.ports?.let { ports ->
                Spacer(Modifier.height(8.dp))
                if (ports.isEmpty()) Text("Nessuna porta comune aperta.")
                else FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ports.forEach { AssistChip(onClick = {}, label = { Text("$it · ${portNames[it] ?: "?"}") }) }
                }
            }
        }
    }
}

@Composable
private fun SectionTitle(t: String) {
    Text(t, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary,
        fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(vertical = 6.dp))
}
