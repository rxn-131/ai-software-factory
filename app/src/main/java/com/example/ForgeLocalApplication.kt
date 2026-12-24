package com.example

import android.app.Application
import android.content.Context
import com.example.ai.AgentOrchestrator
import com.example.ai.ModelManagerRepository
import com.example.data.local.AppDatabase
import com.example.data.local.FactoryPreferences
import com.example.data.repository.ProjectRepository
import com.example.engine.IsolatedPreviewVerifier
import com.example.engine.TerminalEngine
import com.example.export.ExportManager

class AppContainer(context: Context) {
    private val appContext = context.applicationContext
    val database: AppDatabase by lazy { AppDatabase.create(appContext) }
    val preferences: FactoryPreferences by lazy { FactoryPreferences(appContext) }
    val projectRepository: ProjectRepository by lazy { ProjectRepository(appContext, database) }
    val modelManager: ModelManagerRepository by lazy { ModelManagerRepository(appContext, database, preferences) }
    val previewVerifier: IsolatedPreviewVerifier by lazy { IsolatedPreviewVerifier(appContext) }
    val terminalEngine: TerminalEngine by lazy { TerminalEngine(projectRepository, previewVerifier) }
    val orchestrator: AgentOrchestrator by lazy {
        AgentOrchestrator(projectRepository, modelManager, previewVerifier, preferences)
    }
    val exportManager: ExportManager by lazy { ExportManager(appContext, projectRepository) }
}

class ForgeLocalApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}
