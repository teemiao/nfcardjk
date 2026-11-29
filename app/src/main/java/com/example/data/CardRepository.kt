package com.example.data

import com.example.nfc.Iso7816Parser
import com.example.nfc.MifareClassicEngine
import com.example.nfc.MifareDumpData
import com.example.nfc.NdefCodec
import com.example.nfc.ScannedTagResult
import kotlinx.coroutines.flow.Flow

class CardRepository(
    private val cardDao: CardDao,
    private val mifareDumpDao: MifareDumpDao
) {

    val allCards: Flow<List<CardEntity>> = cardDao.observeAllCards()

    val allMifareDumps: Flow<List<MifareDumpEntity>> = mifareDumpDao.observeAllDumps()

    fun observeCard(uid: String): Flow<CardEntity?> = cardDao.observeCardByUid(uid)

    fun observeTransactions(uid: String): Flow<List<CardTransactionEntity>> =
        cardDao.observeTransactions(uid)

    suspend fun recordScannedTag(result: ScannedTagResult): CardEntity {
        val now = System.currentTimeMillis()
        val existing = cardDao.getCardByUidOnce(result.uid)
        val ndefSummary = result.ndefRecords.firstOrNull()?.let { first ->
            "${first.typeLabel}: ${first.content.lineSequence().firstOrNull().orEmpty().take(60)}"
        }

        val entity = CardEntity(
            uid = result.uid,
            defaultName = result.defaultName,
            customAlias = existing?.customAlias.orEmpty(),
            categoryName = result.category.name,
            cardNumber = result.cardNumber ?: existing?.cardNumber,
            balanceCents = result.balanceCents ?: existing?.balanceCents,
            issueDate = result.issueDate ?: existing?.issueDate,
            expiryDate = result.expiryDate ?: existing?.expiryDate,
            techListCsv = result.techList.joinToString(","),
            atqaHex = result.atqaHex ?: existing?.atqaHex,
            sakHex = result.sakHex ?: existing?.sakHex,
            chipInfo = result.chipInfo,
            ndefSummary = ndefSummary,
            ndefRecordsSerialized = NdefCodec.serializeRecords(result.ndefRecords),
            ndefCapacityInfo = result.ndefCapacityInfo,
            apduLogRaw = Iso7816Parser.serializeLogs(result.apduLogs),
            isFavorite = existing?.isFavorite ?: false,
            notes = existing?.notes.orEmpty(),
            scanCount = (existing?.scanCount ?: 0) + 1,
            firstScannedAt = existing?.firstScannedAt ?: now,
            lastScannedAt = now
        )

        val txEntities = result.transactions.map { tx ->
            CardTransactionEntity(
                cardUid = result.uid,
                sequenceNo = tx.sequenceNo,
                typeLabel = tx.typeLabel,
                amountCents = tx.amountCents,
                isCredit = tx.isCredit,
                timestampText = tx.timestampText,
                terminalId = tx.terminalId
            )
        }

        cardDao.saveCardWithTransactions(entity, txEntities)
        return entity
    }

    suspend fun updateAliasAndNotes(uid: String, alias: String, notes: String) {
        cardDao.updateAliasAndNotes(uid, alias.trim(), notes.trim())
    }

    suspend fun toggleFavorite(uid: String, currentFavorite: Boolean) {
        cardDao.setFavorite(uid, !currentFavorite)
    }

    suspend fun deleteCard(uid: String) {
        cardDao.deleteCardByUid(uid)
    }

    suspend fun saveMifareDump(dump: MifareDumpData, title: String? = null): Long {
        val now = System.currentTimeMillis()
        val mctText = MifareClassicEngine.toMctText(dump)
        val defaultTitle = title?.takeIf { it.isNotBlank() }
            ?: "${dump.cardTypeLabel} (${dump.uid.takeLast(5)})"
        val entity = MifareDumpEntity(
            title = defaultTitle,
            sourceUid = dump.uid,
            cardTypeLabel = dump.cardTypeLabel,
            sizeBytes = dump.sizeBytes,
            sectorCount = dump.sectorCount,
            authenticatedSectors = dump.authenticatedSectors,
            mctDumpText = mctText,
            createdAt = now,
            updatedAt = now
        )
        return mifareDumpDao.insertDump(entity)
    }

    suspend fun getMifareDumpById(id: Long): MifareDumpEntity? =
        mifareDumpDao.getDumpByIdOnce(id)

    suspend fun renameMifareDump(id: Long, newTitle: String) {
        if (newTitle.isNotBlank()) {
            mifareDumpDao.renameDump(id, newTitle.trim())
        }
    }

    suspend fun updateMifareDumpBlock(
        id: Long,
        sectorIndex: Int,
        blockIndexInSector: Int,
        newHex32: String
    ): Boolean {
        val existing = mifareDumpDao.getDumpByIdOnce(id) ?: return false
        val updatedText = MifareClassicEngine.updateBlockInMctText(
            mctText = existing.mctDumpText,
            targetSector = sectorIndex,
            targetBlockInSector = blockIndexInSector,
            newHex32 = newHex32
        ) ?: return false
        val updatedAuthSectors = MifareClassicEngine.parseMctText(
            updatedText,
            existing.sourceUid,
            existing.cardTypeLabel
        )?.authenticatedSectors ?: existing.authenticatedSectors
        mifareDumpDao.updateDumpContent(id, updatedText, updatedAuthSectors)
        return true
    }

    suspend fun deleteMifareDump(id: Long) {
        mifareDumpDao.deleteDumpById(id)
    }
}
