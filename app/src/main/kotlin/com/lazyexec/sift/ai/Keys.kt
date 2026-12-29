package com.lazyexec.sift.ai

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.lazyexec.sift.prefs
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** API keys, encrypted with a key that never leaves the phone's Keystore. */
object Keys {
    private const val ALIAS = "sift-api-keys"

    private fun secret(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let {
            return it
        }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
            .apply {
                init(
                    KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                        .setKeySize(256)
                        .build()
                )
            }
            .generateKey()
    }

    fun set(p: Provider, key: String) {
        if (key.isBlank()) {
            prefs.edit().remove("key_${p.name}").apply()
            return
        }
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, secret()) }
        val sealed = c.iv + c.doFinal(key.trim().toByteArray())
        prefs.edit().putString("key_${p.name}", Base64.encodeToString(sealed, Base64.NO_WRAP)).apply()
    }

    fun has(p: Provider) = prefs.contains("key_${p.name}")

    fun get(p: Provider): String? = runCatching {
        val b = Base64.decode(prefs.getString("key_${p.name}", null)!!, Base64.NO_WRAP)
        val c =
            Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(Cipher.DECRYPT_MODE, secret(), GCMParameterSpec(128, b, 0, 12))
            }
        String(c.doFinal(b, 12, b.size - 12))
    }
        .getOrNull()
}
