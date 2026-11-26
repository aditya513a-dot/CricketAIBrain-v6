package com.cricketai.brain.core

import android.content.Context
import android.content.SharedPreferences

/**
 * Tiny typed wrapper around [SharedPreferences] for non-secret settings.
 * The coach API key never goes here, see [SecureKeyStore].
 */
class Prefs(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)

    fun getInt(key: String, fallback: Int = 0): Int = prefs.getInt(key, fallback)

    fun putInt(key: String, value: Int) {
        prefs.edit().putInt(key, value).apply()
    }

    fun getFloat(key: String, fallback: Float = 0f): Float = prefs.getFloat(key, fallback)

    fun putFloat(key: String, value: Float) {
        prefs.edit().putFloat(key, value).apply()
    }

    fun getLong(key: String, fallback: Long = 0L): Long = prefs.getLong(key, fallback)

    fun putLong(key: String, value: Long) {
        prefs.edit().putLong(key, value).apply()
    }

    fun getString(key: String, fallback: String? = null): String? = prefs.getString(key, fallback)

    fun putString(key: String, value: String?) {
        prefs.edit().putString(key, value).apply()
    }

    fun getBoolean(key: String, fallback: Boolean = false): Boolean = prefs.getBoolean(key, fallback)

    fun putBoolean(key: String, value: Boolean) {
        prefs.edit().putBoolean(key, value).apply()
    }

    fun remove(key: String) {
        prefs.edit().remove(key).apply()
    }

    fun contains(key: String): Boolean = prefs.contains(key)

    companion object {
        private const val FILE_NAME = "cricketai_prefs_v6"

        // Game state keys (updated by GameState / RewardDetector)
        const val KEY_OVERS = "game_overs"
        const val KEY_RUNS = "game_runs"
        const val KEY_WICKETS = "game_wickets"
    }
}
