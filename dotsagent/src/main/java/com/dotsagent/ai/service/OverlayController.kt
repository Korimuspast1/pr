package com.dotsagent.ai.service

import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dotsagent.ai.MainActivity
import com.dotsagent.ai.agent.AgentController
import com.dotsagent.ai.data.SettingsRepository
import com.dotsagent.ai.model.AgentRunState
import com.dotsagent.ai.ui.components.Gemini2026ComposerPill
import com.dotsagent.ai.ui.components.GeminiSparkleLogo
import com.dotsagent.ai.ui.theme.Gemini2026Colors
import com.dotsagent.ai.ui.theme.Gemini2026Theme
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.roundToInt

enum class OverlayDisplayMode {
    ORB,
    EXPANDED_COMPOSER,
    WORKING_PILL,
}

class OverlayController(
    private val appContext: Context,
    private val repository: SettingsRepository,
    private val agentController: AgentController,
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val windowManager = appContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager

    private var composeView: ComposeView? = null
    private var composeHost: OverlayComposeHost? = null
    private var layoutParams: WindowManager.LayoutParams? = null

    private var orbX: Int = 24
    private var orbY: Int = 360
    private var isCloaked: Boolean = false
    private var isMainAppInForeground: Boolean = false

    private val _isShowing = MutableStateFlow(false)
    val isShowing: StateFlow<Boolean> = _isShowing.asStateFlow()

    private val _mode = MutableStateFlow(OverlayDisplayMode.ORB)
    val mode: StateFlow<OverlayDisplayMode> = _mode.asStateFlow()

    init {
        agentController.onCloakOverlay = { cloak ->
            setCloakedForCapture(cloak)
        }
        agentController.onCollapseOverlayForExecution = {
            mainHandler.post {
                if (_isShowing.value) {
                    switchMode(OverlayDisplayMode.WORKING_PILL)
                }
            }
        }
    }

    fun showBubble(expandImmediately: Boolean = false) {
        mainHandler.post {
            if (!Settings.canDrawOverlays(appContext)) return@post

            if (composeView != null) {
                if (expandImmediately) {
                    switchMode(OverlayDisplayMode.EXPANDED_COMPOSER)
                }
                return@post
            }

            val dm = appContext.resources.displayMetrics
            orbX = (dm.widthPixels - (72 * dm.density).roundToInt()).coerceAtLeast(16)
            orbY = (dm.heightPixels * 0.38f).roundToInt()

            val initialMode = if (expandImmediately) {
                OverlayDisplayMode.EXPANDED_COMPOSER
            } else if (agentController.uiState.value.runState.isBusy) {
                OverlayDisplayMode.WORKING_PILL
            } else {
                OverlayDisplayMode.ORB
            }
            _mode.value = initialMode

            val host = OverlayComposeHost().also { it.onCreate() }
            val params = createParamsForMode(initialMode)

            val view = ComposeView(appContext).apply {
                host.attachToView(this)
                visibility = if (isMainAppInForeground) View.GONE else View.VISIBLE
                setContent {
                    Gemini2026Theme {
                        FloatingOverlayRoot()
                    }
                }
            }

            runCatching {
                windowManager.addView(view, params)
                composeHost = host
                composeView = view
                layoutParams = params
                _isShowing.value = true
            }
        }
    }

    fun hideBubble() {
        mainHandler.post {
            val view = composeView ?: return@post
            runCatching { windowManager.removeViewImmediate(view) }
            composeHost?.onDestroy()
            composeHost = null
            composeView = null
            layoutParams = null
            _isShowing.value = false
        }
    }

    fun setMainAppForeground(inForeground: Boolean) {
        mainHandler.post {
            isMainAppInForeground = inForeground
            val view = composeView ?: return@post
            view.visibility = if (inForeground) View.GONE else View.VISIBLE
        }
    }

    fun switchMode(targetMode: OverlayDisplayMode) {
        mainHandler.post {
            _mode.value = targetMode
            val view = composeView ?: return@post
            val updated = createParamsForMode(targetMode)
            layoutParams = updated
            if (!isCloaked) {
                runCatching { windowManager.updateViewLayout(view, updated) }
            }
        }
    }

    private fun setCloakedForCapture(cloak: Boolean) {
        mainHandler.post {
            isCloaked = cloak
            val view = composeView ?: return@post
            val lp = layoutParams ?: return@post
            if (cloak) {
                view.alpha = 0f
                val cloakedLp = WindowManager.LayoutParams().apply {
                    copyFrom(lp)
                    flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                        WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                }
                runCatching { windowManager.updateViewLayout(view, cloakedLp) }
            } else {
                view.alpha = 1f
                runCatching { windowManager.updateViewLayout(view, lp) }
            }
        }
    }

    private fun createParamsForMode(targetMode: OverlayDisplayMode): WindowManager.LayoutParams {
        return when (targetMode) {
            OverlayDisplayMode.ORB -> WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = orbX
                y = orbY
            }

            OverlayDisplayMode.WORKING_PILL -> WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                x = 0
                y = (48 * appContext.resources.displayMetrics.density).roundToInt()
            }

            OverlayDisplayMode.EXPANDED_COMPOSER -> WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.BOTTOM
                softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
            }
        }
    }

    private fun moveOrbBy(dx: Float, dy: Float) {
        val view = composeView ?: return
        val lp = layoutParams ?: return
        if (_mode.value != OverlayDisplayMode.ORB) return
        val dm = appContext.resources.displayMetrics
        orbX = (orbX + dx.roundToInt()).coerceIn(6, (dm.widthPixels - (64 * dm.density).roundToInt()).coerceAtLeast(6))
        orbY = (orbY + dy.roundToInt()).coerceIn(48, (dm.heightPixels - (96 * dm.density).roundToInt()).coerceAtLeast(48))
        lp.x = orbX
        lp.y = orbY
        if (!isCloaked) {
            runCatching { windowManager.updateViewLayout(view, lp) }
        }
    }

    private fun snapOrbToNearestEdge() {
        val view = composeView ?: return
        val lp = layoutParams ?: return
        if (_mode.value != OverlayDisplayMode.ORB) return
        val dm = appContext.resources.displayMetrics
        val mid = dm.widthPixels / 2
        orbX = if (orbX + (30 * dm.density) < mid) {
            12
        } else {
            (dm.widthPixels - (68 * dm.density).roundToInt()).coerceAtLeast(12)
        }
        lp.x = orbX
        if (!isCloaked) {
            runCatching { windowManager.updateViewLayout(view, lp) }
        }
    }

    @OptIn(ExperimentalLayoutApi::class)
    @Composable
    private fun FloatingOverlayRoot() {
        val currentMode by mode.collectAsState()
        val agentUi by agentController.uiState.collectAsState()
        val providers by repository.providers.collectAsState()
        val settings by repository.settings.collectAsState()
        val isListening by agentController.voiceController.isListening.collectAsState()
        val partialSpeech by agentController.voiceController.partialText.collectAsState()
        val voiceErr by agentController.voiceController.voiceError.collectAsState()

        val activeProvider = remember(providers, settings.activeProviderId) {
            providers.firstOrNull { it.id == settings.activeProviderId } ?: providers.firstOrNull()
        }

        var draftText by remember { mutableStateOf("") }

        LaunchedEffect(partialSpeech) {
            if (partialSpeech.isNotBlank()) {
                draftText = partialSpeech
            }
        }

        // Auto-pop to WORKING_PILL or PAUSED prompt when state changes
        LaunchedEffect(agentUi.runState) {
            if (agentUi.runState == AgentRunState.PAUSED_FOR_USER) {
                switchMode(OverlayDisplayMode.EXPANDED_COMPOSER)
            } else if (!agentUi.runState.isBusy && currentMode == OverlayDisplayMode.WORKING_PILL) {
                // Keep result visible briefly, then user can tap or it stays compact
            }
        }

        when (currentMode) {
            OverlayDisplayMode.ORB -> {
                FloatingSparkleOrb(
                    runState = agentUi.runState,
                    onTap = {
                        if (agentUi.runState.isBusy) {
                            switchMode(OverlayDisplayMode.WORKING_PILL)
                        } else {
                            switchMode(OverlayDisplayMode.EXPANDED_COMPOSER)
                        }
                    },
                    onDrag = { dx, dy -> moveOrbBy(dx, dy) },
                    onDragEnd = { snapOrbToNearestEdge() }
                )
            }

            OverlayDisplayMode.WORKING_PILL -> {
                FloatingWorkingPill(
                    statusLine = agentUi.liveStatusLine,
                    isBusy = agentUi.runState.isBusy,
                    onExpand = { switchMode(OverlayDisplayMode.EXPANDED_COMPOSER) },
                    onMinimizeToOrb = { switchMode(OverlayDisplayMode.ORB) },
                    onStop = { agentController.stopTask("Остановлено кнопкой Стоп") }
                )
            }

            OverlayDisplayMode.EXPANDED_COMPOSER -> {
                // Scrim + 2026 Gemini bottom overlay with glowing cobalt-violet edge aura
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.42f))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = {
                                agentController.voiceController.stopListening()
                                switchMode(
                                    if (agentUi.runState.isBusy) OverlayDisplayMode.WORKING_PILL
                                    else OverlayDisplayMode.ORB
                                )
                            }
                        )
                ) {
                    // 2026 Gemini Overlay Ambient Blue Edge Glow at bottom
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .height(230.dp)
                            .background(
                                Brush.verticalGradient(
                                    colors = listOf(
                                        Color.Transparent,
                                        Gemini2026Colors.OverlayAuraViolet.copy(alpha = 0.22f),
                                        Gemini2026Colors.OverlayAuraBlue.copy(alpha = 0.44f),
                                    )
                                )
                            )
                    )

                    Column(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = {} // Consume clicks inside card
                            )
                            .padding(horizontal = 12.dp, vertical = 16.dp)
                    ) {
                        // Top Floating Action Chips (exact May 2026 Gemini Overlay style!)
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.padding(bottom = 10.dp, start = 4.dp)
                        ) {
                            OverlayActionChip(
                                icon = "✦",
                                label = activeProvider?.let { "${it.name}: ${it.displayModelShort}" }
                                    ?: "Настроить ИИ в приложении",
                                onClick = { openMainApp() }
                            )
                            OverlayActionChip(
                                icon = "◎",
                                label = "Свернуть в кружок",
                                onClick = {
                                    agentController.voiceController.stopListening()
                                    switchMode(
                                        if (agentUi.runState.isBusy) OverlayDisplayMode.WORKING_PILL
                                        else OverlayDisplayMode.ORB
                                    )
                                }
                            )
                            if (agentUi.currentSession != null && !agentUi.runState.isBusy) {
                                OverlayActionChip(
                                    icon = "✎",
                                    label = "Новый чат",
                                    onClick = { agentController.startNewSessionView() }
                                )
                            }
                        }

                        // Status / Question / Completion card if relevant
                        val session = agentUi.currentSession
                        if (session != null &&
                            (agentUi.runState.isBusy ||
                                agentUi.runState == AgentRunState.PAUSED_FOR_USER ||
                                session.finalSummary.isNotBlank())
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(bottom = 10.dp)
                                    .clip(RoundedCornerShape(24.dp))
                                    .background(Gemini2026Colors.BgSheet.copy(alpha = 0.96f))
                                    .border(
                                        1.dp,
                                        Gemini2026Colors.CardBorder,
                                        RoundedCornerShape(24.dp)
                                    )
                                    .padding(14.dp)
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    GeminiSparkleLogo(
                                        size = 20.dp,
                                        animateSpin = agentUi.runState.isBusy
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = when (agentUi.runState) {
                                            AgentRunState.PAUSED_FOR_USER -> "Нужно ваше подтверждение"
                                            AgentRunState.COMPLETED -> "Задача выполнена"
                                            AgentRunState.ERROR -> "Внимание"
                                            else -> agentUi.liveStatusLine
                                        },
                                        color = Gemini2026Colors.TextPrimary,
                                        fontWeight = FontWeight.Medium,
                                        fontSize = 14.sp,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    if (agentUi.runState.isBusy) {
                                        Text(
                                            text = "Стоп",
                                            color = Gemini2026Colors.DangerStop,
                                            fontWeight = FontWeight.SemiBold,
                                            fontSize = 13.sp,
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(12.dp))
                                                .clickable { agentController.stopTask() }
                                                .padding(horizontal = 8.dp, vertical = 4.dp)
                                        )
                                    }
                                }
                                val detailText = when {
                                    agentUi.runState == AgentRunState.PAUSED_FOR_USER -> session.pendingQuestion
                                    session.finalSummary.isNotBlank() -> session.finalSummary
                                    session.steps.isNotEmpty() -> session.steps.last().actionLabel
                                    else -> ""
                                }
                                if (detailText.isNotBlank()) {
                                    Spacer(modifier = Modifier.height(6.dp))
                                    Text(
                                        text = detailText,
                                        color = Gemini2026Colors.TextSecondary,
                                        fontSize = 13.sp,
                                        maxLines = 4,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }

                        if (!voiceErr.isNullOrBlank()) {
                            Text(
                                text = voiceErr.orEmpty(),
                                color = Gemini2026Colors.SparkleCoral,
                                fontSize = 12.sp,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                            )
                        }

                        // 2026 Gemini Overlay Container with top handle + input pill
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(34.dp))
                                .background(Gemini2026Colors.PillSurface)
                                .border(
                                    width = 1.dp,
                                    brush = Brush.verticalGradient(
                                        listOf(
                                            Gemini2026Colors.PillTopHighlight,
                                            Gemini2026Colors.OverlayAuraBlue.copy(alpha = 0.45f)
                                        )
                                    ),
                                    shape = RoundedCornerShape(34.dp)
                                )
                                .padding(top = 8.dp)
                        ) {
                            // Subtle 2026 Gemini top handle bar
                            Box(
                                modifier = Modifier
                                    .size(width = 36.dp, height = 4.dp)
                                    .clip(CircleShape)
                                    .background(Color(0xFF8E929E).copy(alpha = 0.65f))
                            )

                            Gemini2026ComposerPill(
                                value = draftText,
                                onValueChange = { draftText = it },
                                placeholder = if (agentUi.runState == AgentRunState.PAUSED_FOR_USER) {
                                    "Ответьте агенту…"
                                } else {
                                    "Спросите или поручите задачу…"
                                },
                                isListening = isListening,
                                isBusy = agentUi.runState.isBusy,
                                onPlusClick = { openMainApp() },
                                onTuneClick = null,
                                onMicClick = {
                                    if (isListening) {
                                        agentController.voiceController.stopListening()
                                    } else {
                                        agentController.voiceController.startListening(
                                            localeTag = settings.voiceLocale,
                                            onFinalResult = { spoken ->
                                                draftText = spoken
                                                if (settings.autoSubmitVoice && spoken.isNotBlank()) {
                                                    val toSend = spoken
                                                    draftText = ""
                                                    agentController.submitTask(toSend, fromOverlay = true)
                                                }
                                            }
                                        )
                                    }
                                },
                                onSubmitOrStopClick = {
                                    val trimmed = draftText.trim()
                                    if (trimmed.isNotEmpty()) {
                                        draftText = ""
                                        agentController.submitTask(trimmed, fromOverlay = true)
                                    } else if (agentUi.runState.isBusy) {
                                        agentController.stopTask()
                                    } else {
                                        // Tap Live button -> immediate voice command mode!
                                        agentController.voiceController.startListening(
                                            localeTag = settings.voiceLocale,
                                            onFinalResult = { spoken ->
                                                if (spoken.isNotBlank()) {
                                                    agentController.submitTask(spoken, fromOverlay = true)
                                                }
                                            }
                                        )
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }
    }

    private fun openMainApp() {
        switchMode(
            if (agentController.uiState.value.runState.isBusy) OverlayDisplayMode.WORKING_PILL
            else OverlayDisplayMode.ORB
        )
        val intent = Intent(appContext, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        runCatching { appContext.startActivity(intent) }
    }
}

@Composable
private fun FloatingSparkleOrb(
    runState: AgentRunState,
    onTap: () -> Unit,
    onDrag: (Float, Float) -> Unit,
    onDragEnd: () -> Unit,
) {
    val transition = rememberInfiniteTransition(label = "orb_ring")
    val ringAngle by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = if (runState.isBusy) 1800 else 5000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "angle"
    )

    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(58.dp)
            .pointerInput(Unit) {
                detectDragGestures(
                    onDragEnd = { onDragEnd() },
                    onDragCancel = { onDragEnd() },
                    onDrag = { change, dragAmount ->
                        change.consume()
                        onDrag(dragAmount.x, dragAmount.y)
                    }
                )
            }
            .clickable(onClick = onTap)
    ) {
        // Rotating 2026 Gemini gradient ring
        Box(
            modifier = Modifier
                .fillMaxSize()
                .rotate(ringAngle)
                .clip(CircleShape)
                .background(
                    Brush.sweepGradient(
                        colors = listOf(
                            Gemini2026Colors.SparkleBlue,
                            Gemini2026Colors.SparkleViolet,
                            Gemini2026Colors.SparkleCoral,
                            Gemini2026Colors.SparkleGold,
                            Gemini2026Colors.SparkleBlue,
                        )
                    )
                )
        )
        // Inner dark AMOLED core
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(52.dp)
                .clip(CircleShape)
                .background(Color(0xFF101218))
        ) {
            GeminiSparkleLogo(
                size = 26.dp,
                animateSpin = runState.isBusy
            )
        }
    }
}

