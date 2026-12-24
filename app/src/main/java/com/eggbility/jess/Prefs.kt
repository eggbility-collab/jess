package com.eggbility.jess

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * All settings live on the device only. The OpenRouter key is stored in
 * EncryptedSharedPreferences and is never written to logs, files or plaintext preferences.
 *
 * If encrypted storage cannot be opened, settings (including the key) are kept in memory
 * for the current session only. The user is told clearly. Plaintext is never written.
 */
object Prefs {
    private const val FILE = "jess_secure_prefs"
    private const val LEGACY_FILE = "jess_prefs_fallback"

    @Volatile
    private var sp: SharedPreferences? = null

    @Volatile
    private var appContext: Context? = null

    /** Non-null when encrypted storage failed and memory-only mode is active. */
    @Volatile
    var storageError: String? = null
        private set

    /** Session-only store, used only when encrypted storage is not available. */
    private val mem = ConcurrentHashMap<String, Any>()

    fun init(ctx: Context) {
        if (sp != null) return
        synchronized(this) {
            if (sp != null) return
            val app = ctx.applicationContext
            appContext = app
            val opened = try {
                val key = MasterKey.Builder(app)
                    .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                    .build()
                EncryptedSharedPreferences.create(
                    app,
                    FILE,
                    key,
                    EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                    EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
                )
            } catch (e: Exception) {
                null
            }
            sp = opened
            if (opened != null) {
                storageError = null
                migrateLegacy(app, opened)
                migrateOldDefaults(opened)
                // Keep settings entered during a memory-only session, if any.
                if (mem.isNotEmpty()) {
                    try {
                        val ed = opened.edit()
                        for ((k, v) in mem) {
                            when (v) {
                                is String -> ed.putString(k, v)
                                is Boolean -> ed.putBoolean(k, v)
                                is Int -> ed.putInt(k, v)
                            }
                        }
                        if (ed.commit()) mem.clear()
                    } catch (e: Exception) {
                    }
                }
            } else {
                storageError = app.getString(R.string.secure_storage_error)
            }
        }
    }

    val isMemoryOnly: Boolean
        get() = sp == null

    /** Move an old plaintext fallback file into encrypted storage, then delete it. */
    private fun migrateLegacy(app: Context, secure: SharedPreferences) {
        val legacyFile = File(app.applicationInfo.dataDir, "shared_prefs/$LEGACY_FILE.xml")
        if (!legacyFile.exists()) return
        val legacy = try {
            app.getSharedPreferences(LEGACY_FILE, Context.MODE_PRIVATE)
        } catch (e: Exception) {
            null
        }
        val entries = try {
            legacy?.all.orEmpty()
        } catch (e: Exception) {
            emptyMap<String, Any?>()
        }
        val clean = PrefsLogic.migrateLegacyEntries(entries)
        val ok = try {
            val ed = secure.edit()
            for ((k, v) in clean) {
                when (v) {
                    is String -> ed.putString(k, v)
                    is Boolean -> ed.putBoolean(k, v)
                    is Int -> ed.putInt(k, v)
                }
            }
            ed.commit()
        } catch (e: Exception) {
            false
        }
        if (PrefsLogic.shouldDeleteLegacyFile(hasLegacy = true, migratedAllOk = ok)) {
            try {
                legacy?.edit()?.clear()?.commit()
            } catch (e: Exception) {
            }
            try {
                app.deleteSharedPreferences(LEGACY_FILE)
            } catch (e: Exception) {
            }
            try {
                legacyFile.delete()
            } catch (e: Exception) {
            }
        }
    }

    /** Move old default name and dead/invalid model values to the new defaults. */
    private fun migrateOldDefaults(secure: SharedPreferences) {
        try {
            val storedName = secure.getString("assistant_name", null)
            if (storedName != null) {
                val fixed = PrefsLogic.sanitizeAssistantName(storedName)
                if (fixed != storedName) secure.edit().putString("assistant_name", fixed).apply()
            }
            val storedModel = secure.getString("model", null)
            if (storedModel != null) {
                val fixed = Models.sanitizeModel(storedModel)
                if (fixed != storedModel) secure.edit().putString("model", fixed).apply()
            }
        } catch (e: Exception) {
        }
    }

    // ---- storage helpers ----

    private fun rawString(key: String, def: String): String {
        val s = sp
        return if (s != null) {
            try {
                s.getString(key, def) ?: def
            } catch (e: Exception) {
                def
            }
        } else {
            (mem[key] as? String) ?: def
        }
    }

    private fun rawBool(key: String, def: Boolean): Boolean {
        val s = sp
        return if (s != null) {
            try {
                s.getBoolean(key, def)
            } catch (e: Exception) {
                def
            }
        } else {
            (mem[key] as? Boolean) ?: def
        }
    }

    private fun rawInt(key: String, def: Int): Int {
        val s = sp
        return if (s != null) {
            try {
                s.getInt(key, def)
            } catch (e: Exception) {
                def
            }
        } else {
            (mem[key] as? Int) ?: def
        }
    }

    private fun putString(key: String, value: String) {
        val s = sp
        if (s != null) {
            try {
                s.edit().putString(key, value).apply()
            } catch (e: Exception) {
            }
        } else {
            mem[key] = value
        }
    }

    private fun putBool(key: String, value: Boolean) {
        val s = sp
        if (s != null) {
            try {
                s.edit().putBoolean(key, value).apply()
            } catch (e: Exception) {
            }
        } else {
            mem[key] = value
        }
    }

    private fun putInt(key: String, value: Int) {
        val s = sp
        if (s != null) {
            try {
                s.edit().putInt(key, value).apply()
            } catch (e: Exception) {
            }
        } else {
            mem[key] = value
        }
    }

    // ---- settings ----

    /** OpenRouter key. In memory only when encrypted storage is unavailable. Never logged. */
    var apiKey: String
        get() = rawString("api_key", "").trim()
        set(v) { putString("api_key", v.trim()) }

    var model: String
        get() = Models.sanitizeModel(rawString("model", Models.DEFAULT_MODEL))
        set(v) { putString("model", Models.sanitizeModel(v)) }

    var assistantName: String
        get() = PrefsLogic.sanitizeAssistantName(rawString("assistant_name", ""))
        set(v) { putString("assistant_name", PrefsLogic.sanitizeAssistantName(v)) }

    /** "watch" or "background" */
    var mode: String
        get() = PrefsLogic.sanitizeMode(rawString("mode", "watch"))
        set(v) { putString("mode", PrefsLogic.sanitizeMode(v)) }

    var wakeEnabled: Boolean
        get() = rawBool("wake_enabled", false)
        set(v) { putBool("wake_enabled", v) }

    var wakePhrase: String
        get() = rawString("wake_phrase", "yo").trim().ifEmpty { "yo" }
        set(v) { putString("wake_phrase", v.trim().ifEmpty { "yo" }) }

    /** 0 = low, 1 = medium, 2 = high */
    var wakeSensitivity: Int
        get() = PrefsLogic.sanitizeSensitivity(rawInt("wake_sensitivity", 1))
        set(v) { putInt("wake_sensitivity", PrefsLogic.sanitizeSensitivity(v)) }

    /** True after the first-run notification permission prompt was shown. */
    var notificationsAsked: Boolean
        get() = rawBool("notifications_asked", false)
        set(v) { putBool("notifications_asked", v) }
}
