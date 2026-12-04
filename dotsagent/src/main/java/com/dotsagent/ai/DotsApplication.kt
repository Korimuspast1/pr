package com.dotsagent.ai

import android.app.Application
import com.dotsagent.ai.agent.AgentController
import com.dotsagent.ai.data.SettingsRepository
import com.dotsagent.ai.service.OverlayController
import com.dotsagent.ai.service.VoiceInputController

class DotsApplication : Application() {

    lateinit var settingsRepository: SettingsRepository
        private set

    lateinit var voiceInputController: VoiceInputController
        private set

    lateinit var agentController: AgentController
        private set

    lateinit var overlayController: OverlayController
        private set

    override fun onCreate() {
        super.onCreate()
        settingsRepository = SettingsRepository(this)
        voiceInputController = VoiceInputController(this)
        agentController = AgentController(
            appContext = this,
            repository = settingsRepository,
            voiceController = voiceInputController,
        )
        overlayController = OverlayController(
            appContext = this,
            repository = settingsRepository,
            agentController = agentController,
        )
    }
}
