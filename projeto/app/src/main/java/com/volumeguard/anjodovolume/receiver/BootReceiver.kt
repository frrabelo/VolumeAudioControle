package com.volumeguard.anjodovolume.receiver

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.volumeguard.anjodovolume.R
import com.volumeguard.anjodovolume.data.GuardianPrefs
import com.volumeguard.anjodovolume.service.VolumeGuardianService
import com.volumeguard.anjodovolume.ui.MainActivity

/**
 * Restarts the VolumeGuardianService after device reboot or app update when enabled by the user.
 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action !in SUPPORTED_ACTIONS) return

        val prefs = GuardianPrefs(context)
        if (!prefs.isEnabled) return
        if (action != Intent.ACTION_MY_PACKAGE_REPLACED && !prefs.startOnBoot) return

        val serviceIntent = Intent(context, VolumeGuardianService::class.java).apply {
            this.action = VolumeGuardianService.ACTION_START_OR_SYNC
        }

        try {
            ContextCompat.startForegroundService(context, serviceIntent)
        } catch (_: Exception) {
            showFallbackBootNotification(context)
        }
    }

    private fun showFallbackBootNotification(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return
        }

        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channelId = context.getString(R.string.boot_fallback_channel_id)
        val channel = NotificationChannel(
            channelId,
            context.getString(R.string.boot_fallback_channel_name),
            NotificationManager.IMPORTANCE_DEFAULT
        )
        nm.createNotificationChannel(channel)

        val openAppIntent = PendingIntent.getActivity(
            context,
            101,
            Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_notification_volume)
            .setContentTitle("Anjo do Volume precisa ser reativado")
            .setContentText("O sistema bloqueou o início automático no boot. Toque para reativar.")
            .setContentIntent(openAppIntent)
            .setAutoCancel(true)
            .build()

        nm.notify(BOOT_FALLBACK_NOTIFICATION_ID, notification)
    }

    companion object {
        private const val BOOT_FALLBACK_NOTIFICATION_ID = 2002
        private val SUPPORTED_ACTIONS = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            "com.htc.intent.action.QUICKBOOT_POWERON",
            "android.intent.action.QUICKBOOT_POWERON"
        )
    }
}
