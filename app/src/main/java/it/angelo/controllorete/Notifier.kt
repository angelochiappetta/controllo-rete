package it.angelo.controllorete

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat

class Notifier(private val context: Context) {
    private val channelId = "dispositivi"

    init {
        val channel = NotificationChannel(
            channelId, "Avvisi dispositivi", NotificationManager.IMPORTANCE_DEFAULT
        ).apply { description = "Nuovi dispositivi o dispositivi andati offline" }
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    fun notify(title: String, text: String) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) return
        val n = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(android.R.drawable.stat_sys_warning)
            .setContentTitle(title)
            .setContentText(text)
            .setAutoCancel(true)
            .build()
        NotificationManagerCompat.from(context).notify((title + text).hashCode(), n)
    }
}
