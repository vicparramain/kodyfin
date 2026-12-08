package com.vesper.tv.music

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.vesper.tv.Out
import org.json.JSONObject
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * The household's YouTube Music session on the device alone, encrypted: AES-GCM with a key Android's keystore keeps
 * and never hands out (it cannot leave the TV, a backup or adb included: allowBackup is off), in the app's private
 * files. Nothing of it is logged, written anywhere else or sent but to YouTube Music. Signing out forgets both the file
 * and the key.
 */
object MusicStore {
    private const val FILE = "music-account.bin"
    private const val ALIAS = "vesper-music"

    @Volatile
    private var cached: MusicAccount? = null
    @Volatile
    private var read = false

    fun load(context: Context): MusicAccount? {
        if (read) return cached
        synchronized(this) {
            if (read) return cached
            cached = runCatching {
                val file = File(context.filesDir, FILE)
                if (!file.isFile) null else Sealed.open(file.readText(), key(create = false) ?: return@runCatching null)?.let(::parse)
            }.onFailure { Out.w("music: the account could not be read (${it.javaClass.simpleName})") }.getOrNull()
            read = true
            return cached
        }
    }

    fun save(context: Context, account: MusicAccount) {
        synchronized(this) {
            val json = JSONObject().put("cookie", account.cookie).put("visitorData", account.visitorData ?: "")
                .put("dataSyncId", account.dataSyncId ?: "").put("name", account.name ?: "").toString()
            File(context.filesDir, FILE).writeText(Sealed.seal(json, key(create = true)!!))
            cached = account
            read = true
        }
    }

    fun clear(context: Context) {
        synchronized(this) {
            File(context.filesDir, FILE).delete()
            runCatching { KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(ALIAS) }
            cached = null
            read = true
        }
    }

    private fun parse(json: String): MusicAccount? = runCatching {
        val data = JSONObject(json)
        MusicAccount(data.getString("cookie"), data.optString("visitorData").takeIf { it.isNotEmpty() },
            data.optString("dataSyncId").takeIf { it.isNotEmpty() }, data.optString("name").takeIf { it.isNotEmpty() })
    }.getOrNull()?.takeIf { MusicAuth.signedIn(it.cookie) }

    private fun key(create: Boolean): SecretKey? {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        if (!create) return null
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256).build())
        return generator.generateKey()
    }
}

/** AES-GCM sealing with a given key: the random IV first, then the text and its tag, in Base64. Pure, tested. */
object Sealed {
    private const val TAG_BITS = 128

    fun seal(text: String, key: SecretKey): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val iv = cipher.iv
        val sealed = cipher.doFinal(text.toByteArray(Charsets.UTF_8))
        return java.util.Base64.getEncoder().encodeToString(byteArrayOf(iv.size.toByte()) + iv + sealed)
    }

    /** The text, or null when it was not sealed with [key] or was changed since. */
    fun open(sealed: String, key: SecretKey): String? = runCatching {
        val bytes = java.util.Base64.getDecoder().decode(sealed)
        val ivSize = bytes[0].toInt()
        val iv = bytes.copyOfRange(1, 1 + ivSize)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
        String(cipher.doFinal(bytes.copyOfRange(1 + ivSize, bytes.size)), Charsets.UTF_8)
    }.getOrNull()
}
