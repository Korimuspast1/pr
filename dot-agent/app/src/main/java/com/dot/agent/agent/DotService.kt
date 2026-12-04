package com.dot.agent.agent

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
import com.dot.agent.MainActivity
import com.dot.agent.R
import com.dot.agent.data.AgentPhase
import com.dot.agent.data.AgentRunState
import com.dot.agent.data.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * The one foreground service that keeps everything alive: the floating bubble,
 * the agent loop and the notification with the stop button.
 *
 * OxygenOS and One UI kill background processes aggressively, so the service
 * (a) runs in the foreground with a visible notification and (b) asks the user
 * to exempt the app from battery optimisation.
 */
class DotService : Service(), AgentHost {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var bubble: BubbleController? = null
    private var taskJob: Job? = null
    private var speaker: Speaker? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
        startAsForeground(R.string.notif_running, null)
        DotRuntime.bind(this)

        val controller = BubbleController(this, scope)
        bubble = controller
        controller.observeRun()
        speaker = Speaker(this).apply { init(SettingsRepository.state.value.settings.speechLocale) }

        scope.launch {
            DotRuntime.run.collectLatest { state -> renderNotification(state) }
        }

        val settings = SettingsRepository.state.value.settings
        if (settings.showBubble) controller.show()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopEverything()
                return START_NOT_STICKY
            }

            ACTION_SHOW_BUBBLE -> bubble?.show()
            ACTION_HIDE_BUBBLE -> bubble?.hide()
            ACTION_SUBMIT -> intent.getStringExtra(EXTRA_TASK)?.takeIf { it.isNotBlank() }?.let { submit(it) }
        }
        // Recreate us after the system reaps us (best effort on OEM ROMs).
        return START_STICKY
    }

    override fun onDestroy() {
        taskJob?.cancel()
        DotRuntime.unbind(this)
        bubble?.hide()
        speaker?.shutdown()
        scope.cancel()
        super.onDestroy()
    }

    // ------------------------------- AgentHost -------------------------------

    override fun submit(task: String) {
        val state = SettingsRepository.state.value
        val provider = state.activeProvider
        val model = state.activeModel
        if (provider == null || model.isNullOrBlank()) {
            DotRuntime.setRun(
                AgentRunState(
                    task = task,
                    phase = AgentPhase.FAILED,
                    error = "Нет провайдера или модели. Открой Dot → Настройки → добавь провайдера.",
                ),
            )
            return
        }
        if (!DotAccessibilityService.isConnected) {
            DotRuntime.setRun(
                AgentRunState(
                    task = task,
                    phase = AgentPhase.FAILED,
                    error = "Включи Dot в «Специальных возможностях» — без этого он не сможет нажимать кнопки.",
                ),
            )
            return
        }

        taskJob?.cancel()
        val engine = AgentEngine(
            context = applicationContext,
            provider = provider,
            model = model,
            settings = state.settings,
        )
        taskJob = scope.launch {
            val result = engine.run(task) { snapshot -> DotRuntime.setRun(snapshot) }
            if (SettingsRepository.state.value.settings.speakReplies && result.answer.isNotBlank()) {
                speaker?.speak(result.answer)
            }
            startAsForeground(
                if (result.phase == AgentPhase.DONE) R.string.notif_task_done else R.string.notif_running,
                result.answer.ifBlank { result.error },
            )
        }
    }

    override fun cancelTask() {
        taskJob?.cancel()
        DotRuntime.setRun(DotRuntime.run.value.copy(phase = AgentPhase.CANCELLED))
    }

    override fun showBubble(show: Boolean) {
        if (show) bubble?.show() else bubble?.hide()
    }

    override fun speak(text: String) {
        speaker?.speak(text)
    }

    // ----------------------------- notification -----------------------------

    private fun createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notif_channel_agent),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = getString(R.string.notif_channel_agent_desc)
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    private fun renderNotification(state: AgentRunState) {
        val title = when (state.phase) {
            AgentPhase.THINKING -> "Думаю…"
            AgentPhase.ACTING -> state.steps.lastOrNull()?.title ?: "Действую…"
            AgentPhase.OBSERVING -> "Смотрю на экран…"
            AgentPhase.DONE -> "Готово"
            AgentPhase.FAILED -> "Не получилось"
            AgentPhase.CANCELLED -> "Остановлено"
            AgentPhase.IDLE -> getString(R.string.notif_running)
        }
        startAsForeground(
            if (state.phase == AgentPhase.DONE) R.string.notif_task_done else R.string.notif_running,
            if (state.task.isBlank()) null else "${state.task}\n$title",
        )
    }

    private fun startAsForeground(titleRes: Int, detail: String?) {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, DotService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val bubbleIntent = PendingIntent.getService(
            this,
            2,
            Intent(this, DotService::class.java).setAction(ACTION_SHOW_BUBBLE),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(titleRes))
            .setContentText(detail?.take(120) ?: state_line(DotRuntime.run.value))
            .setOngoing(true)
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .setColor(getColor(R.color.dot_gemini_blue))
            .setContentIntent(openIntent)
            .addAction(0, getString(R.string.notif_show_bubble), bubbleIntent)
            .addAction(0, getString(R.string.notif_stop), stopIntent)
            .setPriority(NotificationCompat.PRIORITY_LOW)

        val notification: Notification = builder.build()
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        }
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIFICATION_ID, notification, type)
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        }
        manager.notify(NOTIFICATION_ID, notification)
    }

    private fun state_line(state: AgentRunState): String = when (state.phase) {
        AgentPhase.IDLE -> "Кружок на экране, задача не поставлена"
        else -> state.task.ifBlank { "Агент запущен" }
    }

    private fun stopEverything() {
        taskJob?.cancel()
        bubble?.hide()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    companion object {
        const val CHANNEL_ID = "dot_agent"
        const val NOTIFICATION_ID = 42

        const val ACTION_STOP = "com.dot.agent.action.STOP"
        const val ACTION_SHOW_BUBBLE = "com.dot.agent.action.SHOW_BUBBLE"
        const val ACTION_HIDE_BUBBLE = "com.dot.agent.action.HIDE_BUBBLE"
        const val ACTION_SUBMIT = "com.dot.agent.action.SUBMIT"
        const val EXTRA_TASK = "task"

        fun start(context: Context, action: String = ACTION_SHOW_BUBBLE, task: String? = null) {
            val intent = Intent(context, DotService::class.java).setAction(action)
            if (task != null) intent.putExtra(EXTRA_TASK, task)
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            }
        }
    }
}