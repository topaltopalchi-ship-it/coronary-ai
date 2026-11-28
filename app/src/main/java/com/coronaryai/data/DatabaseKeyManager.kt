package com.coronaryai.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.File
import java.io.FileOutputStream
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Creates a random SQLCipher passphrase and stores only its AES-GCM-wrapped form.
 * The wrapping key is non-exportable and managed by Android Keystore.
 *
 * The wrapped key file lives in noBackupFilesDir because it is device-install specific.
 * Loss of the Keystore key is a hard failure: never silently create a replacement key
 * for an existing encrypted database.
 */
internal object DatabaseKeyManager {
    private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
    private const val KEY_ALIAS = "coronary_ai_database_wrap_key_v1"
    private const val KEY_FILE_NAME = "coronary_database_passphrase.enc"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val IV_LENGTH_BYTES = 12
    private const val GCM_TAG_LENGTH_BITS = 128
    private const val PASSPHRASE_LENGTH_BYTES = 32

    private val lock = Any()
    private val secureRandom = SecureRandom()

    @Throws(GeneralSecurityException::class, java.io.IOException::class)
    fun getOrCreatePassphrase(context: Context, databaseExists: Boolean): ByteArray = synchronized(lock) {
        val keyFile = File(context.noBackupFilesDir, KEY_FILE_NAME)
        val keyStore = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }

        if (keyFile.exists()) {
            if (!keyStore.containsAlias(KEY_ALIAS)) {
                throw GeneralSecurityException(
                    "Database wrapping key is missing; refusing to replace it and risk data loss."
                )
            }
            val wrappingKey = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
                ?: throw GeneralSecurityException("Database wrapping key is unavailable.")
            decryptPassphrase(keyFile.readBytes(), wrappingKey)
        } else {
            if (databaseExists) {
                throw GeneralSecurityException(
                    "Database exists but its encrypted passphrase envelope is missing; refusing to generate a replacement."
                )
            }
            val wrappingKey = if (keyStore.containsAlias(KEY_ALIAS)) {
                keyStore.getKey(KEY_ALIAS, null) as? SecretKey
                    ?: throw GeneralSecurityException("Database wrapping key is unavailable.")
            } else {
                generateWrappingKey()
            }

            val passphrase = ByteArray(PASSPHRASE_LENGTH_BYTES).also(secureRandom::nextBytes)
            try {
                writeAtomically(keyFile, encryptPassphrase(passphrase, wrappingKey))
                passphrase
            } catch (error: Exception) {
                passphrase.fill(0)
                throw error
            }
        }
    }

    private fun generateWrappingKey(): SecretKey {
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

    private fun encryptPassphrase(passphrase: ByteArray, key: SecretKey): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val encrypted = cipher.doFinal(passphrase)
        return cipher.iv + encrypted
    }

    private fun decryptPassphrase(envelope: ByteArray, key: SecretKey): ByteArray {
        if (envelope.size <= IV_LENGTH_BYTES + GCM_TAG_LENGTH_BITS / 8) {
            throw GeneralSecurityException("Stored database key envelope is invalid.")
        }
        val iv = envelope.copyOfRange(0, IV_LENGTH_BYTES)
        val ciphertext = envelope.copyOfRange(IV_LENGTH_BYTES, envelope.size)
        return Cipher.getInstance(TRANSFORMATION).run {
            init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv))
            doFinal(ciphertext)
        }
    }

    private fun writeAtomically(destination: File, bytes: ByteArray) {
        val parent = destination.parentFile
            ?: throw java.io.IOException("Database key directory is unavailable.")
        if (!parent.exists() && !parent.mkdirs()) {
            throw java.io.IOException("Could not create database key directory.")
        }
        val temporary = File(parent, "${destination.name}.tmp")
        try {
            FileOutputStream(temporary).use { stream ->
                stream.write(bytes)
                stream.fd.sync()
            }
            if (!temporary.renameTo(destination)) {
                throw java.io.IOException("Could not securely save database key envelope.")
            }
        } finally {
            if (temporary.exists()) temporary.delete()
            bytes.fill(0)
        }
    }
}