@Composable
private fun FloatingWorkingPill(
    statusLine: String,
    isBusy: Boolean,
    onExpand: () -> Unit,
    onMinimizeToOrb: () -> Unit,
    onStop: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .padding(horizontal = 12.dp)
            .widthIn(max = 340.dp)
            .clip(RoundedCornerShape(28.dp))
            .background(Color(0xFF13151D).copy(alpha = 0.95f))
            .border(
                width = 1.dp,
                brush = Brush.horizontalGradient(
                    listOf(Gemini2026Colors.SparkleBlue, Gemini2026Colors.SparkleViolet)
                ),
                shape = RoundedCornerShape(28.dp)
            )
            .clickable(onClick = onExpand)
            .padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        GeminiSparkleLogo(size = 18.dp, animateSpin = isBusy)
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = statusLine,
            color = Gemini2026Colors.TextPrimary,
            fontSize = 13.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false)
        )
        Spacer(modifier = Modifier.width(8.dp))
        if (isBusy) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .clip(RoundedCornerShape(14.dp))
                    .background(Gemini2026Colors.DangerStop)
                    .clickable(onClick = onStop)
                    .padding(horizontal = 10.dp, vertical = 4.dp)
            ) {
                Text(
                    text = "■ Стоп",
                    color = Color.White,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        } else {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .clip(RoundedCornerShape(14.dp))
                    .background(Gemini2026Colors.PillSurface)
                    .clickable(onClick = onMinimizeToOrb)
                    .padding(horizontal = 10.dp, vertical = 4.dp)
            ) {
                Text(
                    text = "Кружок",
                    color = Gemini2026Colors.MicIconBlue,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
    }
}

@Composable
private fun OverlayActionChip(
    icon: String,
    label: String,
    onClick: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .clip(RoundedCornerShape(22.dp))
            .background(Color(0xFF1E2027).copy(alpha = 0.95f))
            .border(1.dp, Gemini2026Colors.PillTopHighlight, RoundedCornerShape(22.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 9.dp)
    ) {
        Text(text = icon, color = Gemini2026Colors.MicIconBlue, fontSize = 14.sp)
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = label,
            color = Gemini2026Colors.TextPrimary,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
