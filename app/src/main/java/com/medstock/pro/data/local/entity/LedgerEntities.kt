package com.medstock.pro.data.local.entity

import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "party_transactions",
    foreignKeys = [
        ForeignKey(
            entity = PartyEntity::class,
            parentColumns = ["id"],
            childColumns = ["partyId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["partyId"]), Index(value = ["dateMillis"])]
)
data class PartyTransactionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val partyId: Long,
    val dateMillis: Long,
    val txType: String, // PURCHASE, SALE, PAYMENT_OUT, PAYMENT_IN, EXPIRY_RETURN, ADJUSTMENT
    /**
     * Signed impact on balance due:
     * +ve increases amount owed (we owe supplier more / customer owes us more)
     * -ve decreases amount owed (payment made / received / return credit)
     */
    val amount: Double,
    val paymentMode: String = "CASH",
    val referenceNo: String = "",
    val linkedInvoiceId: Long? = null,
    val notes: String = "",
    @Embedded val sync: SyncMeta = SyncMeta()
) {
    companion object {
        const val TX_PURCHASE = "PURCHASE"
        const val TX_SALE = "SALE"
        const val TX_PAYMENT_OUT = "PAYMENT_OUT"
        const val TX_PAYMENT_IN = "PAYMENT_IN"
        const val TX_EXPIRY_RETURN = "EXPIRY_RETURN"
        const val TX_ADJUSTMENT = "ADJUSTMENT"
    }
}

@Entity(
    tableName = "expiry_actions",
    indices = [Index(value = ["productId"]), Index(value = ["actionDateMillis"])]
)
data class ExpiryActionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val productId: Long,
    val productName: String,
    val batchId: Long,
    val batchNumber: String,
    val expiryLabel: String,
    val actionType: String, // RETURN_TO_SUPPLIER, WRITE_OFF
    val qtyUnits: Int,
    val recoveryValue: Double,
    val partyId: Long? = null,
    val actionDateMillis: Long,
    val notes: String = ""
)
