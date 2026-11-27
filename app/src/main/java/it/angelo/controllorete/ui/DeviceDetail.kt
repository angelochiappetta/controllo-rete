package it.angelo.controllorete.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import it.angelo.controllorete.DetailState
import it.angelo.controllorete.MainViewModel

private val portNames = mapOf(
    21 to "FTP", 22 to "SSH", 23 to "Telnet", 25 to "SMTP", 53 to "DNS", 80 to "Web (HTTP)",
    110 to "POP3", 139 to "NetBIOS", 143 to "IMAP", 443 to "Web (HTTPS)", 445 to "Condivisione file (SMB)",
    554 to "Videocamera (RTSP)", 631 to "Stampante (IPP)", 1883 to "MQTT (IoT)", 3389 to "Desktop remoto",
    5000 to "UPnP / NAS", 5353 to "mDNS", 8008 to "Chromecast", 8009 to "Chromecast", 8080 to "Web alternativo",
    8443 to "Web HTTPS alternativo", 9100 to "Stampante", 32400 to "Plex", 62078 to "iPhone/iPad (sync)",
)

@Composable
fun DeviceDetailDialog(s: DetailState, vm: MainViewModel) {
    val d = s.device
    var name by remember(d.key) { mutableStateOf(d.customName ?: "") }
    AlertDialog(
        onDismissRequest = vm::closeDetail,
        confirmButton = { TextButton(onClick = vm::closeDetail) { Text("Chiudi") } },
        title = { Text(d.displayName) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                InfoRow("IP", d.ip)
                InfoRow("MAC", d.mac ?: "non disponibile")
                InfoRow("Produttore", d.vendor ?: "sconosciuto")
                InfoRow("Nome di rete", d.hostname ?: "-")
                InfoRow("Stato", if (d.online) "online (${d.latencyMs ?: "?"} ms)" else "offline")

                OutlinedTextField(
                    value = name, onValueChange = { name = it },
                    label = { Text("Nome personalizzato") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                TextButton(onClick = { vm.rename(d, name) }) { Text("Salva nome") }

                HorizontalDivider()
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(onClick = vm::pingDetail, enabled = !s.pinging) { Text("Ping x10") }
                    FilledTonalButton(onClick = vm::scanPorts, enabled = !s.scanningPorts) { Text("Porte aperte") }
                }
                if (s.pinging || s.scanningPorts) LinearProgressIndicator(Modifier.fillMaxWidth())
                s.ping?.let { p ->
                    InfoRow("Risposte", "${p.received}/${p.sent} (perdita ${p.lossPercent}%)")
                    InfoRow("Min / media / max", "${p.minMs ?: "-"} / ${p.avgMs ?: "-"} / ${p.maxMs ?: "-"} ms")
                }
                s.ports?.let { ports ->
                    if (ports.isEmpty()) Text("Nessuna porta comune aperta.")
                    else ports.forEach { InfoRow("Porta $it", portNames[it] ?: "") }
                }
            }
        },
    )
}
