package com.coronaryai.media

import android.media.MediaDataSource
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Chunk-authenticated encrypted media storage.
 *
 * Every media file receives a fresh random 256-bit data-encryption key. That
 * per-file key is wrapped by an Android Keystore AES-GCM key using a fresh
 * provider-generated IV. Chunk nonces are unique within the per-file key.
 * This avoids relying on a random 64-bit prefix to prevent nonce reuse across
 * many files encrypted with one long-lived data key.
 */
internal object EncryptedMediaStore {
    private const val KEY_ALIAS = "coronary_ai_media_wrapping_key_v2"
    private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val BASE_HEADER_SIZE = 32
    private const val WRAP_IV_SIZE = 12
    private const val DATA_KEY_SIZE = 32
    private const val TAG_SIZE = 16
    private const val NONCE_SIZE = 12
    private const val NONCE_PREFIX_SIZE = 8
    private const val WRAPPED_KEY_SIZE = DATA_KEY_SIZE + TAG_SIZE
    private const val HEADER_SIZE = BASE_HEADER_SIZE + WRAP_IV_SIZE + WRAPPED_KEY_SIZE
    private const val CHUNK_SIZE = 256 * 1024
    private val MAGIC = "CAIMED01".toByteArray(Charsets.US_ASCII)
    private val random = SecureRandom()

    @Throws(IOException::class, GeneralSecurityException::class)
    fun encrypt(source: File, destination: File) {
        require(source.isFile && source.length() > 0L) { "Source media file is empty or unavailable." }
        require(source.canonicalFile != destination.canonicalFile) { "Source and destination must differ." }
        require(!destination.exists()) { "Encrypted destination already exists." }
        val length = source.length()
        val chunkCount = 1L + (length - 1L) / CHUNK_SIZE
        require(chunkCount <= Int.MAX_VALUE.toLong()) { "Media file is too large." }

        val parent = destination.parentFile ?: throw IOException("Encrypted media directory is unavailable.")
        if (!parent.exists() && !parent.mkdirs()) throw IOException("Could not create encrypted media directory.")
        val temporary = File(parent, destination.name + ".partial")
        if (temporary.exists() && !temporary.delete()) throw IOException("Could not clear an incomplete encrypted file.")

        val noncePrefix = ByteArray(NONCE_PREFIX_SIZE).also(random::nextBytes)
        val dataKeyBytes = ByteArray(DATA_KEY_SIZE).also(random::nextBytes)
        val baseHeader = ByteBuffer.allocate(BASE_HEADER_SIZE).order(ByteOrder.BIG_ENDIAN)
            .put(MAGIC)
            .putInt(2)
            .putInt(CHUNK_SIZE)
            .putLong(length)
            .put(noncePrefix)
            .array()
        val wrappingCipher = try {
            Cipher.getInstance(TRANSFORMATION).apply {
                init(Cipher.ENCRYPT_MODE, getOrCreateWrappingKey())
                updateAAD(baseHeader)
            }
        } catch (error: Exception) {
            dataKeyBytes.fill(0)
            noncePrefix.fill(0)
            baseHeader.fill(0)
            throw error
        }
        val wrapIv = wrappingCipher.iv
        if (wrapIv == null || wrapIv.size != WRAP_IV_SIZE) {
            dataKeyBytes.fill(0)
            noncePrefix.fill(0)
            baseHeader.fill(0)
            throw GeneralSecurityException("Android Keystore returned an invalid key-wrapping IV.")
        }
        val wrappedDataKey = try {
            wrappingCipher.doFinal(dataKeyBytes)
        } catch (error: Exception) {
            dataKeyBytes.fill(0)
            noncePrefix.fill(0)
            baseHeader.fill(0)
            wrapIv.fill(0)
            throw error
        }
        if (wrappedDataKey.size != WRAPPED_KEY_SIZE) {
            dataKeyBytes.fill(0)
            noncePrefix.fill(0)
            baseHeader.fill(0)
            wrapIv.fill(0)
            wrappedDataKey.fill(0)
            throw GeneralSecurityException("Unexpected wrapped media-key length.")
        }
        val header = ByteBuffer.allocate(HEADER_SIZE)
            .put(baseHeader)
            .put(wrapIv)
            .put(wrappedDataKey)
            .array()
        try {
            BufferedInputStream(FileInputStream(source)).use { input ->
                BufferedOutputStream(FileOutputStream(temporary)).use { output ->
                    output.write(header)
                    val chunk = ByteArray(CHUNK_SIZE)
                    var index = 0
                    var totalRead = 0L
                    while (true) {
                        var count = 0
                        while (count < chunk.size) {
                            val read = input.read(chunk, count, chunk.size - count)
                            if (read < 0) break
                            count += read
                        }
                        if (count == 0) break
                        val iv = nonce(noncePrefix, index)
                        val authenticatedHeader = aad(header, index, count)
                        try {
                            val cipher = Cipher.getInstance(TRANSFORMATION)
                            cipher.init(
                                Cipher.ENCRYPT_MODE,
                                SecretKeySpec(dataKeyBytes, "AES"),
                                GCMParameterSpec(128, iv)
                            )
                            cipher.updateAAD(authenticatedHeader)
                            val encryptedChunk = cipher.doFinal(chunk, 0, count)
                            try {
                                output.write(encryptedChunk)
                            } finally {
                                encryptedChunk.fill(0)
                            }
                        } finally {
                            iv.fill(0)
                            authenticatedHeader.fill(0)
                            chunk.fill(0, 0, count)
                        }
                        totalRead += count
                        index++
                    }
                    if (index.toLong() != chunkCount || totalRead != length) {
                        throw IOException("Source media changed while being encrypted.")
                    }
                    output.flush()
                }
            }
            FileOutputStream(temporary, true).use { it.fd.sync() }
            if (!temporary.renameTo(destination)) throw IOException("Could not finalize encrypted media file.")
        } finally {
            if (temporary.exists()) temporary.delete()
            dataKeyBytes.fill(0)
            noncePrefix.fill(0)
            baseHeader.fill(0)
            wrapIv.fill(0)
            wrappedDataKey.fill(0)
            header.fill(0)
        }
    }

