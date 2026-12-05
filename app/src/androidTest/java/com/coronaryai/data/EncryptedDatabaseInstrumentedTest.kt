package com.coronaryai.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.DataInputStream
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

        try {
            val firstDatabase = CoronaryDatabase.createEncryptedDatabase(context, databaseName)
            val insertedId = try {
                firstDatabase.caseDao().insert(
                    CaseEntity(
                        localCaseCode = "ENCRYPTION-ROUND-TRIP",
                        createdAtEpochMillis = 1_800_000_000_000L,
                        clinicalSummary = "instrumentation test only"
                    )
                )
            } finally {
                firstDatabase.close()
            }

            val databaseFile = context.getDatabasePath(databaseName)
            assertTrue("SQLCipher database file should exist after insert", databaseFile.isFile)
            val header = ByteArray(16)
            DataInputStream(FileInputStream(databaseFile)).use { input -> input.readFully(header) }
            assertFalse(
                "Database must not expose the plaintext SQLite file signature",
                String(header, Charsets.US_ASCII).startsWith("SQLite format 3")
            )

            val reopenedDatabase = CoronaryDatabase.createEncryptedDatabase(context, databaseName)
            try {
                val restored = reopenedDatabase.caseDao().findById(insertedId)
                assertEquals("ENCRYPTION-ROUND-TRIP", restored?.localCaseCode)
            } finally {
                reopenedDatabase.close()
            }
        } finally {
            context.deleteDatabase(databaseName)
        }
    }
}
