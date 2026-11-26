package com.cricketai.brain.core

import android.content.Context
import android.content.SharedPreferences

/**
 * Tiny typed wrapper around [SharedPreferences] for non-secret settings.
 * The coach API key never goes here, see [SecureKeyStore].
 */
class Prefs(private val prefs: SharedPreferences) {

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

        /** Production factory using Android SharedPreferences. */
        fun fromContext(context: Context): Prefs {
            val appContext = context.applicationContext ?: context
            return Prefs(appContext.getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE))
        }

        /** Test factory using in-memory map (no Android framework). */
        fun fromBaseDir(baseDir: java.io.File): Prefs {
            return Prefs(object : SharedPreferences {
                private val map = java.util.concurrent.ConcurrentHashMap<String, Any>()

                override fun getAll() = map.toMap()
                override fun getString(key: String, defValue: String?) = map[key] as? String ?: defValue
                override fun getStringSet(key: String, defValues: Set<String>?): Set<String>? {
                    @Suppress("UNCHECKED_CAST")
                    val stored = map[key] as? Set<String>
                    return stored ?: defValues
                }
                override fun getInt(key: String, defValue: Int) = map[key] as? Int ?: defValue
                override fun getLong(key: String, defValue: Long) = map[key] as? Long ?: defValue
                override fun getFloat(key: String, defValue: Float) = map[key] as? Float ?: defValue
                override fun getBoolean(key: String, defValue: Boolean) = map[key] as? Boolean ?: defValue
                override fun contains(key: String) = map.containsKey(key)

                override fun edit(): SharedPreferences.Editor {
                    return object : SharedPreferences.Editor {
                        override fun putString(key: String, value: String?): SharedPreferences.Editor {
                            if (value == null) map.remove(key) else map[key] = value
                            return this
                        }
                        override fun putStringSet(key: String, values: Set<String>?): SharedPreferences.Editor {
                            if (values == null) map.remove(key) else map[key] = values
                            return this
                        }
                        override fun putInt(key: String, value: Int): SharedPreferences.Editor {
                            map[key] = value
                            return this
                        }
                        override fun putLong(key: String, value: Long): SharedPreferences.Editor {
                            map[key] = value
                            return this
                        }
                        override fun putFloat(key: String, value: Float): SharedPreferences.Editor {
                            map[key] = value
                            return this
                        }
                        override fun putBoolean(key: String, value: Boolean): SharedPreferences.Editor {
                            map[key] = value
                            return this
                        }
                        override fun remove(key: String): SharedPreferences.Editor {
                            map.remove(key)
                            return this
                        }
                        override fun clear(): SharedPreferences.Editor {
                            map.clear()
                            return this
                        }
                        override fun commit(): Boolean = true
                        override fun apply() {}
                    }
                }

                override fun registerOnSharedPreferenceChangeListener(
                    listener: SharedPreferences.OnSharedPreferenceChangeListener?
                ) {}
                override fun unregisterOnSharedPreferenceChangeListener(
                    listener: SharedPreferences.OnSharedPreferenceChangeListener?
                ) {}
            })
        }

        // Game state keys (updated by GameState / RewardDetector)
        const val KEY_OVERS = "game_overs"
        const val KEY_RUNS = "game_runs"
        const val KEY_WICKETS = "game_wickets"
    }
}
