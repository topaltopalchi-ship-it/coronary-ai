package com.coronaryai.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory

@Database(
    entities = [
        CaseEntity::class,
        ClinicalProfileEntity::class,
        LesionFindingEntity::class,
        ProcedureActionEntity::class
    ],
    version = 2,
    exportSchema = false
)
abstract class CoronaryDatabase : RoomDatabase() {
    abstract fun caseDao(): CaseDao
    abstract fun caseWorkflowDao(): CaseWorkflowDao

    companion object {
        private const val DATABASE_NAME = "coronary-ai.db"

        @Volatile
        private var instance: CoronaryDatabase? = null

        /**
         * Returns the encrypted Room database. No plaintext fallback is permitted.
         * A missing/corrupt Keystore envelope fails closed rather than discarding data.
         */
        fun getInstance(context: Context): CoronaryDatabase {
            return instance ?: synchronized(this) {
                instance ?: createEncryptedDatabase(context.applicationContext).also {
                    instance = it
                }
            }
        }

        internal fun createEncryptedDatabase(
            context: Context,
            databaseName: String = DATABASE_NAME
        ): CoronaryDatabase {
            System.loadLibrary("sqlcipher")
            val databaseExists = context.getDatabasePath(databaseName).exists()
            val passphrase = DatabaseKeyManager.getOrCreatePassphrase(context, databaseExists)
            val factory = try {
                SupportOpenHelperFactory(passphrase.copyOf())
            } finally {
                passphrase.fill(0)
            }

            return Room.databaseBuilder(
                context,
                CoronaryDatabase::class.java,
                databaseName
            )
                .openHelperFactory(factory)
                .build()
        }
    }
}
