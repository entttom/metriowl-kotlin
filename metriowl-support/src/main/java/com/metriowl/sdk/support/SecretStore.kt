package com.metriowl.sdk.support

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.File
import java.security.KeyStore
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Where the installation secret lives. */
interface SecretStore {
    fun secret(account: String): String?

    /** Throws [SupportError.Storage] when the secret cannot be stored. */
    fun store(secret: String, account: String)

    fun removeSecret(account: String)
}

/** For tests and previews. */
class InMemorySecretStore : SecretStore {
    private val values = HashMap<String, String>()

    @Synchronized
    override fun secret(account: String): String? = values[account]

    @Synchronized
    override fun store(secret: String, account: String) {
        values[account] = secret
    }

    @Synchronized
    override fun removeSecret(account: String) {
        values.remove(account)
    }
}

/**
 * AES-256-GCM with the account as associated data: a file copied to another account does not decrypt.
 * The key comes from [keyProvider] (the Android Keystore in production).
 */
internal class SecretCipher(private val keyProvider: () -> SecretKey) {
    fun encrypt(plain: ByteArray, account: String): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, keyProvider())
        cipher.updateAAD(account.toByteArray(Charsets.UTF_8))
        val encrypted = cipher.doFinal(plain)
        val iv = cipher.iv
        return byteArrayOf(iv.size.toByte()) + iv + encrypted
    }

    fun decrypt(data: ByteArray, account: String): ByteArray {
        val ivLength = data[0].toInt() and 0xFF
        val iv = data.copyOfRange(1, 1 + ivLength)
        val encrypted = data.copyOfRange(1 + ivLength, data.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, keyProvider(), GCMParameterSpec(128, iv))
        cipher.updateAAD(account.toByteArray(Charsets.UTF_8))
        return cipher.doFinal(encrypted)
    }

    companion object {
        const val TRANSFORMATION = "AES/GCM/NoPadding"
    }
}

/**
 * The secret is encrypted with a key of the Android Keystore (never leaves the device, never part of a backup or a device
 * transfer) and written to a file in `noBackupFilesDir`, which Android does not back up either. After a restore on
 * another device the key does not exist there: the secret cannot be read, the app registers as a new installation and has
 * no access to the conversations of the old device.
 */
class KeystoreSecretStore(
    context: Context,
    private val alias: String = "com.metriowl.support.secret"
) : SecretStore {
    private val directory = File(File(context.noBackupFilesDir, "MetriOwl"), "secrets")
    private val cipher = SecretCipher(::keystoreKey)

    @Synchronized
    private fun keystoreKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (keyStore.getKey(alias, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return generator.generateKey()
    }

    private fun file(account: String): File {
        val name = MessageDigest.getInstance("SHA-256").digest(account.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
        return File(directory, "$name.bin")
    }

    @Synchronized
    override fun secret(account: String): String? {
        val file = file(account)
        if (!file.exists()) return null
        return try {
            String(cipher.decrypt(file.readBytes(), account), Charsets.UTF_8)
        } catch (_: Exception) {
            // Key gone (restore, reset of the lock screen) or file damaged: the secret is lost, register again.
            file.delete()
            null
        }
    }

    @Synchronized
    override fun store(secret: String, account: String) {
        try {
            directory.mkdirs()
            val target = file(account)
            val temporary = File(directory, target.name + ".tmp")
            temporary.writeBytes(cipher.encrypt(secret.toByteArray(Charsets.UTF_8), account))
            if (!temporary.renameTo(target)) {
                target.writeBytes(temporary.readBytes())
                temporary.delete()
            }
        } catch (error: Exception) {
            throw SupportError.Storage("The secret could not be stored.", error)
        }
    }

    @Synchronized
    override fun removeSecret(account: String) {
        file(account).delete()
    }

    private companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
    }
}
