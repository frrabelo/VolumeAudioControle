package com.volumeguard.anjodovolume.audio

import android.app.NotificationManager
import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import kotlin.math.roundToInt

/**
 * Shared helpers for translating percentage targets to Android stream steps and inspecting audio routes.
 */
object VolumeHelper {

    fun percentToStep(audioManager: AudioManager, streamType: Int, percent: Int): Int {
        val maxStep = audioManager.getStreamMaxVolume(streamType)
        if (maxStep <= 0) return 0

        val minStep = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            audioManager.getStreamMinVolume(streamType)
        } else {
            0
        }

        val clampedPercent = percent.coerceIn(1, 100)
        val rawStep = ((clampedPercent / 100f) * maxStep).roundToInt()
        val floorStep = maxOf(1, minStep)
        return rawStep.coerceIn(floorStep, maxStep)
    }

    fun stepToPercent(audioManager: AudioManager, streamType: Int, step: Int): Int {
        val maxStep = audioManager.getStreamMaxVolume(streamType)
        if (maxStep <= 0) return 0
        return ((step.toFloat() / maxStep.toFloat()) * 100f).roundToInt().coerceIn(0, 100)
    }

    fun canModifyStream(context: Context, streamType: Int): Boolean {
        if (streamType == AudioManager.STREAM_RING || streamType == AudioManager.STREAM_NOTIFICATION) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            return nm.isNotificationPolicyAccessGranted
        }
        return true
    }

    fun describeAudioOutput(audioManager: AudioManager): String {
        val outputs = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)

        val btDevice = outputs.firstOrNull {
            it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                    (it.type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                        it.type == AudioDeviceInfo.TYPE_BLE_SPEAKER))
        }
        if (btDevice != null) {
            val name = btDevice.productName?.toString()?.takeIf { it.isNotBlank() }
            return if (name != null) "Bluetooth ($name)" else "Fone Bluetooth"
        }

        val usbDevice = outputs.firstOrNull {
            it.type == AudioDeviceInfo.TYPE_USB_HEADSET ||
                it.type == AudioDeviceInfo.TYPE_USB_DEVICE ||
                it.type == AudioDeviceInfo.TYPE_USB_ACCESSORY
        }
        if (usbDevice != null) {
            return "Fone USB-C"
        }

        val wiredDevice = outputs.firstOrNull {
            it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES
        }
        if (wiredDevice != null) {
            return "Fone com fio (P2)"
        }

        return "Alto-falante do aparelho"
    }
}
