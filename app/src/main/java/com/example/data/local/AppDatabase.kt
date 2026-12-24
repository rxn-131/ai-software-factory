package com.example.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import com.example.data.model.LlmBackendType
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

@Database(
    entities = [
        ProjectEntity::class,
        ProjectFileEntity::class,
        SnapshotEntity::class,
        TaskItemEntity::class,
        LocalModelEntity::class
    ],
    version = 1,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun projectDao(): ProjectDao
    abstract fun projectFileDao(): ProjectFileDao
    abstract fun snapshotDao(): SnapshotDao
    abstract fun taskDao(): TaskDao
    abstract fun localModelDao(): LocalModelDao

    companion object {
        fun create(context: Context): AppDatabase {
            return Room.databaseBuilder(
                context.applicationContext,
                AppDatabase::class.java,
                "forgelocal_factory.db"
            ).allowMainThreadQueries().build()
        }
    }
}

private val Context.factoryDataStore: DataStore<Preferences> by preferencesDataStore(name = "forge_settings")

data class FactorySettings(
    val activeModelId: String? = null,
    val preferredBackend: LlmBackendType = LlmBackendType.CPU,
    val maxRetryCount: Int = 3,
    val localServerEnabled: Boolean = false,
    val localServerUrl: String = "http://127.0.0.1:11434",
    val localServerModelName: String = "qwen2.5-coder:7b",
    val darkTheme: Boolean = true
)

class FactoryPreferences(private val context: Context) {
    private object Keys {
        val ACTIVE_MODEL_ID = stringPreferencesKey("active_model_id")
        val PREFERRED_BACKEND = stringPreferencesKey("preferred_backend")
        val MAX_RETRY_COUNT = intPreferencesKey("max_retry_count")
        val LOCAL_SERVER_ENABLED = booleanPreferencesKey("local_server_enabled")
        val LOCAL_SERVER_URL = stringPreferencesKey("local_server_url")
        val LOCAL_SERVER_MODEL = stringPreferencesKey("local_server_model")
        val DARK_THEME = booleanPreferencesKey("dark_theme")
    }

    val settings: Flow<FactorySettings> = context.factoryDataStore.data.map { prefs ->
        val backendName = prefs[Keys.PREFERRED_BACKEND] ?: LlmBackendType.CPU.name
        val backend = runCatching { LlmBackendType.valueOf(backendName) }.getOrDefault(LlmBackendType.CPU)
        FactorySettings(
            activeModelId = prefs[Keys.ACTIVE_MODEL_ID],
            preferredBackend = backend,
            maxRetryCount = (prefs[Keys.MAX_RETRY_COUNT] ?: 3).coerceIn(1, 8),
            localServerEnabled = prefs[Keys.LOCAL_SERVER_ENABLED] ?: false,
            localServerUrl = prefs[Keys.LOCAL_SERVER_URL] ?: "http://127.0.0.1:11434",
            localServerModelName = prefs[Keys.LOCAL_SERVER_MODEL] ?: "qwen2.5-coder:7b",
            darkTheme = prefs[Keys.DARK_THEME] ?: true
        )
    }

    suspend fun setActiveModelId(modelId: String?) {
        context.factoryDataStore.edit { prefs ->
            if (modelId == null) prefs.remove(Keys.ACTIVE_MODEL_ID)
            else prefs[Keys.ACTIVE_MODEL_ID] = modelId
        }
    }

    suspend fun setPreferredBackend(backend: LlmBackendType) {
        context.factoryDataStore.edit { prefs ->
            prefs[Keys.PREFERRED_BACKEND] = backend.name
        }
    }

    suspend fun setMaxRetryCount(retries: Int) {
        context.factoryDataStore.edit { prefs ->
            prefs[Keys.MAX_RETRY_COUNT] = retries.coerceIn(1, 8)
        }
    }

    suspend fun updateLocalServerConfig(enabled: Boolean, url: String, modelName: String) {
        context.factoryDataStore.edit { prefs ->
            prefs[Keys.LOCAL_SERVER_ENABLED] = enabled
            prefs[Keys.LOCAL_SERVER_URL] = url.trim().trimEnd('/')
            prefs[Keys.LOCAL_SERVER_MODEL] = modelName.trim()
        }
    }

    suspend fun setDarkTheme(dark: Boolean) {
        context.factoryDataStore.edit { prefs ->
            prefs[Keys.DARK_THEME] = dark
        }
    }
}
