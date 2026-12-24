package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface ProjectDao {
    @Query("SELECT * FROM projects ORDER BY updatedAt DESC")
    fun observeAllProjects(): Flow<List<ProjectEntity>>

    @Query("SELECT * FROM projects WHERE id = :projectId")
    fun observeProject(projectId: String): Flow<ProjectEntity?>

    @Query("SELECT * FROM projects WHERE id = :projectId")
    suspend fun getProject(projectId: String): ProjectEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertProject(project: ProjectEntity)

    @Update
    suspend fun updateProject(project: ProjectEntity)

    @Query("DELETE FROM projects WHERE id = :projectId")
    suspend fun deleteProject(projectId: String)
}

@Dao
interface ProjectFileDao {
    @Query("SELECT * FROM project_files WHERE projectId = :projectId ORDER BY path ASC")
    fun observeFiles(projectId: String): Flow<List<ProjectFileEntity>>

    @Query("SELECT * FROM project_files WHERE projectId = :projectId ORDER BY path ASC")
    suspend fun getFiles(projectId: String): List<ProjectFileEntity>

    @Query("SELECT * FROM project_files WHERE projectId = :projectId AND path = :path LIMIT 1")
    suspend fun getFile(projectId: String, path: String): ProjectFileEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertFile(file: ProjectFileEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertFiles(files: List<ProjectFileEntity>)

    @Query("DELETE FROM project_files WHERE projectId = :projectId AND path = :path")
    suspend fun deleteFile(projectId: String, path: String)

    @Query("DELETE FROM project_files WHERE projectId = :projectId")
    suspend fun deleteAllForProject(projectId: String)
}

@Dao
interface SnapshotDao {
    @Query("SELECT * FROM snapshots WHERE projectId = :projectId ORDER BY createdAt DESC")
    fun observeSnapshots(projectId: String): Flow<List<SnapshotEntity>>

    @Query("SELECT * FROM snapshots WHERE projectId = :projectId ORDER BY createdAt DESC")
    suspend fun getSnapshots(projectId: String): List<SnapshotEntity>

    @Query("SELECT * FROM snapshots WHERE id = :snapshotId LIMIT 1")
    suspend fun getSnapshot(snapshotId: String): SnapshotEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSnapshot(snapshot: SnapshotEntity)

    @Query("DELETE FROM snapshots WHERE id = :snapshotId")
    suspend fun deleteSnapshot(snapshotId: String)
}

@Dao
interface TaskDao {
    @Query("SELECT * FROM task_items WHERE projectId = :projectId ORDER BY orderIndex ASC")
    fun observeTasks(projectId: String): Flow<List<TaskItemEntity>>

    @Query("SELECT * FROM task_items WHERE projectId = :projectId ORDER BY orderIndex ASC")
    suspend fun getTasks(projectId: String): List<TaskItemEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTasks(tasks: List<TaskItemEntity>)

    @Query("DELETE FROM task_items WHERE projectId = :projectId")
    suspend fun deleteTasksForProject(projectId: String)
}

@Dao
interface LocalModelDao {
    @Query("SELECT * FROM local_models ORDER BY expectedSizeBytes ASC")
    fun observeModels(): Flow<List<LocalModelEntity>>

    @Query("SELECT * FROM local_models ORDER BY expectedSizeBytes ASC")
    suspend fun getModels(): List<LocalModelEntity>

    @Query("SELECT * FROM local_models WHERE id = :modelId LIMIT 1")
    suspend fun getModel(modelId: String): LocalModelEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertModel(model: LocalModelEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertModels(models: List<LocalModelEntity>)

    @Query("DELETE FROM local_models WHERE id = :modelId")
    suspend fun deleteModel(modelId: String)
}