    /**
     * Authenticates and decrypts a complete encrypted media file into a new
     * caller-owned destination. Callers must keep the plaintext destination
     * in app-private storage and securely remove it after the required task.
     */
    fun decryptToFile(encryptedFile: File, destination: File) {
        require(destination.canonicalFile != encryptedFile.canonicalFile) {
            "Encrypted source and plaintext destination must differ."
        }
        require(!destination.exists()) { "Plaintext destination already exists." }
        val parent = destination.parentFile ?: throw IOException("Plaintext destination directory is unavailable.")
        if (!parent.exists() && !parent.mkdirs()) throw IOException("Could not create plaintext destination directory.")
        val temporary = File(parent, destination.name + ".partial")
        if (temporary.exists() && !temporary.delete()) throw IOException("Could not clear an incomplete plaintext file.")

        val source = openDataSource(encryptedFile)
        try {
            val length = source.size
            if (length <= 0L) throw IOException("Encrypted media contains no plaintext.")
            BufferedOutputStream(FileOutputStream(temporary)).use { output ->
                val buffer = ByteArray(CHUNK_SIZE)
                var position = 0L
                try {
                    while (position < length) {
                        val wanted = minOf(buffer.size.toLong(), length - position).toInt()
                        val count = source.readAt(position, buffer, 0, wanted)
                        if (count <= 0) throw IOException("Encrypted media ended before its declared length.")
                        output.write(buffer, 0, count)
                        buffer.fill(0, 0, count)
                        position += count
                    }
                    output.flush()
                } finally {
                    buffer.fill(0)
                }
            }
            FileOutputStream(temporary, true).use { it.fd.sync() }
            if (!temporary.renameTo(destination)) throw IOException("Could not publish decrypted file.")
        } finally {
            source.close()
            if (temporary.exists()) temporary.delete()
        }
    }

    fun openDataSource(encryptedFile: File): MediaDataSource {
        require(encryptedFile.isFile && encryptedFile.length() >= HEADER_SIZE) {
            "Encrypted media file is unavailable or truncated."
        }
        return EncryptedMediaDataSource(encryptedFile, getExistingWrappingKey())
    }

    private fun getExistingWrappingKey(): SecretKey {
        val store = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        if (!store.containsAlias(KEY_ALIAS)) {
            throw GeneralSecurityException("Media key-wrapping key is missing; refusing to generate a replacement key.")
        }
        return store.getKey(KEY_ALIAS, null) as? SecretKey
            ?: throw GeneralSecurityException("Media key-wrapping key is unavailable.")
    }

    private fun getOrCreateWrappingKey(): SecretKey {
        val store = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        if (store.containsAlias(KEY_ALIAS)) {
            return store.getKey(KEY_ALIAS, null) as? SecretKey
                ?: throw GeneralSecurityException("Media key-wrapping key is unavailable.")
        }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return generator.generateKey()
    }

    private fun nonce(prefix: ByteArray, index: Int): ByteArray =
        ByteBuffer.allocate(NONCE_SIZE).order(ByteOrder.BIG_ENDIAN).put(prefix).putInt(index).array()

    private fun aad(header: ByteArray, index: Int, plainLength: Int): ByteArray =
        ByteBuffer.allocate(header.size + 8).order(ByteOrder.BIG_ENDIAN)
            .put(header).putInt(index).putInt(plainLength).array()

