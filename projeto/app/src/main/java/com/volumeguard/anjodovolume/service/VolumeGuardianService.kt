package com.volumeguard.anjodovolume.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.database.ContentObserver
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.volumeguard.anjodovolume.R
import com.volumeguard.anjodovolume.audio.VolumeHelper
import com.volumeguard.anjodovolume.data.GuardianPrefs
import com.volumeguard.anjodovolume.ui.MainActivity
import kotlin.random.Random

/**
 * Foreground service that acts as a guardian angel for audio volume.
 * Combines instant event listeners (ContentObserver, BroadcastReceiver, AudioDeviceCallback)
 * with an optional randomized watchdog cycle and anti-loop safe-volume protection.
 */
class VolumeGuardianService : Service() {

    private lateinit var prefs: GuardianPrefs
    private lateinit var audioManager: AudioManager
    private lateinit var notificationManager: NotificationManager

    private val handler = Handler(Looper.getMainLooper())
    private var ignoreSelfUntilMs: Long = 0L

    private val safeCeilingByStream = mutableMapOf<Int, Int>()
    private val safeCeilingUntilMs = mutableMapOf<Int, Long>()
    private val lastAttemptMsByStream = mutableMapOf<Int, Long>()

    private var isWatchdogScheduled = false
    private var isReceiversRegistered = false

    private val watchdogRunnable = object : Runnable {
        override fun run() {
            isWatchdogScheduled = false
            if (!prefs.isEnabled) {
                stopSelf()
                return
            }
            if (!prefs.isPaused && prefs.randomWatchdogEnabled) {
                enforceAllStreams()
                scheduleNextWatchdogTick()
            }
        }
    }

    private val resyncRunnables = mutableListOf<Runnable>()

    private val volumeContentObserver = object : ContentObserver(handler) {
        override fun onChange(selfChange: Boolean) {
            super.onChange(selfChange)
            if (SystemClock.elapsedRealtime() < ignoreSelfUntilMs) return
            if (!prefs.isPaused && prefs.isEnabled) {
                enforceAllStreams()
            }
        }
    }

    private val systemEventReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (!prefs.isEnabled) return
            val action = intent?.action ?: return

