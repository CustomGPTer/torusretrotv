package uk.jj.torusretrotv.core

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Keeps network folder passwords encrypted with a key that never leaves the TV's secure key store.
 * Falls back to plain storage (still inside the app's private files) on TVs without a working key store.
 */
object Secret {
    private const val ALIAS = "torusretrotv.secret"

    private fun key(): SecretKey? = runCatching {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey) ?: KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build())
            generateKey()
        }
    }.getOrNull()

    fun seal(plain: String): String {
        if (plain.isEmpty()) return ""
        val k = key() ?: return "p:" + Base64.encodeToString(plain.toByteArray(), Base64.NO_WRAP)
        return runCatching {
            val c = Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.ENCRYPT_MODE, k)
            "k:" + Base64.encodeToString(c.iv + c.doFinal(plain.toByteArray()), Base64.NO_WRAP)
        }.getOrElse { "p:" + Base64.encodeToString(plain.toByteArray(), Base64.NO_WRAP) }
    }

    fun open(sealed: String): String = runCatching {
        when {
            sealed.startsWith("k:") -> {
                val b = Base64.decode(sealed.substring(2), Base64.NO_WRAP)
                val c = Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, b, 0, 12))
                String(c.doFinal(b, 12, b.size - 12))
            }
            sealed.startsWith("p:") -> String(Base64.decode(sealed.substring(2), Base64.NO_WRAP))
            else -> ""
        }
    }.getOrDefault("")
}
