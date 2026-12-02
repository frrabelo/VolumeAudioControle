package com.volumeguard.anjodovolume.ui

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.slider.Slider
import com.volumeguard.anjodovolume.R
import com.volumeguard.anjodovolume.audio.VolumeHelper
import com.volumeguard.anjodovolume.data.GuardianPrefs
import com.volumeguard.anjodovolume.databinding.ActivityMainBinding
import com.volumeguard.anjodovolume.service.VolumeGuardianService

/**
 * Main configuration screen for Anjo do Volume, providing live volume status,
 * target lock controls, and a multi-Android permission checklist.
 */
class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var prefs: GuardianPrefs
    private lateinit var audioManager: AudioManager

    private var isUpdatingUi = false
    private var isReceiverRegistered = false

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        refreshPermissionsStatus()
        if (!granted) {
            Toast.makeText(
                this,
                "Sem permissão de notificação o Android pode ocultar o aviso do serviço.",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private val uiUpdateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            refreshStatusAndVolume()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        prefs = GuardianPrefs(this)
        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager

        setupControls()
        setupPermissionButtons()
        populateManufacturerHint()
        loadPrefsIntoUi()
    }

    override fun onStart() {
        super.onStart()
        if (!isReceiverRegistered) {
            val filter = IntentFilter().apply {
                addAction(VolumeGuardianService.ACTION_STATE_UPDATED)
                addAction("android.media.VOLUME_CHANGED_ACTION")
            }
            ContextCompat.registerReceiver(
                this,
                uiUpdateReceiver,
                filter,
                ContextCompat.RECEIVER_EXPORTED
            )
            isReceiverRegistered = true
        }
    }

    override fun onResume() {
        super.onResume()
        loadPrefsIntoUi()
        refreshStatusAndVolume()
        refreshPermissionsStatus()
    }

    override fun onStop() {
        if (isReceiverRegistered) {
            try {
                unregisterReceiver(uiUpdateReceiver)
            } catch (_: Exception) {
            }
            isReceiverRegistered = false
        }
        super.onStop()
    }

    private fun setupControls() {
        binding.switchGuardianEnabled.setOnCheckedChangeListener { _, isChecked ->
            if (isUpdatingUi) return@setOnCheckedChangeListener
            if (isChecked) {
                enableGuardianService()
            } else {
                disableGuardianService()
            }
            refreshStatusAndVolume()
        }

        binding.btnPauseResume.setOnClickListener {
            if (!prefs.isEnabled) return@setOnClickListener
            val intent = Intent(this, VolumeGuardianService::class.java).apply {
                action = VolumeGuardianService.ACTION_TOGGLE_PAUSE
            }
            ContextCompat.startForegroundService(this, intent)
        }

        binding.btnTestRestore.setOnClickListener {
            val targetStep = VolumeHelper.percentToStep(
                audioManager,
                AudioManager.STREAM_MUSIC,
                prefs.targetMediaPercent
            )
            try {
                audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, targetStep, 0)
            } catch (_: SecurityException) {
            }
            if (prefs.isEnabled) {
                val intent = Intent(this, VolumeGuardianService::class.java).apply {
                    action = VolumeGuardianService.ACTION_FORCE_ENFORCE
                }
                ContextCompat.startForegroundService(this, intent)
            }
            refreshStatusAndVolume()
            Toast.makeText(this, "Volume ajustado para ${prefs.targetMediaPercent}%", Toast.LENGTH_SHORT).show()
        }

        binding.sliderMediaVolume.addOnChangeListener { _, value, fromUser ->
            val percent = value.toInt().coerceIn(1, 100)
            updateTargetLabels(percent)
            if (fromUser) {
                prefs.targetMediaPercent = percent
            }
        }

        binding.sliderMediaVolume.addOnSliderTouchListener(object : Slider.OnSliderTouchListener {
            override fun onStartTrackingTouch(slider: Slider) = Unit

            override fun onStopTrackingTouch(slider: Slider) {
                val percent = slider.value.toInt().coerceIn(1, 100)
                applyNewTargetPercent(percent)
            }
        })

        binding.chip30.setOnClickListener { applyNewTargetPercent(30) }
        binding.chip50.setOnClickListener { applyNewTargetPercent(50) }
        binding.chip70.setOnClickListener { applyNewTargetPercent(70) }
        binding.chip85.setOnClickListener { applyNewTargetPercent(85) }

        binding.switchRandomWatchdog.setOnCheckedChangeListener { _, isChecked ->
            if (isUpdatingUi) return@setOnCheckedChangeListener
            prefs.randomWatchdogEnabled = isChecked
            syncServiceIfEnabled()
        }

        binding.switchStartOnBoot.setOnCheckedChangeListener { _, isChecked ->
            if (isUpdatingUi) return@setOnCheckedChangeListener
            prefs.startOnBoot = isChecked
        }

        binding.switchLockRing.setOnCheckedChangeListener { _, isChecked ->
            if (isUpdatingUi) return@setOnCheckedChangeListener
            if (isChecked && !VolumeHelper.canModifyStream(this, AudioManager.STREAM_RING)) {
                Toast.makeText(
                    this,
                    "Conceda acesso ao 'Não Perturbe' abaixo para travar o volume de Toque.",
                    Toast.LENGTH_LONG
                ).show()
            }
            prefs.lockRing = isChecked
            syncServiceIfEnabled()
        }

        binding.switchLockAlarm.setOnCheckedChangeListener { _, isChecked ->
            if (isUpdatingUi) return@setOnCheckedChangeListener
            prefs.lockAlarm = isChecked
            syncServiceIfEnabled()
        }
    }

    private fun setupPermissionButtons() {
        binding.btnPermNotification.setOnClickListener {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val granted = ContextCompat.checkSelfPermission(
                    this,
                    Manifest.permission.POST_NOTIFICATIONS
                ) == PackageManager.PERMISSION_GRANTED
                if (!granted) {
                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    openAppNotificationSettings()
                }
            } else {
                openAppNotificationSettings()
            }
        }

        binding.btnPermBattery.setOnClickListener {
            requestIgnoreBatteryOptimizations()
        }

        binding.btnPermDnd.setOnClickListener {
            try {
                startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
            } catch (_: Exception) {
                openAppDetailsSettings()
            }
        }

        binding.btnOpenAppSettings.setOnClickListener {
            openAppDetailsSettings()
        }
    }

    private fun applyNewTargetPercent(percent: Int) {
        val clamped = percent.coerceIn(1, 100)
        prefs.targetMediaPercent = clamped

        isUpdatingUi = true
        binding.sliderMediaVolume.value = clamped.toFloat()
        isUpdatingUi = false
        updateTargetLabels(clamped)

        if (prefs.isEnabled && !prefs.isPaused) {
            val intent = Intent(this, VolumeGuardianService::class.java).apply {
                action = VolumeGuardianService.ACTION_FORCE_ENFORCE
            }
            ContextCompat.startForegroundService(this, intent)
        }
        refreshStatusAndVolume()
    }

    private fun enableGuardianService() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }

        prefs.isEnabled = true
        prefs.isPaused = false
        val intent = Intent(this, VolumeGuardianService::class.java).apply {
            action = VolumeGuardianService.ACTION_START_OR_SYNC
        }
        ContextCompat.startForegroundService(this, intent)
    }

    private fun disableGuardianService() {
        prefs.isEnabled = false
        prefs.isPaused = false
        stopService(Intent(this, VolumeGuardianService::class.java))
    }

    private fun syncServiceIfEnabled() {
        if (!prefs.isEnabled) return
        val intent = Intent(this, VolumeGuardianService::class.java).apply {
            action = VolumeGuardianService.ACTION_START_OR_SYNC
        }
        ContextCompat.startForegroundService(this, intent)
    }

    private fun loadPrefsIntoUi() {
        isUpdatingUi = true
        binding.switchGuardianEnabled.isChecked = prefs.isEnabled
        binding.sliderMediaVolume.value = prefs.targetMediaPercent.toFloat()
        binding.switchRandomWatchdog.isChecked = prefs.randomWatchdogEnabled
        binding.switchStartOnBoot.isChecked = prefs.startOnBoot
        binding.switchLockRing.isChecked = prefs.lockRing
        binding.switchLockAlarm.isChecked = prefs.lockAlarm
        isUpdatingUi = false

        updateTargetLabels(prefs.targetMediaPercent)
    }

    private fun updateTargetLabels(percent: Int) {
        binding.tvTargetPercent.text = "$percent%"
        val step = VolumeHelper.percentToStep(audioManager, AudioManager.STREAM_MUSIC, percent)
        val maxStep = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        binding.tvTargetSteps.text = "Nível no sistema: $step de $maxStep"
    }

    private fun refreshStatusAndVolume() {
        val enabled = prefs.isEnabled
        val paused = prefs.isPaused

        when {
            !enabled -> {
                binding.tvGuardianStatus.text = "Status: Desativado"
                binding.tvGuardianStatus.setTextColor(ContextCompat.getColor(this, R.color.status_off))
                binding.btnPauseResume.isEnabled = false
                binding.btnPauseResume.text = "Pausar"
            }
            paused -> {
                binding.tvGuardianStatus.text = "Status: Pausado (volume livre)"
                binding.tvGuardianStatus.setTextColor(ContextCompat.getColor(this, R.color.status_warn))
                binding.btnPauseResume.isEnabled = true
                binding.btnPauseResume.text = "Retomar"
            }
            else -> {
                binding.tvGuardianStatus.text = "Status: Protegendo em ${prefs.targetMediaPercent}%"
                binding.tvGuardianStatus.setTextColor(ContextCompat.getColor(this, R.color.status_ok))
                binding.btnPauseResume.isEnabled = true
                binding.btnPauseResume.text = "Pausar"
            }
        }

        val currentStep = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
        val maxStep = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val currentPercent = VolumeHelper.stepToPercent(audioManager, AudioManager.STREAM_MUSIC, currentStep)
        binding.tvLiveVolumeInfo.text = "Volume atual de mídia: $currentPercent% ($currentStep / $maxStep)"
        binding.tvAudioOutputInfo.text = "Saída de áudio: ${VolumeHelper.describeAudioOutput(audioManager)}"
        binding.tvCorrectionStats.text = "Correções aplicadas: ${prefs.correctionCount}"
    }

    private fun refreshPermissionsStatus() {
        // 1. Notificações
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            binding.tvPermNotificationStatus.text = if (granted) "Permitido" else "Pendente (recomendado)"
            binding.tvPermNotificationStatus.setTextColor(
                ContextCompat.getColor(this, if (granted) R.color.status_ok else R.color.status_warn)
            )
            binding.btnPermNotification.text = if (granted) "Ajustar" else "Permitir"
        } else {
            binding.tvPermNotificationStatus.text = "Permitido (automático no Android < 13)"
            binding.tvPermNotificationStatus.setTextColor(ContextCompat.getColor(this, R.color.status_ok))
            binding.btnPermNotification.text = "Canal"
        }

        // 2. Otimização de Bateria
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        val ignoringBattery = pm.isIgnoringBatteryOptimizations(packageName)
        binding.tvPermBatteryStatus.text = if (ignoringBattery) {
            "Sem restrições (ideal)"
        } else {
            "Otimizado pelo sistema (pode encerrar)"
        }
        binding.tvPermBatteryStatus.setTextColor(
            ContextCompat.getColor(this, if (ignoringBattery) R.color.status_ok else R.color.status_warn)
        )
        binding.btnPermBattery.text = if (ignoringBattery) "OK" else "Liberar"

        // 3. Acesso ao Não Perturbe
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val dndGranted = nm.isNotificationPolicyAccessGranted
        binding.tvPermDndStatus.text = if (dndGranted) {
            "Concedido"
        } else {
            "Não concedido (opcional p/ Mídia; obrigatório p/ Toque)"
        }
        binding.tvPermDndStatus.setTextColor(
            ContextCompat.getColor(this, if (dndGranted) R.color.status_ok else R.color.status_off)
        )
        binding.btnPermDnd.text = if (dndGranted) "OK" else "Permitir"
    }

    @SuppressLint("BatteryLife")
    private fun requestIgnoreBatteryOptimizations() {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        if (pm.isIgnoringBatteryOptimizations(packageName)) {
            openBatteryOptimizationList()
            return
        }
        try {
            val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                data = Uri.parse("package:$packageName")
            }
            startActivity(intent)
        } catch (_: Exception) {
            openBatteryOptimizationList()
        }
    }

    private fun openBatteryOptimizationList() {
        try {
            startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        } catch (_: Exception) {
            openAppDetailsSettings()
        }
    }

    private fun openAppNotificationSettings() {
        try {
            val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
            }
            startActivity(intent)
        } catch (_: Exception) {
            openAppDetailsSettings()
        }
    }

    private fun openAppDetailsSettings() {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", packageName, null)
        }
        startActivity(intent)
    }

    private fun populateManufacturerHint() {
        val manufacturer = Build.MANUFACTURER.lowercase()
        val extraHint = when {
            manufacturer.contains("xiaomi") || manufacturer.contains("redmi") || manufacturer.contains("poco") ->
                "Aparelho Xiaomi/Redmi/Poco detectado: abra as configurações do app abaixo e ative 'Início automático' e Bateria 'Sem restrições' para funcionar no boot."
            manufacturer.contains("realme") || manufacturer.contains("oppo") || manufacturer.contains("oneplus") ->
                "Aparelho Oppo/Realme/OnePlus detectado: abra as configurações do app abaixo e ative 'Permitir atividade em segundo plano' e 'Início automático'."
            manufacturer.contains("samsung") ->
                "Aparelho Samsung detectado: em Bateria, escolha 'Não restrito' para que a OneUI não coloque o app em suspensão."
            else ->
                "Dica: para o app iniciar sempre no boot e ocultar o ícone da barra (se desejar), abra as configurações do app abaixo (Notificações > Proteção de Volume)."
        }
        binding.tvManufacturerHint.text = extraHint
    }
}
