package it.angelo.controllorete.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import it.angelo.controllorete.Device
import it.angelo.controllorete.MainViewModel
import it.angelo.controllorete.UiState
import java.text.DateFormat
import java.util.Date

private enum class Filter(val label: String) { ALL("Tutti"), ONLINE("Online"), NEW("Nuovi"), OFFLINE("Offline") }

@Composable
fun App(vm: MainViewModel) {
    ControlloReteTheme {
        val state by vm.state.collectAsStateWithLifecycle()
        val detail by vm.detail.collectAsStateWithLifecycle()
        var tab by rememberSaveable { mutableIntStateOf(0) }

        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            bottomBar = {
                NavigationBar {
                    NavigationBarItem(tab == 0, { tab = 0 }, { Icon(Icons.Default.Devices, null) }, label = { Text("Dispositivi") })
                    NavigationBarItem(tab == 1, { tab = 1 }, { Icon(Icons.Default.Wifi, null) }, label = { Text("Rete") })
                }
            },
            floatingActionButton = {
                if (tab == 0 && state.devices.isNotEmpty()) {
                    ExtendedFloatingActionButton(
                        onClick = vm::toggleMonitoring,
                        icon = { Icon(if (state.monitoring) Icons.Default.Stop else Icons.Default.MonitorHeart, null) },
                        text = { Text(if (state.monitoring) "Ferma monitoraggio" else "Monitora") },
                        containerColor = if (state.monitoring) MaterialTheme.colorScheme.errorContainer
                        else MaterialTheme.colorScheme.primaryContainer,
                    )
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
        detail?.let { DeviceDetailSheet(it, vm) }
    }
}

@Composable
private fun HeroCard(content: @Composable ColumnScope.() -> Unit) {
    val c = MaterialTheme.colorScheme
    Box(
        Modifier
            .fillMaxWidth()
            .padding(16.dp)
            .clip(RoundedCornerShape(28.dp))
            .background(Brush.linearGradient(listOf(c.primary, c.tertiary)))
            .padding(20.dp)
            .animateContentSize(),
    ) { Column(content = content) }
}

@Composable
private fun DevicesScreen(state: UiState, vm: MainViewModel) {
    var filter by rememberSaveable { mutableStateOf(Filter.ALL) }
    val online = state.devices.count { it.online }
    val news = state.devices.count { it.isNew }
    val offline = state.devices.count { !it.online }
    val shown = state.devices.filter {
        when (filter) {
            Filter.ALL -> true
            Filter.ONLINE -> it.online
            Filter.NEW -> it.isNew
            Filter.OFFLINE -> !it.online
        }
    }.sortedWith(compareByDescending<Device> { it.isGateway }.thenByDescending { it.isSelf }
        .thenByDescending { it.online }.thenBy { it.displayName.lowercase() })

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 96.dp)) {
        item {
            HeroCard {
                val onC = MaterialTheme.colorScheme.onPrimary
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Wifi, null, tint = onC)
                    Spacer(Modifier.width(8.dp))
                    Text(state.network.ssid ?: "Rete locale", color = onC,
                        style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Text(
                    state.lastScan?.let { "Ultima scansione alle " + DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(it)) }
                        ?: "Premi Scansiona per trovare i dispositivi",
                    color = onC.copy(alpha = 0.85f), style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.height(16.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Stat("$online", "online", onC)
                    Stat("$news", "nuovi", onC)
                    Stat("$offline", "offline", onC)
                }
                Spacer(Modifier.height(16.dp))
                if (state.scanning) {
                    Text(
                        if (state.identifying) "Riconosco i dispositivi…" else "Cerco i dispositivi… ${(state.progress * 100).toInt()}%",
                        color = onC, style = MaterialTheme.typography.labelLarge,
                    )
                    Spacer(Modifier.height(8.dp))
                    if (state.identifying) LinearProgressIndicator(Modifier.fillMaxWidth().clip(CircleShape), color = onC, trackColor = onC.copy(alpha = 0.3f))
                    else LinearProgressIndicator(progress = { state.progress }, modifier = Modifier.fillMaxWidth().clip(CircleShape), color = onC, trackColor = onC.copy(alpha = 0.3f))
                } else {
                    Button(
                        onClick = vm::scan,
                        colors = ButtonDefaults.buttonColors(containerColor = onC, contentColor = MaterialTheme.colorScheme.primary),
                    ) {
                        Icon(Icons.Default.Radar, null); Spacer(Modifier.width(8.dp)); Text("Scansiona la rete")
                    }
                }
                if (state.network.localIp != null && !state.network.isWifi) {
                    Spacer(Modifier.height(8.dp))
                    Text("Non sei sul Wi-Fi: la scansione vede solo la rete locale.", color = onC)
                }
            }
        }
        if (state.devices.isNotEmpty()) {
            item {
                Row(
                    Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Filter.entries.forEach { f ->
                        FilterChip(selected = filter == f, onClick = { filter = f }, label = { Text(f.label) })
                    }
                }
                Spacer(Modifier.height(8.dp))
            }
        }
        items(shown, key = { it.key + it.ip }) { d -> DeviceCard(d) { vm.openDetail(d) } }
        if (state.devices.isEmpty() && !state.scanning) {
            item {
                Column(Modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Default.Devices, null, Modifier.size(56.dp), tint = MaterialTheme.colorScheme.outline)
                    Spacer(Modifier.height(8.dp))
                    Text("Nessun dispositivo ancora", style = MaterialTheme.typography.titleMedium)
                }
            }
        }
    }
}

