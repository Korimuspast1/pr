package com.phoneagent.app

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.room.Room
import com.phoneagent.app.agent.AgentRunner
import com.phoneagent.app.agent.LlmClient
import com.phoneagent.app.agent.ToolExecutor
import com.phoneagent.app.data.SettingsRepository
import com.phoneagent.app.data.db.AgentDatabase
import com.phoneagent.app.fs.AgentFs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class AgentApplication : Application() {

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val settingsRepository: SettingsRepository by lazy { SettingsRepository(this) }
    val database: AgentDatabase by lazy {
        Room.databaseBuilder(this, AgentDatabase::class.java, AgentDatabase.NAME)
            .fallbackToDestructiveMigration()
            .build()
    }
    val agentFs: AgentFs by lazy { AgentFs(this) }
    val llmClient: LlmClient by lazy { LlmClient() }
    val toolExecutor: ToolExecutor by lazy { ToolExecutor(this, agentFs) }
    val agentRunner: AgentRunner by lazy {
        AgentRunner(this, settingsRepository, llmClient, toolExecutor, database, agentFs)
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
        appScope.launch {
            runCatching {
                val settings = settingsRepository.current()
                if (settings.safRootUri.isNotBlank()) {
                    agentFs.attachSaf(Uri.parse(settings.safRootUri))
                }
                agentFs.setWorkingDirectory(agentFs.javaBackend.rootPath)
            }
        }
    }

    companion object {
        private lateinit var instance: AgentApplication

        fun get(context: Context): AgentApplication = context.applicationContext as AgentApplication
    }
}
