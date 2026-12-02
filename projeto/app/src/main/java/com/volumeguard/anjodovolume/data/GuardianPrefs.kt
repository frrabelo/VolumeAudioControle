package com.volumeguard.anjodovolume.data

import android.content.Context
import android.content.SharedPreferences

/**
 * Persists user settings and runtime statistics for the volume guardian service.
 */
class GuardianPrefs(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var isEnabled: Boolean
        get() = prefs.getBoolean(KEY_ENABLED, false)
        set(value) = prefs.edit().putBoolean(KEY_ENABLED, value).apply()

    var isPaused: Boolean
        get() = prefs.getBoolean(KEY_PAUSED, false)
        set(value) = prefs.edit().putBoolean(KEY_PAUSED, value).apply()

    var targetMediaPercent: Int
        get() = prefs.getInt(KEY_TARGET_MEDIA_PERCENT, DEFAULT_MEDIA_PERCENT).coerceIn(1, 100)
        set(value) = prefs.edit().putInt(KEY_TARGET_MEDIA_PERCENT, value.coerceIn(1, 100)).apply()

    var randomWatchdogEnabled: Boolean
        get() = prefs.getBoolean(KEY_RANDOM_WATCHDOG, true)
        set(value) = prefs.edit().putBoolean(KEY_RANDOM_WATCHDOG, value).apply()

    var startOnBoot: Boolean
        get() = prefs.getBoolean(KEY_START_ON_BOOT, true)
        set(value) = prefs.edit().putBoolean(KEY_START_ON_BOOT, value).apply()

    var lockRing: Boolean
        get() = prefs.getBoolean(KEY_LOCK_RING, false)
        set(value) = prefs.edit().putBoolean(KEY_LOCK_RING, value).apply()

    var lockAlarm: Boolean
        get() = prefs.getBoolean(KEY_LOCK_ALARM, false)
        set(value) = prefs.edit().putBoolean(KEY_LOCK_ALARM, value).apply()

    var correctionCount: Long
        get() = prefs.getLong(KEY_CORRECTION_COUNT, 0L)
        set(value) = prefs.edit().putLong(KEY_CORRECTION_COUNT, value).apply()

    fun incrementCorrectionCount(): Long {
        val next = correctionCount + 1L
        prefs.edit()
            .putLong(KEY_CORRECTION_COUNT, next)
            .putLong(KEY_LAST_CORRECTION_TS, System.currentTimeMillis())
            .apply()
        return next
    }

    var lastCorrectionTimestamp: Long
        get() = prefs.getLong(KEY_LAST_CORRECTION_TS, 0L)
        private set(value) = prefs.edit().putLong(KEY_LAST_CORRECTION_TS, value).apply()

    companion object {
        private const val PREFS_NAME = "anjo_volume_prefs"
        private const val KEY_ENABLED = "guardian_enabled"
        private const val KEY_PAUSED = "guardian_paused"
        private const val KEY_TARGET_MEDIA_PERCENT = "target_media_percent"
        private const val KEY_RANDOM_WATCHDOG = "random_watchdog_enabled"
        private const val KEY_START_ON_BOOT = "start_on_boot"
        private const val KEY_LOCK_RING = "lock_ring"
        private const val KEY_LOCK_ALARM = "lock_alarm"
        private const val KEY_CORRECTION_COUNT = "correction_count"
        private const val KEY_LAST_CORRECTION_TS = "last_correction_ts"

        const val DEFAULT_MEDIA_PERCENT = 60
    }
}
