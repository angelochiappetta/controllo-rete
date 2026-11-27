package it.angelo.controllorete.ui

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import it.angelo.controllorete.DeviceType

private val LightColors = lightColorScheme(
    primary = Color(0xFF3949AB), onPrimary = Color.White,
    primaryContainer = Color(0xFFDDE1FF), onPrimaryContainer = Color(0xFF001257),
    secondary = Color(0xFF00838F), tertiary = Color(0xFF00ACC1),
    background = Color(0xFFF7F8FC), surface = Color(0xFFF7F8FC),
)
private val DarkColors = darkColorScheme(
    primary = Color(0xFFB9C3FF), onPrimary = Color(0xFF08218A),
    secondary = Color(0xFF4FD8EB), tertiary = Color(0xFF4DD0E1),
)

@Composable
fun ControlloReteTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val colors = when {
        Build.VERSION.SDK_INT >= 31 -> {
            val ctx = LocalContext.current
            if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
        }
        dark -> DarkColors
        else -> LightColors
    }
    MaterialTheme(colorScheme = colors, content = content)
}

val OnlineGreen = Color(0xFF2E9E5B)
val OfflineRed = Color(0xFFD64545)

fun DeviceType.icon(): ImageVector = when (this) {
    DeviceType.ROUTER -> Icons.Default.Router
    DeviceType.PHONE -> Icons.Default.Smartphone
    DeviceType.COMPUTER -> Icons.Default.Computer
    DeviceType.TV -> Icons.Default.Tv
    DeviceType.SPEAKER -> Icons.Default.Speaker
    DeviceType.PRINTER -> Icons.Default.Print
    DeviceType.CAMERA -> Icons.Default.Videocam
    DeviceType.NAS -> Icons.Default.Storage
    DeviceType.CONSOLE -> Icons.Default.SportsEsports
    DeviceType.IOT -> Icons.Default.Lightbulb
    DeviceType.UNKNOWN -> Icons.Default.DevicesOther
}

fun DeviceType.color(): Color = when (this) {
    DeviceType.ROUTER -> Color(0xFF5C6BC0)
    DeviceType.PHONE -> Color(0xFF26A69A)
    DeviceType.COMPUTER -> Color(0xFF42A5F5)
    DeviceType.TV -> Color(0xFFAB47BC)
    DeviceType.SPEAKER -> Color(0xFFEC407A)
    DeviceType.PRINTER -> Color(0xFF8D6E63)
    DeviceType.CAMERA -> Color(0xFFEF5350)
    DeviceType.NAS -> Color(0xFF78909C)
    DeviceType.CONSOLE -> Color(0xFF7E57C2)
    DeviceType.IOT -> Color(0xFFFFA726)
    DeviceType.UNKNOWN -> Color(0xFF9E9E9E)
}
