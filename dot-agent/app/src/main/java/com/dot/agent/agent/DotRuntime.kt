package com.dot.agent.agent

import com.dot.agent.data.AgentPhase
import com.dot.agent.data.AgentRunState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** What [DotService] must provide so the UI can drive the agent. */
interface AgentHost {
    fun submit(task: String)
    fun cancelTask()
    fun showBubble(show: Boolean)
    fun speak(text: String)
}

/**
 * Process-wide bridge between the UI (Compose screens, the floating bubble) and
 * [DotService], which owns the coroutine scope that actually runs tasks.
 *
 * A singleton is the simplest thing that works: there is exactly one agent per
 * device, and both the activity and the overlay window need to observe it.
 */
object DotRuntime {

    private val _run = MutableStateFlow(AgentRunState())
    val run: StateFlow<AgentRunState> = _run.asStateFlow()

    private val _bubbleVisible = MutableStateFlow(false)
    val bubbleVisible: StateFlow<Boolean> = _bubbleVisible.asStateFlow()

    /** Short messages the model asks us to surface (tool `notify_user`). */
    private val _flash = MutableStateFlow<String?>(null)
    val flash: StateFlow<String?> = _flash.asStateFlow()

    private var host: AgentHost? = null

    fun bind(agentHost: AgentHost) {
        host = agentHost
    }

    fun unbind(agentHost: AgentHost) {
        if (host === agentHost) host = null
    }

    val isReady: Boolean get() = host != null

    /** Start a task. False when the service is not running. */
    fun submit(task: String): Boolean {
        val trimmed = task.trim()
        if (trimmed.isEmpty()) return false
        val target = host
        if (target == null) {
            _run.value = AgentRunState(
                task = trimmed,
                phase = AgentPhase.FAILED,
                error = "Агент не запущен. Открой Dot и включи его кнопкой.",
            )
            return false
        }
        target.submit(trimmed)
        return true
    }

    fun cancel() {
        host?.cancelTask()
    }

    fun showBubble(show: Boolean) {
        host?.showBubble(show)
    }

    fun notify(message: String) {
        _flash.value = message
    }

    fun clearFlash() {
        _flash.value = null
    }

    fun setBubbleVisible(visible: Boolean) {
        _bubbleVisible.value = visible
    }

    fun setRun(state: AgentRunState) {
        _run.value = state
    }
}