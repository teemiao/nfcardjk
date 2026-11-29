package com.example.data

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "mifare_dumps")
data class MifareDumpEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val sourceUid: String,
    val cardTypeLabel: String,
    val sizeBytes: Int,
    val sectorCount: Int,
    val authenticatedSectors: Int,
    val mctDumpText: String,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)
