package dev.devlen

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.security.GeneralSecurityException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal object AndroidKeyStoreCipher {
    private const val IV_LENGTH = 12

    fun encrypt(keyAlias: String, value: String): String {
        try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key(keyAlias, create = true))
            val ciphertext = cipher.doFinal(value.toByteArray(StandardCharsets.UTF_8))
            return Base64.encodeToString(cipher.iv + ciphertext, Base64.NO_WRAP)
        } catch (failure: GeneralSecurityException) {
            throw IOException("Could not encrypt protected data.", failure)
        }
    }

    fun decrypt(keyAlias: String, encoded: String): String {
        try {
            val payload = Base64.decode(encoded, Base64.NO_WRAP)
            if (payload.size <= IV_LENGTH) throw GeneralSecurityException("Invalid encrypted data.")
            val iv = payload.copyOfRange(0, IV_LENGTH)
            val ciphertext = payload.copyOfRange(IV_LENGTH, payload.size)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(keyAlias, create = false), GCMParameterSpec(128, iv))
            return String(cipher.doFinal(ciphertext), StandardCharsets.UTF_8)
        } catch (failure: GeneralSecurityException) {
            throw IOException("Could not decrypt protected data.", failure)
        } catch (failure: IllegalArgumentException) {
            throw IOException("Protected data is invalid.", failure)
        }
    }

    private fun key(alias: String, create: Boolean): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore")
        store.load(null)
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        if (!create) throw GeneralSecurityException("Encryption key is missing.")

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(
                alias,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build(),
        )
        return generator.generateKey()
    }
}
