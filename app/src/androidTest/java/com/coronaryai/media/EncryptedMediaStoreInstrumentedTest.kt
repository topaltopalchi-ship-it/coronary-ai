package com.coronaryai.media

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.io.RandomAccessFile
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import kotlin.random.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
                file.seek(92L + 10L)
                val value = file.readByte()
                file.seek(92L + 10L)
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

    @Test
    fun separateFilesReceiveDifferentDataEncryptionKeys() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val source = File(context.cacheDir, "media-key-separation-source.bin")
        val firstFile = File(context.cacheDir, "media-key-separation-first.enc")
        val secondFile = File(context.cacheDir, "media-key-separation-second.enc")
        source.delete()
        firstFile.delete()
        secondFile.delete()
        try {
            source.writeBytes(ByteArray(4096) { (it % 239).toByte() })
            EncryptedMediaStore.encrypt(source, firstFile)
            EncryptedMediaStore.encrypt(source, secondFile)

            val firstKey = unwrapPerFileKey(firstFile)
            val secondKey = unwrapPerFileKey(secondFile)
            try {
                assertEquals(32, firstKey.size)
                assertEquals(32, secondKey.size)
                assertFalse(
                    "Each encrypted file must use an independent random data key.",
                    firstKey.contentEquals(secondKey)
                )
            } finally {
                firstKey.fill(0)
                secondKey.fill(0)
            }
        } finally {
            source.delete()
            firstFile.delete()
            secondFile.delete()
        }
    }

    @Test
    fun closedDataSourceRejectsFurtherReads() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val source = File(context.cacheDir, "media-close-source.bin")
        val encrypted = File(context.cacheDir, "media-close-test.enc")
        source.delete()
        encrypted.delete()
        try {
            source.writeBytes(ByteArray(8192) { (it % 197).toByte() })
            EncryptedMediaStore.encrypt(source, encrypted)
            val data = EncryptedMediaStore.openDataSource(encrypted)
            val firstRead = ByteArray(32)
            assertEquals(32, data.readAt(0L, firstRead, 0, firstRead.size))
            data.close()
            assertThrows(IllegalStateException::class.java) {
                data.readAt(0L, ByteArray(1), 0, 1)
            }
        } finally {
            source.delete()
            encrypted.delete()
        }
    }

    @Test
    fun truncatedEncryptedMediaIsRejectedBeforeReading() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val source = File(context.cacheDir, "media-truncated-source.bin")
        val encrypted = File(context.cacheDir, "media-truncated-test.enc")
        source.delete()
        encrypted.delete()
        try {
            source.writeBytes(ByteArray(8192) { (it % 181).toByte() })
            EncryptedMediaStore.encrypt(source, encrypted)
            RandomAccessFile(encrypted, "rw").use { file ->
                file.setLength(file.length() - 1L)
            }
            assertThrows(java.io.IOException::class.java) {
                EncryptedMediaStore.openDataSource(encrypted)
            }
        } finally {
            source.delete()
            encrypted.delete()
        }
    }

    private fun unwrapPerFileKey(file: File): ByteArray {
        val header = ByteArray(92)
        RandomAccessFile(file, "r").use { it.readFully(header) }
        val baseHeader = header.copyOfRange(0, 32)
        val wrapIv = header.copyOfRange(32, 44)
        val wrappedKey = header.copyOfRange(44, 92)
        try {
            val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            val wrappingKey = keyStore.getKey("coronary_ai_media_wrapping_key_v2", null)
                ?: throw AssertionError("Media key-wrapping key is missing.")
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, wrappingKey, GCMParameterSpec(128, wrapIv))
            cipher.updateAAD(baseHeader)
            return cipher.doFinal(wrappedKey)
        } finally {
            header.fill(0)
            baseHeader.fill(0)
            wrapIv.fill(0)
            wrappedKey.fill(0)
        }
    }


    @Test
    fun decryptToFileRestoresAuthenticatedPlaintext() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val source = File(context.cacheDir, "media-decrypt-source.bin")
        val encrypted = File(context.cacheDir, "media-decrypt-source.caim")
        val restored = File(context.cacheDir, "media-decrypt-restored.bin")
        val expected = ByteArray(700_123).also { Random(947).nextBytes(it) }
        try {
            source.writeBytes(expected)
            EncryptedMediaStore.encrypt(source, encrypted)
            EncryptedMediaStore.decryptToFile(encrypted, restored)
            assertArrayEquals(expected, restored.readBytes())
        } finally {
            source.delete()
            encrypted.delete()
            restored.delete()
        }
    }

    @Test
    fun decryptToFileRejectsTamperedCiphertextAndRemovesPartialOutput() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val source = File(context.cacheDir, "media-decrypt-tamper-source.bin")
        val encrypted = File(context.cacheDir, "media-decrypt-tamper-source.caim")
        val restored = File(context.cacheDir, "media-decrypt-tamper-restored.bin")
        try {
            source.writeBytes(ByteArray(4096) { (it % 233).toByte() })
            EncryptedMediaStore.encrypt(source, encrypted)
            RandomAccessFile(encrypted, "rw").use { file ->
                file.seek(file.length() - 1L)
                val value = file.readByte()
                file.seek(file.length() - 1L)
                file.writeByte(value.toInt() xor 0x01)
            }
            assertThrows(java.io.IOException::class.java) {
                EncryptedMediaStore.decryptToFile(encrypted, restored)
            }
            assertFalse(restored.exists())
            assertFalse(File(restored.parentFile, restored.name + ".partial").exists())
        } finally {
            source.delete()
            encrypted.delete()
            restored.delete()
        }
    }

}