@Composable
private fun Stat(value: String, label: String, color: Color) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, color = color, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Text(label, color = color.copy(alpha = 0.85f), style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
fun TypeBadge(d: Device, size: Int = 48) {
    val col = d.type.color()
    Box(
        Modifier.size(size.dp).clip(RoundedCornerShape((size / 3).dp)).background(col.copy(alpha = 0.16f)),
        contentAlignment = Alignment.Center,
    ) { Icon(d.type.icon(), null, tint = col, modifier = Modifier.size((size / 2).dp)) }
}

@Composable
private fun DeviceCard(d: Device, onClick: () -> Unit) {
    ElevatedCard(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 5.dp),
        shape = RoundedCornerShape(20.dp),
    ) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            TypeBadge(d)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(d.displayName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    if (d.isNew) {
                        Spacer(Modifier.width(6.dp))
                        Pill("NUOVO", MaterialTheme.colorScheme.tertiary)
                    }
                }
                val sub = listOfNotNull(
                    when {
                        d.isSelf -> "Questo telefono"
                        d.type != it.angelo.controllorete.DeviceType.UNKNOWN -> d.type.label
                        else -> null
                    },
                    d.details,
                ).joinToString(" · ")
                if (sub.isNotBlank()) Text(sub, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(d.ip, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.outline)
            }
            Spacer(Modifier.width(8.dp))
            StatusPill(d)
        }
    }
}

@Composable
fun Pill(text: String, color: Color) {
    Text(
        text,
        Modifier.clip(CircleShape).background(color.copy(alpha = 0.16f)).padding(horizontal = 8.dp, vertical = 2.dp),
        color = color, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold,
    )
}

@Composable
fun StatusPill(d: Device) {
    val col = if (d.online) OnlineGreen else OfflineRed
    Row(
        Modifier.clip(CircleShape).background(col.copy(alpha = 0.14f)).padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(col))
        Spacer(Modifier.width(6.dp))
        Text(if (d.online) d.latencyMs?.let { "$it ms" } ?: "online" else "offline",
            color = col, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun NetworkScreen(state: UiState, vm: MainViewModel) {
    LaunchedEffect(Unit) { vm.refreshNetwork() }
    val n = state.network
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        HeroCard {
            val onC = MaterialTheme.colorScheme.onPrimary
            Text("La tua rete", color = onC.copy(alpha = 0.85f), style = MaterialTheme.typography.labelLarge)
            Text(n.ssid ?: if (n.isWifi) "Wi-Fi" else "Non su Wi-Fi", color = onC,
                style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(12.dp))
            val bars = n.signalDbm?.let { signalBars(it) } ?: 0
            Row(verticalAlignment = Alignment.Bottom) {
                (1..4).forEach { i ->
                    Box(Modifier.padding(end = 4.dp).width(10.dp).height((8 + i * 7).dp).clip(RoundedCornerShape(3.dp))
                        .background(if (i <= bars) onC else onC.copy(alpha = 0.3f)))
                }
                Spacer(Modifier.width(12.dp))
                Text(n.signalDbm?.let { "Segnale ${signalLabel(it)} ($it dBm)" } ?: "Segnale non disponibile",
                    color = onC, style = MaterialTheme.typography.bodyMedium)
            }
        }
        SectionCard {
            InfoLine(Icons.Default.Smartphone, "IP del telefono", n.localIp?.let { "$it/${n.prefixLength}" } ?: "-")
            InfoLine(Icons.Default.Router, "Router", n.gateway ?: "-")
            InfoLine(Icons.Default.Dns, "DNS", n.dns.joinToString().ifEmpty { "-" })
            InfoLine(Icons.Default.NetworkCheck, "Velocità Wi-Fi", n.linkSpeedMbps?.let { "$it Mbps" } ?: "-")
        }
        SectionCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Speed, null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(10.dp))
                Text("Test di velocità", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            }
            Spacer(Modifier.height(12.dp))
            val s = state.speed
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                BigValue(s?.downloadMbps?.let { "%.0f".format(it) } ?: "–", "Mbps download")
                BigValue(s?.internetPingMs?.toString() ?: "–", "ms ping")
            }
            AnimatedVisibility(state.speedRunning) {
                LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 12.dp).clip(CircleShape))
            }
            s?.error?.let { Text(it, color = OfflineRed, modifier = Modifier.padding(top = 8.dp)) }
            Spacer(Modifier.height(12.dp))
            FilledTonalButton(onClick = vm::runSpeedTest, enabled = !state.speedRunning, modifier = Modifier.fillMaxWidth()) {
                Text(if (state.speedRunning) "Test in corso…" else "Avvia test")
            }
            Text("Scarica circa 15 MB da Cloudflare.", style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.outline, modifier = Modifier.padding(top = 6.dp))
        }
        SectionCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Notifications, null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text("Notifiche", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text("Avvisa quando entra un nuovo dispositivo o uno va offline",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(checked = state.alertsEnabled, onCheckedChange = vm::setAlerts)
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
fun SectionCard(content: @Composable ColumnScope.() -> Unit) {
    ElevatedCard(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), shape = RoundedCornerShape(24.dp)) {
        Column(Modifier.padding(18.dp), content = content)
    }
}

@Composable
fun InfoLine(icon: ImageVector, label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(12.dp))
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun BigValue(value: String, label: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary)
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private fun signalBars(dbm: Int) = when {
    dbm >= -55 -> 4
    dbm >= -67 -> 3
    dbm >= -75 -> 2
    else -> 1
}

private fun signalLabel(dbm: Int) = when {
    dbm >= -55 -> "ottimo"
    dbm >= -67 -> "buono"
    dbm >= -75 -> "discreto"
    else -> "debole"
}
