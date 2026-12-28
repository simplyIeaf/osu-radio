package com.leaf.osuradio.discord

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.leaf.osuradio.utils.Logger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

object DiscordTokenStore {
    private const val TAG = "DiscordTokenStore"
    private const val PREFS = "osu_radio_discord"
    private const val KEY_DATA = "token"
    private const val KEY_IV = "iv"
    private const val KEYSTORE = "AndroidKeyStore"
    private const val ALIAS = "osu_radio_discord_token"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"

    private val state = MutableStateFlow(false)
    val connected: StateFlow<Boolean> = state

    fun refresh(context: Context) {
        state.value = load(context) != null
    }

    fun save(context: Context, token: String): Boolean = try {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val data = cipher.doFinal(token.toByteArray(Charsets.UTF_8))
        val written = prefs(context).edit()
            .putString(KEY_DATA, Base64.encodeToString(data, Base64.NO_WRAP))
            .putString(KEY_IV, Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
            .commit()
        state.value = written
        written
    } catch (e: Exception) {
        Logger.error(TAG, "Failed to store Discord token", e)
        false
    }

    fun load(context: Context): String? {
        val data = prefs(context).getString(KEY_DATA, null) ?: return null
        val iv = prefs(context).getString(KEY_IV, null) ?: return null
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP)))
            String(cipher.doFinal(Base64.decode(data, Base64.NO_WRAP)), Charsets.UTF_8)
        } catch (e: Exception) {
            Logger.error(TAG, "Failed to read Discord token", e)
            null
        }
    }

    fun clear(context: Context) {
        prefs(context).edit().clear().commit()
        try {
            KeyStore.getInstance(KEYSTORE).apply { load(null) }.deleteEntry(ALIAS)
        } catch (e: Exception) {
            Logger.error(TAG, "Failed to delete key", e)
        }
        state.value = false
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun key(): SecretKey {
        val store = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return generator.generateKey()
    }
}
