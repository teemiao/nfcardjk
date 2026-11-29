package com.example.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [CardEntity::class, CardTransactionEntity::class, MifareDumpEntity::class],
    version = 2,
    exportSchema = false
)
abstract class NfCardDatabase : RoomDatabase() {
    abstract fun cardDao(): CardDao
    abstract fun mifareDumpDao(): MifareDumpDao

    companion object {
        @Volatile
        private var INSTANCE: NfCardDatabase? = null

        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `mifare_dumps` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `title` TEXT NOT NULL,
                        `sourceUid` TEXT NOT NULL,
                        `cardTypeLabel` TEXT NOT NULL,
                        `sizeBytes` INTEGER NOT NULL,
                        `sectorCount` INTEGER NOT NULL,
                        `authenticatedSectors` INTEGER NOT NULL,
                        `mctDumpText` TEXT NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        `updatedAt` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
            }
        }

        fun getInstance(context: Context): NfCardDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    NfCardDatabase::class.java,
                    "nfcard_local.db"
                )
                    .addMigrations(MIGRATION_1_2)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
