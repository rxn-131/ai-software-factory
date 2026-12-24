package com.example.data.local

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "projects")
data class ProjectEntity(
    @PrimaryKey val id: String,
    val name: String,
    val description: String,
    val prompt: String,
    val techStack: String,
    val buildStatus: String,
    val lastBuildSummary: String,
    val createdAt: Long,
    val updatedAt: Long,
    val activeSnapshotId: String? = null
)

@Entity(
    tableName = "project_files",
    foreignKeys = [
        ForeignKey(
            entity = ProjectEntity::class,
            parentColumns = ["id"],
            childColumns = ["projectId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index("projectId"),
        Index(value = ["projectId", "path"], unique = true)
    ]
)
data class ProjectFileEntity(
    @PrimaryKey val id: String,
    val projectId: String,
    val path: String,
    val content: String,
    val language: String,
    val updatedAt: Long
)

@Entity(
    tableName = "snapshots",
    foreignKeys = [
        ForeignKey(
            entity = ProjectEntity::class,
            parentColumns = ["id"],
            childColumns = ["projectId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("projectId")]
)
data class SnapshotEntity(
    @PrimaryKey val id: String,
    val projectId: String,
    val name: String,
    val message: String,
    val isAutoSnapshot: Boolean,
    val isVerifiedWorking: Boolean,
    val filesJson: String,
    val createdAt: Long
)

@Entity(
    tableName = "task_items",
    foreignKeys = [
        ForeignKey(
            entity = ProjectEntity::class,
            parentColumns = ["id"],
            childColumns = ["projectId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("projectId")]
)
data class TaskItemEntity(
    @PrimaryKey val id: String,
    val projectId: String,
    val title: String,
    val description: String,
    val assignedAgent: String,
    val status: String,
    val orderIndex: Int
)

@Entity(tableName = "local_models")
data class LocalModelEntity(
    @PrimaryKey val id: String,
    val displayName: String,
    val repoId: String,
    val fileName: String,
    val downloadUrl: String,
    val expectedSizeBytes: Long,
    val minRamMb: Int,
    val supportsGpu: Boolean,
    val quantization: String,
    val contextTokens: Int,
    val localPath: String?,
    val status: String,
    val downloadedBytes: Long,
    val errorMessage: String?
)
