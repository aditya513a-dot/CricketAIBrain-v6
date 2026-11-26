package com.cricketai.brain.core

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/**
 * Encrypted storage for the optional coach API key (AES-256-GCM via the
 * Android Keystore). The key never enters the APK, the repo, BuildConfig or
 * the log buffer.
 */
class SecureKeyStore(context: Context) {

    private val appContext: Context = context.applicationContext ?: context
    private val prefs: SharedPreferences? = openEncryptedPrefs(appContext)

    /** @return true when the key was stored. Blank keys are rejected. */
    fun saveCoachKey(key: String): Boolean {
        val trimmed = key.trim()
        if (trimmed.isEmpty()) {
            LogBuffer.w(TAG, "blank coach key ignored")
            return false
        }
        val store = prefs
        if (store == null) {
            LogBuffer.e(TAG, "secure store unavailable, coach key not saved")
            return false
        }
        return try {
            store.edit().putString(KEY_COACH, trimmed).apply()
            true
        } catch (t: Throwable) {
            // Never include the key itself in the message.
            LogBuffer.e(TAG, "could not store coach key", t)
            false
        }
    }

    fun getCoachKey(): String? {
        val store = prefs ?: return null
        return try {
            store.getString(KEY_COACH, null)?.takeIf { it.isNotBlank() }
        } catch (t: Throwable) {
            LogBuffer.e(TAG, "could not read coach key", t)
            null
        }
    }

    fun hasCoachKey(): Boolean = getCoachKey() != null

    fun clear(): Boolean {
        val store = prefs ?: return false
        return try {
            store.edit().clear().apply()
            true
        } catch (t: Throwable) {
            LogBuffer.e(TAG, "could not clear secure store", t)
            false
        }
    }

    companion object {
        private const val TAG = "SecureKeyStore"
        private const val FILE_NAME = "cricketai_secure_v6"
        private const val KEY_COACH = "coach_api_key"

        private fun openEncryptedPrefs(context: Context): SharedPreferences? = try {
            val masterKey = MasterKey.Builder(context)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            EncryptedSharedPreferences.create(
                context,
                FILE_NAME,
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
        } catch (t: Throwable) {
            LogBuffer.e(TAG, "encrypted preferences unavailable", t)
            null
        }
    }
}
