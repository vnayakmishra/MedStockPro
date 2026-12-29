package com.medstock.pro.data.local.dao

import androidx.room.*
import com.medstock.pro.data.local.entity.ExpiryActionEntity
import com.medstock.pro.data.local.entity.PartyEntity
import com.medstock.pro.data.local.entity.PartyTransactionEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface PartyDao {
    @Query("SELECT * FROM parties WHERE is_deleted = 0 ORDER BY name ASC")
    fun observeAllParties(): Flow<List<PartyEntity>>

    @Query("SELECT * FROM parties WHERE type = :type AND is_deleted = 0 ORDER BY name ASC")
    fun observePartiesByType(type: String): Flow<List<PartyEntity>>

    @Query("SELECT * FROM parties WHERE is_deleted = 0 ORDER BY name ASC")
    suspend fun getAllPartiesOnce(): List<PartyEntity>

    @Query("SELECT * FROM parties WHERE id = :id LIMIT 1")
    suspend fun getPartyById(id: Long): PartyEntity?

    @Query("SELECT * FROM parties WHERE LOWER(name) = LOWER(:name) AND type = :type AND is_deleted = 0 LIMIT 1")
    suspend fun findPartyByName(name: String, type: String): PartyEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertParty(party: PartyEntity): Long

    @Update
    suspend fun updateParty(party: PartyEntity)

    @Query("UPDATE parties SET is_deleted = 1, updated_at = :now, sync_status = 'PENDING' WHERE id = :id")
    suspend fun softDeleteParty(id: Long, now: Long = System.currentTimeMillis())

    @Query("DELETE FROM parties")
    suspend fun deleteAll()
}

@Dao
interface PartyTransactionDao {
    @Query("SELECT * FROM party_transactions WHERE is_deleted = 0 ORDER BY dateMillis DESC")
    fun observeAllTransactions(): Flow<List<PartyTransactionEntity>>

    @Query("SELECT * FROM party_transactions WHERE is_deleted = 0 ORDER BY dateMillis DESC")
    suspend fun getAllTransactionsOnce(): List<PartyTransactionEntity>

    @Query("SELECT * FROM party_transactions WHERE partyId = :partyId AND is_deleted = 0 ORDER BY dateMillis DESC")
    fun observeTransactionsForParty(partyId: Long): Flow<List<PartyTransactionEntity>>

    @Query("SELECT * FROM party_transactions WHERE linkedInvoiceId = :invoiceId AND txType = 'SALE' AND is_deleted = 0 LIMIT 1")
    suspend fun findSaleTransaction(invoiceId: Long): PartyTransactionEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTransaction(tx: PartyTransactionEntity): Long

    @Update
    suspend fun updateTransaction(tx: PartyTransactionEntity)

    @Query("DELETE FROM party_transactions WHERE id = :id")
    suspend fun deleteTransactionById(id: Long)

    @Query("DELETE FROM party_transactions")
    suspend fun deleteAll()
}

@Dao
interface ExpiryActionDao {
    @Query("SELECT * FROM expiry_actions ORDER BY actionDateMillis DESC")
    fun observeAll(): Flow<List<ExpiryActionEntity>>

    @Query("SELECT * FROM expiry_actions ORDER BY actionDateMillis DESC")
    suspend fun getAllOnce(): List<ExpiryActionEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(action: ExpiryActionEntity): Long

    @Query("DELETE FROM expiry_actions")
    suspend fun deleteAll()
}