    private class EncryptedMediaDataSource(
        file: File,
        private val wrappingKey: SecretKey
    ) : MediaDataSource() {
        private val input = RandomAccessFile(file, "r")
        private val header: ByteArray
        private val noncePrefix: ByteArray
        private val chunkSize: Int
        private val plainLength: Long
        private var dataKeyBytes: ByteArray? = null
        private var cachedIndex = -1
        private var cachedChunk: ByteArray? = null
        private var closed = false

        init {
            try {
                if (input.length() < HEADER_SIZE) throw IOException("Encrypted media header is truncated.")
                header = ByteArray(HEADER_SIZE).also { input.readFully(it) }
                val parsed = ByteBuffer.wrap(header).order(ByteOrder.BIG_ENDIAN)
                val magic = ByteArray(MAGIC.size).also(parsed::get)
                if (!magic.contentEquals(MAGIC)) throw IOException("Encrypted media format is not recognized.")
                val version = parsed.int
                chunkSize = parsed.int
                plainLength = parsed.long
                noncePrefix = ByteArray(NONCE_PREFIX_SIZE).also(parsed::get)
                if (version != 2 || chunkSize != CHUNK_SIZE || plainLength <= 0L) {
                    throw IOException("Encrypted media header contains unsupported values.")
                }
                val count = 1L + (plainLength - 1L) / chunkSize
                if (count > Int.MAX_VALUE.toLong() ||
                    count > (Long.MAX_VALUE - HEADER_SIZE - plainLength) / TAG_SIZE
                ) {
                    throw IOException("Encrypted media chunk count is out of range.")
                }
                val expectedSize = HEADER_SIZE + plainLength + count * TAG_SIZE
                if (input.length() != expectedSize) throw IOException("Encrypted media file is incomplete.")

                val baseHeader = header.copyOfRange(0, BASE_HEADER_SIZE)
                val wrapIv = header.copyOfRange(BASE_HEADER_SIZE, BASE_HEADER_SIZE + WRAP_IV_SIZE)
                val wrappedKey = header.copyOfRange(BASE_HEADER_SIZE + WRAP_IV_SIZE, HEADER_SIZE)
                val rawDataKey = try {
                    val cipher = Cipher.getInstance(TRANSFORMATION)
                    cipher.init(Cipher.DECRYPT_MODE, wrappingKey, GCMParameterSpec(128, wrapIv))
                    cipher.updateAAD(baseHeader)
                    cipher.doFinal(wrappedKey)
                } catch (error: GeneralSecurityException) {
                    throw IOException("Media key authentication failed; file cannot be opened.", error)
                } finally {
                    baseHeader.fill(0)
                    wrapIv.fill(0)
                    wrappedKey.fill(0)
                }
                try {
                    if (rawDataKey.size != DATA_KEY_SIZE) {
                        throw IOException("Unwrapped media key has an invalid length.")
                    }
                    dataKeyBytes = rawDataKey
                } catch (error: Exception) {
                    rawDataKey.fill(0)
                    throw error
                }
            } catch (error: Exception) {
                input.close()
                throw error
            }
        }

        @Synchronized
        override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
            check(!closed) { "Encrypted media source is closed." }
            if (position < 0L || offset < 0 || size < 0 || offset > buffer.size - size) {
                throw IllegalArgumentException("Invalid encrypted media read range.")
            }
            if (size == 0) return 0
            if (position >= plainLength) return -1
            val wanted = minOf(size.toLong(), plainLength - position).toInt()
            var copied = 0
            while (copied < wanted) {
                val absolute = position + copied
                val index = (absolute / chunkSize).toInt()
                val inChunk = (absolute % chunkSize).toInt()
                val chunk = loadChunk(index)
                val count = minOf(wanted - copied, chunk.size - inChunk)
                if (count <= 0) throw IOException("Encrypted media chunk has an invalid length.")
                System.arraycopy(chunk, inChunk, buffer, offset + copied, count)
                copied += count
            }
            return copied
        }

        private fun loadChunk(index: Int): ByteArray {
            if (cachedIndex == index) return cachedChunk ?: throw IOException("Cached media chunk is unavailable.")
            cachedChunk?.fill(0)
            cachedChunk = null
            cachedIndex = -1
            val start = index.toLong() * chunkSize
            val plainChunkLength = minOf(chunkSize.toLong(), plainLength - start).toInt()
            val encryptedLength = plainChunkLength + TAG_SIZE
            val encrypted = ByteArray(encryptedLength)
            val iv = nonce(noncePrefix, index)
            val authenticatedHeader = aad(header, index, plainChunkLength)
            val plain = try {
                val fileOffset = HEADER_SIZE.toLong() + index.toLong() * (chunkSize + TAG_SIZE)
                input.seek(fileOffset)
                input.readFully(encrypted)
                val cipher = Cipher.getInstance(TRANSFORMATION)
                val keyBytes = dataKeyBytes ?: throw IOException("Media data key is unavailable.")
                cipher.init(
                    Cipher.DECRYPT_MODE,
                    SecretKeySpec(keyBytes, "AES"),
                    GCMParameterSpec(128, iv)
                )
                cipher.updateAAD(authenticatedHeader)
                cipher.doFinal(encrypted)
            } catch (error: GeneralSecurityException) {
                throw IOException("Encrypted media integrity check failed.", error)
            } finally {
                encrypted.fill(0)
                iv.fill(0)
                authenticatedHeader.fill(0)
            }
            cachedIndex = index
            cachedChunk = plain
            return plain
        }

        override fun getSize(): Long = plainLength

        @Synchronized
        override fun close() {
            if (!closed) {
                closed = true
                cachedChunk?.fill(0)
                cachedChunk = null
                noncePrefix.fill(0)
                header.fill(0)
                dataKeyBytes?.fill(0)
                dataKeyBytes = null
                input.close()
            }
        }
    }
}
