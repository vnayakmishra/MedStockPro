package com.medstock.pro.data.local.entity

import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "parties",
    indices = [Index(value = ["type"]), Index(value = ["name"])]
)
data class PartyEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val type: String, // "SUPPLIER" or "CUSTOMER"
    val phone: String = "",
    val address: String = "",
    val gstin: String = "",
    val drugLicenseNo: String = "",
    val openingBalance: Double = 0.0,
    val notes: String = "",
    @Embedded val sync: SyncMeta = SyncMeta()
) {
    companion object {
        const val TYPE_SUPPLIER = "SUPPLIER"
        const val TYPE_CUSTOMER = "CUSTOMER"
    }
}
