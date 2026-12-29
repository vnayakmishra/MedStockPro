package com.medstock.pro.data.sync

/**
 * Clean abstraction for optional future cloud synchronization (e.g., Firestore,
 * Supabase, or a custom REST backend). All Room entities already carry
 * [com.medstock.pro.data.local.entity.SyncMeta] (`remoteId`, `updatedAt`,
 * `isDeleted`, `syncStatus`).
 */
data class SyncSummary(
    val pendingUploads: Int,
    val lastSyncedAtMillis: Long?,
    val statusMessage: String,
    val isCloudConnected: Boolean = false
)

interface SyncRepository {
    suspend fun getSyncSummary(): SyncSummary
    suspend fun syncNow(): Result<SyncSummary>
}

class LocalOnlySyncRepository(
    private val pendingCounter: suspend () -> Int
) : SyncRepository {
    override suspend fun getSyncSummary(): SyncSummary {
        return SyncSummary(
            pendingUploads = pendingCounter(),
            lastSyncedAtMillis = null,
            statusMessage = "Local-only mode • Sync ready for future cloud hook",
            isCloudConnected = false
        )
    }

    override suspend fun syncNow(): Result<SyncSummary> {
        return Result.success(getSyncSummary())
    }
}
