package com.dotsagent.ai.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.dotsagent.ai.DotsApplication
import com.dotsagent.ai.MainActivity
import com.dotsagent.ai.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class AgentForegroundService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    companion object {
        private const val CHANNEL_ID = "dots_agent_channel_2026"
        private const val NOTIFICATION_ID = 202601

        const val ACTION_START_OR_UPDATE = "com.dotsagent.ai.START_OR_UPDATE"
        const val ACTION_STOP_AGENT = "com.dotsagent.ai.STOP_AGENT"
        const val ACTION_EXPAND_OVERLAY = "com.dotsagent.ai.EXPAND_OVERLAY"
        const val ACTION_HIDE_BUBBLE = "com.dotsagent.ai.HIDE_BUBBLE"
        const val EXTRA_STATUS = "extra_status"

        fun startOrUpdate(context: Context, statusText: String) {
            val intent = Intent(context, AgentForegroundService::class.java).apply {
                action = ACTION_START_OR_UPDATE
                putExtra(EXTRA_STATUS, statusText)
            }
            runCatching {
                ContextCompat.startForegroundService(context, intent)
            }
        }

        fun updateIdleOrStop(context: Context) {
            val app = context.applicationContext as? DotsApplication ?: return
            val bubbleOn = app.settingsRepository.settings.value.floatingBubbleEnabled
            if (bubbleOn) {
                startOrUpdate(context, "Плавающий кружок активен на экране")
            } else {
                runCatching {
                    context.stopService(Intent(context, AgentForegroundService::class.java))
                }
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val app = applicationContext as DotsApplication
        when (intent?.action) {
            ACTION_STOP_AGENT -> {
                app.agentController.stopTask("Остановлено из шторки уведомлений")
                val bubbleOn = app.settingsRepository.settings.value.floatingBubbleEnabled
                if (!bubbleOn) {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                    return START_NOT_STICKY
                }
                promoteForeground("Плавающий кружок активен на экране", isBusy = false)
            }

            ACTION_EXPAND_OVERLAY -> {
                promoteForeground("Ожидание поручения…", isBusy = app.agentController.uiState.value.runState.isBusy)
                app.overlayController.showBubble(expandImmediately = true)
            }

            ACTION_HIDE_BUBBLE -> {
                app.agentController.stopTask("Остановлено")
                app.overlayController.hideBubble()
                serviceScope.launch {
                    app.settingsRepository.updateSettings { it.copy(floatingBubbleEnabled = false) }
                }
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }

            else -> {
                val text = intent?.getStringExtra(EXTRA_STATUS)
                    ?: "Фоновый ИИ-помощник готов"
                val busy = app.agentController.uiState.value.runState.isBusy
                promoteForeground(text, isBusy = busy)
                if (app.settingsRepository.settings.value.floatingBubbleEnabled) {
                    app.overlayController.showBubble(expandImmediately = false)
                }
            }
        }
        return START_STICKY
    }

    private fun promoteForeground(statusText: String, isBusy: Boolean) {
        val notification = buildNotification(statusText, isBusy)
        val fgType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else {
            0
        }
        runCatching {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, fgType)
        }
    }

    private fun ensureChannel() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Dots AI — Фоновый агент",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Статус выполнения поручений и плавающего кружка Dots AI"
                setShowBadge(false)
            }
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(statusText: String, isBusy: Boolean): Notification {
        val openAppPending = PendingIntent.getActivity(
            this,
            1,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopPending = PendingIntent.getService(
            this,
            2,
            Intent(this, AgentForegroundService::class.java).apply { action = ACTION_STOP_AGENT },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val expandPending = PendingIntent.getService(
            this,
            3,
            Intent(this, AgentForegroundService::class.java).apply { action = ACTION_EXPAND_OVERLAY },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val hidePending = PendingIntent.getService(
            this,
            4,
            Intent(this, AgentForegroundService::class.java).apply { action = ACTION_HIDE_BUBBLE },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_sparkle)
            .setContentTitle("Dots AI")
            .setContentText(statusText)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openAppPending)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)

        if (isBusy) {
            builder.addAction(0, "■ Стоп", stopPending)
        } else {
            builder.addAction(0, "✦ Спросить", expandPending)
        }
        builder.addAction(0, "Выкл кружок", hidePending)

        return builder.build()
    }
}
