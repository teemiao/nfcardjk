package com.example.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
interface CardDao {

    @Query("SELECT * FROM scanned_cards ORDER BY isFavorite DESC, lastScannedAt DESC")
    fun observeAllCards(): Flow<List<CardEntity>>

    @Query("SELECT * FROM scanned_cards WHERE uid = :uid LIMIT 1")
    fun observeCardByUid(uid: String): Flow<CardEntity?>

    @Query("SELECT * FROM scanned_cards WHERE uid = :uid LIMIT 1")
    suspend fun getCardByUidOnce(uid: String): CardEntity?

    @Query("SELECT * FROM card_transactions WHERE cardUid = :cardUid ORDER BY sequenceNo ASC")
    fun observeTransactions(cardUid: String): Flow<List<CardTransactionEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCard(card: CardEntity)

    @Query("DELETE FROM card_transactions WHERE cardUid = :cardUid")
    suspend fun deleteTransactionsForCard(cardUid: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTransactions(transactions: List<CardTransactionEntity>)

    @Transaction
    suspend fun saveCardWithTransactions(
        card: CardEntity,
        transactions: List<CardTransactionEntity>
    ) {
        upsertCard(card)
        if (transactions.isNotEmpty()) {
            deleteTransactionsForCard(card.uid)
            insertTransactions(transactions)
        }
    }

    @Query("UPDATE scanned_cards SET customAlias = :alias, notes = :notes WHERE uid = :uid")
    suspend fun updateAliasAndNotes(uid: String, alias: String, notes: String)

    @Query("UPDATE scanned_cards SET isFavorite = :isFavorite WHERE uid = :uid")
    suspend fun setFavorite(uid: String, isFavorite: Boolean)

    @Query("DELETE FROM scanned_cards WHERE uid = :uid")
    suspend fun deleteCardByUid(uid: String)
}
