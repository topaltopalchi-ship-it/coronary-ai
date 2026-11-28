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

/**
 * Chunk-authenticated encrypted media storage.
 *
 * Each independently authenticated AES-GCM chunk can be read at an arbitrary
 * plaintext offset through [openDataSource], without creating a decrypted file.
 * The caller must still delete the camera's original plaintext recording after
 * encrypting it successfully.
 */
internal object EncryptedMediaStore {
    private const val KEY_ALIAS = "coronary_ai_media_key_v1"
    private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val HEADER_SIZE = 32
    private const val NONCE_PREFIX_SIZE = 8
    private const val TAG_SIZE = 16
    private const val NONCE_SIZE = 12
    private const val CHUNK_SIZE = 256 * 1024
    private val MAGIC = "CAIMED01".toByteArray(Charsets.US_ASCII)
    private val random = SecureRandom()

    @Throws(IOException::class, GeneralSecurityException::class)
    fun encrypt(source: File, destination: File) {
        require(source.isFile && source.length() > 0L) { "Source media file is empty or unavailable." }
        require(source.canonicalFile != destination.canonicalFile) { "Source and destination must differ." }
        require(!destination.exists()) { "Encrypted destination already exists." }
        val length = source.length()
        val chunkCount = (length + CHUNK_SIZE - 1L) / CHUNK_SIZE
        require(chunkCount <= Int.MAX_VALUE.toLong()) { "Media file is too large." }

        val noncePrefix = ByteArray(NONCE_PREFIX_SIZE).also(random::nextBytes)
        val header = ByteBuffer.allocate(HEADER_SIZE).order(ByteOrder.BIG_ENDIAN)
            .put(MAGIC)
            .putInt(1)
            .putInt(CHUNK_SIZE)
            .putLong(length)
            .put(noncePrefix)
            .array()
        val key = getOrCreateKey()
        val parent = destination.parentFile ?: throw IOException("Encrypted media directory is unavailable.")
        if (!parent.exists() && !parent.mkdirs()) throw IOException("Could not create encrypted media directory.")
        val temporary = File(parent, destination.name + ".partial")
        if (temporary.exists() && !temporary.delete()) throw IOException("Could not clear an incomplete encrypted file.")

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
                            cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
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
                    if (index.toLong() != chunkCount || totalRead != length) throw IOException("Source media changed while being encrypted.")
                    output.flush()
                }
            }
            FileOutputStream(temporary, true).use { it.fd.sync() }
            if (!temporary.renameTo(destination)) throw IOException("Could not finalize encrypted media file.")
        } finally {
            if (temporary.exists()) temporary.delete()
            noncePrefix.fill(0)
            header.fill(0)
        }
    }

    fun openDataSource(encryptedFile: File): MediaDataSource {
        require(encryptedFile.isFile && encryptedFile.length() >= HEADER_SIZE) {
            "Encrypted media file is unavailable or truncated."
        }
        return EncryptedMediaDataSource(encryptedFile, getExistingKey())
    }

    private fun getExistingKey(): SecretKey {
        val store = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        if (!store.containsAlias(KEY_ALIAS)) {
            throw GeneralSecurityException("Encrypted media key is missing; refusing to generate a replacement key.")
        }
        return store.getKey(KEY_ALIAS, null) as? SecretKey
            ?: throw GeneralSecurityException("Encrypted media key is unavailable.")
    }

    private fun getOrCreateKey(): SecretKey {
        val store = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        if (store.containsAlias(KEY_ALIAS)) {
            return store.getKey(KEY_ALIAS, null) as? SecretKey
                ?: throw GeneralSecurityException("Encrypted media key is unavailable.")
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
                .setRandomizedEncryptionRequired(false) // Nonces are unique per file: random 64-bit prefix + chunk index.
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
        private val key: SecretKey
    ) : MediaDataSource() {
        private val input = RandomAccessFile(file, "r")
        private val header: ByteArray
        private val noncePrefix: ByteArray
        private val chunkSize: Int
        private val plainLength: Long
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
                if (version != 1 || chunkSize != CHUNK_SIZE || plainLength <= 0L) {
                    throw IOException("Encrypted media header contains unsupported values.")
                }
                if (plainLength > Long.MAX_VALUE - HEADER_SIZE - TAG_SIZE) {
                    throw IOException("Encrypted media length is out of range.")
                }
                val count = 1L + (plainLength - 1L) / chunkSize
                if (count > Int.MAX_VALUE.toLong() ||
                    count > (Long.MAX_VALUE - HEADER_SIZE - plainLength) / TAG_SIZE
                ) {
                    throw IOException("Encrypted media chunk count is out of range.")
                }
                val expectedSize = HEADER_SIZE + plainLength + count * TAG_SIZE
                if (input.length() != expectedSize) throw IOException("Encrypted media file is incomplete.")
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
            val start = index.toLong() * chunkSize
            val plainChunkLength = minOf(chunkSize.toLong(), plainLength - start).toInt()
            val encryptedLength = plainChunkLength + TAG_SIZE
            val encrypted = ByteArray(encryptedLength)
            val fileOffset = HEADER_SIZE.toLong() + index.toLong() * (chunkSize + TAG_SIZE)
            input.seek(fileOffset)
            input.readFully(encrypted)
            val iv = nonce(noncePrefix, index)
            val authenticatedHeader = aad(header, index, plainChunkLength)
            val plain = try {
                val cipher = Cipher.getInstance(TRANSFORMATION)
                cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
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
                input.close()
            }
        }
    }
}
