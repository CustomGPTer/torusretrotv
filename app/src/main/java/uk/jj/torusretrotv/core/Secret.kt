package uk.jj.torusretrotv.core

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Keeps network folder passwords encrypted with a key that never leaves the TV's secure key store.
 *
 * Where the key store doesn't work, a password is never written down in a readable form: it's kept in memory for
 * this session only ("s:"), and the TV asks for it again after a restart. Older copies stored readably ("p:") are
 * re-sealed as soon as the key store works ([needsResealing]).
 */
object Secret {
    private const val ALIAS = "torusretrotv.secret"
    private val session = ConcurrentHashMap<String, String>()

    private fun key(): SecretKey? = runCatching {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey) ?: KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build())
            generateKey()
        }
    }.getOrNull()

    private fun sealWithKey(plain: String): String? {
        val k = key() ?: return null
        return runCatching {
            val c = Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.ENCRYPT_MODE, k)
            "k:" + Base64.encodeToString(c.iv + c.doFinal(plain.toByteArray()), Base64.NO_WRAP)
        }.getOrNull()
    }

    fun seal(plain: String): String {
        if (plain.isEmpty()) return ""
        sealWithKey(plain)?.let { return it }
        // No working key store: this session only, never on disk.
        val id = UUID.randomUUID().toString()
        session[id] = plain
        return "s:$id"
    }

    /** The password, or null when it can't be had (the key changed, or a session-only password after a restart): ask again. */
    fun openOrNull(sealed: String): String? = runCatching {
        when {
            sealed.isEmpty() -> ""
            sealed.startsWith("k:") -> {
                val b = Base64.decode(sealed.substring(2), Base64.NO_WRAP)
                val c = Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, b, 0, 12))
                String(c.doFinal(b, 12, b.size - 12))
            }
            sealed.startsWith("s:") -> session[sealed.substring(2)]
            sealed.startsWith("x:") -> String(Base64.decode(sealed.substring(2), Base64.NO_WRAP))
            sealed.startsWith("p:") -> String(Base64.decode(sealed.substring(2), Base64.NO_WRAP))
            else -> null
        }
    }.getOrNull()

    fun open(sealed: String): String = openOrNull(sealed) ?: ""

    /** A stored password that's readable (from an older version) and should be sealed with the key store now. */
    fun needsResealing(sealed: String) = sealed.startsWith("p:")

    /** Re-seals an old readable password; null if the key store still doesn't work (then it's dropped from disk instead). */
    fun reseal(sealed: String): String? = openOrNull(sealed)?.let { sealWithKey(it) }

    /**
     * For handing to the game's own process (same app, never stored): key-sealed passwords pass as they are; a
     * session-only one has to travel with the game because the other process can't see this one's memory.
     */
    fun forGame(sealed: String): String = if (sealed.startsWith("s:")) (session[sealed.substring(2)]?.let { "x:" + Base64.encodeToString(it.toByteArray(), Base64.NO_WRAP) } ?: "") else sealed
}
