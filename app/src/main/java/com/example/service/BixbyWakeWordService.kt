package com.example.service

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.audio.ActivationChimePlayer
import com.example.audio.LocalWakeWordDetector
import com.example.audio.WakeWordEvent
import com.example.data.local.BixbyLanguage
import com.example.data.local.BixbyPreferencesRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class BixbyWakeWordService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var prefsRepository: BixbyPreferencesRepository
    private lateinit var wakeDetector: LocalWakeWordDetector
    private var currentLanguage: BixbyLanguage = BixbyLanguage.ENGLISH
    private var isCapturingCommandInBackground = false

    override fun onCreate() {
        super.onCreate()
        prefsRepository = BixbyPreferencesRepository(applicationContext)
        createNotificationChannel()
        wakeDetector = LocalWakeWordDetector(applicationContext) { event ->
            handleDetectorEvent(event)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopServiceCleanly(notifyBus = true)
                return START_NOT_STICKY
            }
            ACTION_PAUSE_STANDBY -> {
                wakeDetector.stop()
                return START_STICKY
            }
            ACTION_RESUME_STANDBY -> {
                serviceScope.launch {
                    val settings = prefsRepository.settingsFlow.first()
                    currentLanguage = settings.language
                    wakeDetector.updateOpenWakeWordConfig(settings.wakeThreshold, settings.vadGateEnabled)
                    if (settings.wakeWordEnabled && settings.backgroundServiceEnabled && !BixbyServiceBus.isUiInForeground.value) {
                        updateNotification(getString(R.string.notif_body_standby))
                        wakeDetector.startWakeStandby(currentLanguage)
                    }
                }
                return START_STICKY
            }
        }

        // Android 14+ requires RECORD_AUDIO permission BEFORE starting a microphone foreground service
        val hasMic = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasMic) {
            Log.e(TAG, "Cannot start microphone foreground service without RECORD_AUDIO permission")
            BixbyServiceBus.emit(ServiceBusEvent.ServiceError("Microphone permission is required for background wake-word listening."))
            stopSelf()
            return START_NOT_STICKY
        }

        val notification = buildNotification(getString(R.string.notif_body_standby))
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            BixbyServiceBus.setBackgroundServiceRunning(true)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start foreground microphone service", e)
            BixbyServiceBus.setBackgroundServiceRunning(false)
            BixbyServiceBus.emit(
                ServiceBusEvent.ServiceError(
                    "Android blocked background microphone service start: ${e.localizedMessage ?: "restricted"}"
                )
            )
            stopSelf()
            return START_NOT_STICKY
        }

        serviceScope.launch {
            val settings = prefsRepository.settingsFlow.first()
            currentLanguage = settings.language
            wakeDetector.updateOpenWakeWordConfig(settings.wakeThreshold, settings.vadGateEnabled)
            if (!BixbyServiceBus.isUiInForeground.value) {
                wakeDetector.startWakeStandby(currentLanguage)
            }
        }

        return START_STICKY
    }

    private fun handleDetectorEvent(event: WakeWordEvent) {
        when (event) {
            is WakeWordEvent.WakeDetected -> {
                ActivationChimePlayer.play()
                val trailing = event.trailingCommand
                if (BixbyServiceBus.isUiInForeground.value) {
                    BixbyServiceBus.emit(ServiceBusEvent.WakeWordTriggered(trailing, fromBackgroundService = true))
                } else if (!trailing.isNullOrBlank()) {
                    BixbyServiceBus.emit(ServiceBusEvent.CommandCapturedInService(trailing))
                    launchAssistantActivity(trailing)
                } else {
                    isCapturingCommandInBackground = true
                    updateNotification(getString(R.string.notif_body_command))
                    wakeDetector.startCommandCapture(currentLanguage)
                }
            }
            is WakeWordEvent.CommandRecognized -> {
                isCapturingCommandInBackground = false
                updateNotification(getString(R.string.notif_body_standby))
                BixbyServiceBus.emit(ServiceBusEvent.CommandCapturedInService(event.text))
                launchAssistantActivity(event.text)
            }
            is WakeWordEvent.Error -> {
                isCapturingCommandInBackground = false
                updateNotification(getString(R.string.notif_body_standby))
                if (event.isPermissionError) {
                    stopServiceCleanly(notifyBus = true)
                } else {
                    BixbyServiceBus.emit(ServiceBusEvent.ServiceError(event.message))
                    if (!BixbyServiceBus.isUiInForeground.value) {
                        wakeDetector.startWakeStandby(currentLanguage)
                    }
                }
            }
        }
    }

    private fun launchAssistantActivity(commandText: String) {
        val launchIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(EXTRA_PENDING_COMMAND, commandText)
        }
        runCatching { startActivity(launchIntent) }
            .onFailure { Log.w(TAG, "Background activity launch restricted by OS; command queued in bus", it) }
    }

    private fun stopServiceCleanly(notifyBus: Boolean) {
        wakeDetector.stop()
        BixbyServiceBus.setBackgroundServiceRunning(false)
        if (notifyBus) {
            serviceScope.launch {
                prefsRepository.setBackgroundServiceEnabled(false)
                BixbyServiceBus.emit(ServiceBusEvent.StoppedFromNotification)
            }
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(NotificationManager::class.java)
            val channel = NotificationChannel(
                getString(R.string.notif_channel_id),
                getString(R.string.notif_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.notif_channel_desc)
                setShowBadge(false)
            }
            manager.createNotificationChannel(channel)
        }
    }

    private fun updateNotification(body: String) {
        val manager = getSystemService(NotificationManager::class.java)
        manager.notify(NOTIFICATION_ID, buildNotification(body))
    }

    private fun buildNotification(body: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, BixbyWakeWordService::class.java).apply {
                action = ACTION_STOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, getString(R.string.notif_channel_id))
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(getString(R.string.notif_title))
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setContentIntent(openIntent)
            .addAction(
                android.R.drawable.ic_media_pause,
                getString(R.string.notif_action_stop),
                stopIntent
            )
            .build()
    }

    override fun onDestroy() {
        wakeDetector.stop()
        BixbyServiceBus.setBackgroundServiceRunning(false)
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val TAG = "BixbyWakeWordService"
        private const val NOTIFICATION_ID = 7101
        const val ACTION_START = "com.example.bixby.ACTION_START_WAKE_SERVICE"
        const val ACTION_STOP = "com.example.bixby.ACTION_STOP_WAKE_SERVICE"
        const val ACTION_PAUSE_STANDBY = "com.example.bixby.ACTION_PAUSE_STANDBY"
        const val ACTION_RESUME_STANDBY = "com.example.bixby.ACTION_RESUME_STANDBY"
        const val EXTRA_PENDING_COMMAND = "extra_pending_command"

        fun start(context: Context) {
            val intent = Intent(context, BixbyWakeWordService::class.java).apply {
                action = ACTION_START
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, BixbyWakeWordService::class.java).apply {
                action = ACTION_STOP
            }
            runCatching { context.startService(intent) }
            runCatching { context.stopService(Intent(context, BixbyWakeWordService::class.java)) }
        }

        fun pauseStandby(context: Context) {
            if (!BixbyServiceBus.isBackgroundServiceRunning.value) return
            val intent = Intent(context, BixbyWakeWordService::class.java).apply {
                action = ACTION_PAUSE_STANDBY
            }
            runCatching { context.startService(intent) }
        }

        fun resumeStandby(context: Context) {
            if (!BixbyServiceBus.isBackgroundServiceRunning.value) return
            val intent = Intent(context, BixbyWakeWordService::class.java).apply {
                action = ACTION_RESUME_STANDBY
            }
            runCatching { context.startService(intent) }
        }
    }
}
