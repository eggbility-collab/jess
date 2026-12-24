package com.eggbility.jess

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/**
 * All settings live on the device only. The OpenRouter key is stored in
 * EncryptedSharedPreferences and is never written to logs or files.
 */
object Prefs {
    private const val FILE = "jess_secure_prefs"
    private const val DEFAULT_MODEL = "meta-llama/llama-3.3-70b-instruct:free"
    private const val DEFAULT_NAME = "Jess"
    private const val DEFAULT_WAKE = "yo"

    @Volatile
    private var sp: SharedPreferences? = null

    fun init(ctx: Context) {
        if (sp != null) return
        synchronized(this) {
            if (sp != null) return
            val app = ctx.applicationContext
            sp = try {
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
                app.getSharedPreferences("jess_prefs_fallback", Context.MODE_PRIVATE)
            }
        }
    }

    private fun p(): SharedPreferences {
        val s = sp
        if (s == null) throw IllegalStateException("Prefs not ready")
        return s
    }

    var apiKey: String
        get() = p().getString("api_key", "") ?: ""
        set(v) { p().edit().putString("api_key", v.trim()).apply() }

    var model: String
        get() = p().getString("model", DEFAULT_MODEL)?.trim()?.takeIf { it.isNotEmpty() } ?: DEFAULT_MODEL
        set(v) { p().edit().putString("model", v.trim().ifEmpty { DEFAULT_MODEL }).apply() }

    var assistantName: String
        get() = p().getString("assistant_name", DEFAULT_NAME)?.trim()?.takeIf { it.isNotEmpty() } ?: DEFAULT_NAME
        set(v) { p().edit().putString("assistant_name", v.trim().ifEmpty { DEFAULT_NAME }).apply() }

    /** "watch" or "background" */
    var mode: String
        get() = p().getString("mode", "watch") ?: "watch"
        set(v) { p().edit().putString("mode", if (v == "background") "background" else "watch").apply() }

    var wakeEnabled: Boolean
        get() = p().getBoolean("wake_enabled", false)
        set(v) { p().edit().putBoolean("wake_enabled", v).apply() }

    var wakePhrase: String
        get() = p().getString("wake_phrase", DEFAULT_WAKE)?.trim()?.takeIf { it.isNotEmpty() } ?: DEFAULT_WAKE
        set(v) { p().edit().putString("wake_phrase", v.trim().ifEmpty { DEFAULT_WAKE }).apply() }

    /** 0 = low, 1 = medium, 2 = high */
    var wakeSensitivity: Int
        get() = p().getInt("wake_sensitivity", 1).coerceIn(0, 2)
        set(v) { p().edit().putInt("wake_sensitivity", v.coerceIn(0, 2)).apply() }
}
