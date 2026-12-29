package com.medstock.pro.data.local.entity

import androidx.room.ColumnInfo
import java.util.UUID

/**
 * Sync-ready metadata embedded in every persisted record so a future cloud
 * backend (Firestore / REST / Supabase) can sync deltas without schema changes.
 */
data class SyncMeta(
    @ColumnInfo(name = "remote_id")
    val remoteId: String = UUID.randomUUID().toString(),
    @ColumnInfo(name = "updated_at")
    val updatedAt: Long = System.currentTimeMillis(),
    @ColumnInfo(name = "is_deleted")
    val isDeleted: Boolean = false,
    @ColumnInfo(name = "sync_status")
    val syncStatus: String = STATUS_PENDING
) {
    companion object {
        const val STATUS_PENDING = "PENDING"
        const val STATUS_SYNCED = "SYNCED"
    }
}
