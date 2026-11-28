package com.coronaryai.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.FileInputStream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class EncryptedDatabaseInstrumentedTest {

    @Test
    fun encryptedRoomDatabasePersistsAcrossCloseAndReopen() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val databaseName = "coronary-ai-encryption-instrumented-test.db"
        context.deleteDatabase(databaseName)

        var database: CoronaryDatabase? = null
        try {
            database = CoronaryDatabase.createEncryptedDatabase(context, databaseName)
            val insertedId = database.caseDao().insert(
                CaseEntity(
                    localCaseCode = "ENCRYPTION-ROUND-TRIP",
                    createdAtEpochMillis = 1_800_000_000_000L,
                    clinicalSummary = "instrumentation test only"
                )
            )
            database.close()
            database = null

            val databaseFile = context.getDatabasePath(databaseName)
            assertTrue("SQLCipher database file should exist after insert", databaseFile.isFile)
            val header = ByteArray(16)
            FileInputStream(databaseFile).use { input ->
                assertEquals("Expected a complete database header", header.size, input.read(header))
            }
            assertFalse(
                "Database must not expose the plaintext SQLite file signature",
                String(header, Charsets.US_ASCII).startsWith("SQLite format 3")
            )

            database = CoronaryDatabase.createEncryptedDatabase(context, databaseName)
            val restored = database.caseDao().findById(insertedId)
            assertEquals("ENCRYPTION-ROUND-TRIP", restored?.localCaseCode)
        } finally {
            database?.close()
            context.deleteDatabase(databaseName)
        }
    }
}
