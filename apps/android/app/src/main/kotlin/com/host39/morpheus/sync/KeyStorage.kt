package com.host39.morpheus.sync

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.core.content.edit
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Keeps the encryption key of one account. It is in a file, but encrypted with a key that never
 * leaves the Android Keystore, so a copy of the file opens nothing.
 */
class KeyStorage(context: Context, private val name: String) {
    private val saved = context.getSharedPreferences(name, Context.MODE_PRIVATE)
    private val keystore = KeyStore.getInstance(KEYSTORE).apply { load(null) }

    /** Null when there is none, or when the Keystore was cleared. */
    fun read(): String? {
        val text = saved.getString(KEY, null) ?: return null
        val lock = keystore.getKey(name, null) as SecretKey? ?: return null
        val sealed = Base64.decode(text, Base64.NO_WRAP)
        val cipher = Cipher.getInstance(CIPHER)
        cipher.init(Cipher.DECRYPT_MODE, lock, GCMParameterSpec(TAG_BITS, sealed, 0, NONCE_BYTES))
        return cipher.doFinal(sealed, NONCE_BYTES, sealed.size - NONCE_BYTES).decodeToString()
    }

    fun write(key: String?) {
        if (key == null) {
            saved.edit(commit = true) { remove(KEY) }
            keystore.deleteEntry(name)
            return
        }
        val cipher = Cipher.getInstance(CIPHER)
        cipher.init(Cipher.ENCRYPT_MODE, keystore.getKey(name, null) ?: createLock())
        val sealed = cipher.iv + cipher.doFinal(key.encodeToByteArray())
        val text = Base64.encodeToString(sealed, Base64.NO_WRAP)
        check(saved.edit().putString(KEY, text).commit()) { "The key could not be stored" }
    }

    private fun createLock(): SecretKey {
        val purposes = KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(name, purposes)
                .setKeySize(256)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build(),
        )
        return generator.generateKey()
    }

    private companion object {
        const val KEYSTORE = "AndroidKeyStore"
        const val CIPHER = "AES/GCM/NoPadding"
        const val NONCE_BYTES = 12
        const val TAG_BITS = 128
        const val KEY = "key"
    }
}
