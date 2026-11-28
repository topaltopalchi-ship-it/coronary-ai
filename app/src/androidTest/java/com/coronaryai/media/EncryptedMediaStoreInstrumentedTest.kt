package com.coronaryai.media

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.io.RandomAccessFile
import kotlin.random.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class EncryptedMediaStoreInstrumentedTest {
    @Test
    fun encryptedMediaSupportsRandomAccessAndAuthenticatesChunks() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val source = File(context.cacheDir, "media-encryption-source.bin")
        val encrypted = File(context.cacheDir, "media-encryption-test.enc")
        val original = ByteArray(700_123).also { Random(731).nextBytes(it) }
        source.delete()
        encrypted.delete()
        try {
            source.writeBytes(original)
            EncryptedMediaStore.encrypt(source, encrypted)
            assertTrue(encrypted.isFile)
            assertNotEquals(
                "Encrypted output must not equal the original plaintext",
                original.toList(),
                encrypted.readBytes().toList()
            )

            EncryptedMediaStore.openDataSource(encrypted).use { data ->
                assertEquals(original.size.toLong(), data.size)
                val positions = listOf(0, 17, 256 * 1024 - 23, 256 * 1024 + 11, original.size - 64)
                positions.forEach { position ->
                    val count = minOf(64, original.size - position)
                    val actual = ByteArray(count)
                    assertEquals(count, data.readAt(position.toLong(), actual, 0, count))
                    assertArrayEquals(original.copyOfRange(position, position + count), actual)
                }
            }

            RandomAccessFile(encrypted, "rw").use { file ->
                file.seek(32L + 10L)
                val value = file.readByte()
                file.seek(32L + 10L)
                file.writeByte(value.toInt() xor 0x01)
            }
            EncryptedMediaStore.openDataSource(encrypted).use { data ->
                assertThrows(java.io.IOException::class.java) {
                    data.readAt(0L, ByteArray(32), 0, 32)
                }
            }
        } finally {
            source.delete()
            encrypted.delete()
        }
    }
    @Test
    fun wrappedPerFileKeyIsAuthenticatedBeforeMediaCanBeRead() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val source = File(context.cacheDir, "media-key-source.bin")
        val encrypted = File(context.cacheDir, "media-key-test.enc")
        source.delete()
        encrypted.delete()
        try {
            source.writeBytes(ByteArray(1024) { (it % 251).toByte() })
            EncryptedMediaStore.encrypt(source, encrypted)

            // Header layout: 32-byte authenticated metadata, 12-byte wrap IV,
            // then the 48-byte AES-GCM-wrapped 256-bit per-file key.
            RandomAccessFile(encrypted, "rw").use { file ->
                val wrappedKeyOffset = 32L + 12L
                file.seek(wrappedKeyOffset + 3L)
                val value = file.readByte()
                file.seek(wrappedKeyOffset + 3L)
                file.writeByte(value.toInt() xor 0x40)
            }

            assertThrows(java.io.IOException::class.java) {
                EncryptedMediaStore.openDataSource(encrypted)
            }
        } finally {
            source.delete()
            encrypted.delete()
        }
    }

}
