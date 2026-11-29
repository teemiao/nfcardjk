package com.example.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface MifareDumpDao {

    @Query("SELECT * FROM mifare_dumps ORDER BY updatedAt DESC")
    fun observeAllDumps(): Flow<List<MifareDumpEntity>>

    @Query("SELECT * FROM mifare_dumps WHERE id = :id LIMIT 1")
    suspend fun getDumpByIdOnce(id: Long): MifareDumpEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertDump(dump: MifareDumpEntity): Long

    @Query("UPDATE mifare_dumps SET title = :title, updatedAt = :updatedAt WHERE id = :id")
    suspend fun renameDump(id: Long, title: String, updatedAt: Long = System.currentTimeMillis())

    @Query(
        "UPDATE mifare_dumps SET mctDumpText = :mctDumpText, " +
            "authenticatedSectors = :authenticatedSectors, updatedAt = :updatedAt WHERE id = :id"
    )
    suspend fun updateDumpContent(
        id: Long,
        mctDumpText: String,
        authenticatedSectors: Int,
        updatedAt: Long = System.currentTimeMillis()
    )

    @Query("DELETE FROM mifare_dumps WHERE id = :id")
    suspend fun deleteDumpById(id: Long)
}