            when (action) {
                ACTION_VOLUME_CHANGED -> {
                    if (SystemClock.elapsedRealtime() < ignoreSelfUntilMs) return
                    if (!prefs.isPaused) {
                        enforceAllStreams()
                    }
                    notifyUiUpdated()
                }
                Intent.ACTION_HEADSET_PLUG,
                AudioManager.ACTION_AUDIO_BECOMING_NOISY,
                ACTION_BT_A2DP_CONNECTION,
                ACTION_BT_HEADSET_CONNECTION -> {
                    clearSafeCeilings()
                    if (!prefs.isPaused) {
                        scheduleRouteResync()
                    }
                    updateNotification()
                    notifyUiUpdated()
                }
            }
        }
    }

    private val audioDeviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
            clearSafeCeilings()
            if (prefs.isEnabled && !prefs.isPaused) {
                scheduleRouteResync()
            }
            updateNotification()
            notifyUiUpdated()
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
            clearSafeCeilings()
            if (prefs.isEnabled && !prefs.isPaused) {
                scheduleRouteResync()
            }
            updateNotification()
            notifyUiUpdated()
        }
    }

    override fun onCreate() {
        super.onCreate()
        prefs = GuardianPrefs(this)
        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        createNotificationChannel()
        startForegroundCompat(buildNotification())
        registerMonitors()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForegroundCompat(buildNotification())

        when (intent?.action) {
            ACTION_TOGGLE_PAUSE -> {
                prefs.isPaused = !prefs.isPaused
                if (!prefs.isPaused) {
                    clearSafeCeilings()
                    enforceAllStreams()
                }
            }
            ACTION_FORCE_ENFORCE -> {
                clearSafeCeilings()
                if (!prefs.isPaused) {
                    enforceAllStreams()
                }
            }
            ACTION_STOP -> {
                prefs.isEnabled = false
                stopSelf()
                notifyUiUpdated()
                return START_NOT_STICKY
            }
            else -> {
                if (!prefs.isEnabled) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                clearSafeCeilings()
                if (!prefs.isPaused) {
                    enforceAllStreams()
                }
            }
        }

        syncWatchdogState()
        updateNotification()
        notifyUiUpdated()
        return START_STICKY
    }

    override fun onDestroy() {
        unregisterMonitors()
        cancelWatchdog()
        cancelRouteResync()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            getString(R.string.notification_channel_id),
            getString(R.string.notification_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.notification_channel_desc)
            setShowBadge(false)
            enableLights(false)
            enableVibration(false)
            setSound(null, null)
        }
        notificationManager.createNotificationChannel(channel)
    }

    private fun buildNotification(): Notification {
        val openAppIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val togglePauseIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, VolumeGuardianService::class.java).apply {
                action = ACTION_TOGGLE_PAUSE
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val outputDesc = VolumeHelper.describeAudioOutput(audioManager)
        val title = if (prefs.isPaused) {
            "Anjo do Volume pausado"
        } else {
            "Anjo do Volume ativo (${prefs.targetMediaPercent}%)"
        }
        val text = if (prefs.isPaused) {
            "Volume livre temporariamente • $outputDesc"
        } else {
            "$outputDesc • Correções: ${prefs.correctionCount}"
        }
        val pauseLabel = if (prefs.isPaused) "Retomar" else "Pausar"

        return NotificationCompat.Builder(this, getString(R.string.notification_channel_id))
            .setSmallIcon(R.drawable.ic_notification_volume)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openAppIntent)
            .addAction(0, pauseLabel, togglePauseIntent)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    private fun updateNotification() {
        if (!prefs.isEnabled) return
        try {
            notificationManager.notify(NOTIFICATION_ID, buildNotification())
        } catch (_: SecurityException) {
            // Ignora se o usuário revogou POST_NOTIFICATIONS; o foreground service já está ativo
        }
    }

    private fun registerMonitors() {
        if (isReceiversRegistered) return

        contentResolver.registerContentObserver(
            Settings.System.CONTENT_URI,
            true,
            volumeContentObserver
        )

        val filter = IntentFilter().apply {
            addAction(ACTION_VOLUME_CHANGED)
            addAction(Intent.ACTION_HEADSET_PLUG)
            addAction(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
            addAction(ACTION_BT_A2DP_CONNECTION)
            addAction(ACTION_BT_HEADSET_CONNECTION)
        }
        ContextCompat.registerReceiver(
            this,
            systemEventReceiver,
            filter,
            ContextCompat.RECEIVER_EXPORTED
        )

        audioManager.registerAudioDeviceCallback(audioDeviceCallback, handler)
        isReceiversRegistered = true
    }

    private fun unregisterMonitors() {
        if (!isReceiversRegistered) return
        try {
            contentResolver.unregisterContentObserver(volumeContentObserver)
        } catch (_: Exception) {
        }
        try {
            unregisterReceiver(systemEventReceiver)
        } catch (_: Exception) {
        }
        try {
            audioManager.unregisterAudioDeviceCallback(audioDeviceCallback)
        } catch (_: Exception) {
        }
        isReceiversRegistered = false
    }

    private fun syncWatchdogState() {
        if (prefs.isEnabled && !prefs.isPaused && prefs.randomWatchdogEnabled) {
            if (!isWatchdogScheduled) {
                scheduleNextWatchdogTick()
            }
        } else {
            cancelWatchdog()
        }
    }

    private fun scheduleNextWatchdogTick() {
        cancelWatchdog()
        val randomDelayMs = Random.nextLong(WATCHDOG_MIN_DELAY_MS, WATCHDOG_MAX_DELAY_MS + 1L)
        isWatchdogScheduled = true
        handler.postDelayed(watchdogRunnable, randomDelayMs)
    }

    private fun cancelWatchdog() {
        handler.removeCallbacks(watchdogRunnable)
        isWatchdogScheduled = false
    }

    private fun scheduleRouteResync() {
        cancelRouteResync()
        // Re-checa em estágios porque algumas ROMs aplicam o volume salvo do fone alguns ms após conectar
        val delays = longArrayOf(0L, 150L, 450L, 1000L)
        for (delay in delays) {
            val task = Runnable {
                if (prefs.isEnabled && !prefs.isPaused) {
                    enforceAllStreams()
                }
            }
            resyncRunnables.add(task)
            if (delay == 0L) {
                handler.post(task)
            } else {
                handler.postDelayed(task, delay)
            }
        }
    }

    private fun cancelRouteResync() {
        resyncRunnables.forEach { handler.removeCallbacks(it) }
        resyncRunnables.clear()
    }

    private fun clearSafeCeilings() {
        safeCeilingByStream.clear()
        safeCeilingUntilMs.clear()
    }

    private fun enforceAllStreams() {
        var changedAny = false
        if (enforceStream(AudioManager.STREAM_MUSIC)) {
            changedAny = true
        }
        if (prefs.lockRing && enforceStream(AudioManager.STREAM_RING)) {
            changedAny = true
        }
        if (prefs.lockAlarm && enforceStream(AudioManager.STREAM_ALARM)) {
            changedAny = true
        }
        if (changedAny) {
            updateNotification()
            notifyUiUpdated()
        }
    }

    private fun enforceStream(streamType: Int): Boolean {
        if (!VolumeHelper.canModifyStream(this, streamType)) return false

        val desiredStep = VolumeHelper.percentToStep(
            audioManager,
            streamType,
            prefs.targetMediaPercent
        )
        if (desiredStep <= 0) return false

        val now = SystemClock.elapsedRealtime()
        val ceilingUntil = safeCeilingUntilMs[streamType] ?: 0L
        val effectiveTarget = if (now < ceilingUntil) {
            minOf(desiredStep, safeCeilingByStream[streamType] ?: desiredStep)
        } else {
            desiredStep
        }

        val currentStep = audioManager.getStreamVolume(streamType)
        if (currentStep == effectiveTarget) return false

        val lastAttempt = lastAttemptMsByStream[streamType] ?: 0L
        if (currentStep > 0 && now - lastAttempt < MIN_RETRY_GAP_MS) {
            return false
        }
        lastAttemptMsByStream[streamType] = now

        ignoreSelfUntilMs = now + SELF_CHANGE_IGNORE_MS
        try {
            audioManager.setStreamVolume(streamType, effectiveTarget, 0)
        } catch (_: SecurityException) {
            return false
        }

        val afterStep = audioManager.getStreamVolume(streamType)

        // Proteção anti-loop caso o Android limite acima do volume seguro (~70-80% no P2)
        if (afterStep in 1 until desiredStep && afterStep <= effectiveTarget) {
            safeCeilingByStream[streamType] = afterStep
            safeCeilingUntilMs[streamType] = now + SAFE_CEILING_COOLDOWN_MS
        } else if (afterStep >= desiredStep) {
            safeCeilingByStream.remove(streamType)
            safeCeilingUntilMs.remove(streamType)
        }

        if (afterStep != currentStep) {
            prefs.incrementCorrectionCount()
            return true
        }
        return false
    }

    private fun notifyUiUpdated() {
        val intent = Intent(ACTION_STATE_UPDATED).setPackage(packageName)
        sendBroadcast(intent)
    }

    companion object {
        private const val NOTIFICATION_ID = 1001
        private const val WATCHDOG_MIN_DELAY_MS = 2_500L
        private const val WATCHDOG_MAX_DELAY_MS = 5_500L
        private const val SAFE_CEILING_COOLDOWN_MS = 20_000L
        private const val MIN_RETRY_GAP_MS = 120L
        private const val SELF_CHANGE_IGNORE_MS = 160L

        private const val ACTION_VOLUME_CHANGED = "android.media.VOLUME_CHANGED_ACTION"
        private const val ACTION_BT_A2DP_CONNECTION =
            "android.bluetooth.a2dp.profile.action.CONNECTION_STATE_CHANGED"
        private const val ACTION_BT_HEADSET_CONNECTION =
            "android.bluetooth.headset.profile.action.CONNECTION_STATE_CHANGED"

        const val ACTION_START_OR_SYNC = "com.volumeguard.anjodovolume.START_OR_SYNC"
        const val ACTION_TOGGLE_PAUSE = "com.volumeguard.anjodovolume.TOGGLE_PAUSE"
        const val ACTION_FORCE_ENFORCE = "com.volumeguard.anjodovolume.FORCE_ENFORCE"
        const val ACTION_STOP = "com.volumeguard.anjodovolume.STOP"
        const val ACTION_STATE_UPDATED = "com.volumeguard.anjodovolume.STATE_UPDATED"
    }
}
