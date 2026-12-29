package com.medstock.pro.data.local.entity

import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "products",
    indices = [Index(value = ["barcode"]), Index(value = ["name"])]
)
data class ProductEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val genericName: String = "",
    val manufacturer: String = "",
    val category: String = "Tablet",
    val barcode: String? = null,
    val hsnCode: String = "3004",
    val gstPercent: Double = 12.0,
    val packUnit: String = "Strip",
    val unitsPerPack: Int = 10,
    val rackLocation: String = "",
    val reorderLevel: Int = 5,
    val scheduleType: String = "OTC",
    @Embedded val sync: SyncMeta = SyncMeta()
)
