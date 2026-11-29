package com.example.data

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.example.nfc.CardCategory

@Entity(tableName = "scanned_cards")
data class CardEntity(
    @PrimaryKey val uid: String,
    val defaultName: String,
    val customAlias: String = "",
    val categoryName: String = CardCategory.ACCESS_CHIP.name,
    val cardNumber: String? = null,
    val balanceCents: Long? = null,
    val issueDate: String? = null,
    val expiryDate: String? = null,
    val techListCsv: String = "",
    val atqaHex: String? = null,
    val sakHex: String? = null,
    val chipInfo: String = "",
    val ndefSummary: String? = null,
    val ndefRecordsSerialized: String = "",
    val ndefCapacityInfo: String? = null,
    val apduLogRaw: String = "",
    val isFavorite: Boolean = false,
    val notes: String = "",
    val scanCount: Int = 1,
    val firstScannedAt: Long = System.currentTimeMillis(),
    val lastScannedAt: Long = System.currentTimeMillis()
) {
    val displayName: String
        get() = customAlias.ifBlank { defaultName }

    val category: CardCategory
        get() = try {
            CardCategory.valueOf(categoryName)
        } catch (_: IllegalArgumentException) {
            CardCategory.ACCESS_CHIP
        }

    val techList: List<String>
        get() = if (techListCsv.isBlank()) emptyList() else techListCsv.split(",")
}

@Entity(
    tableName = "card_transactions",
    foreignKeys = [
        ForeignKey(
            entity = CardEntity::class,
            parentColumns = ["uid"],
            childColumns = ["cardUid"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["cardUid"])]
)
data class CardTransactionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val cardUid: String,
    val sequenceNo: Int,
    val typeLabel: String,
    val amountCents: Long,
    val isCredit: Boolean,
    val timestampText: String,
    val terminalId: String
)
