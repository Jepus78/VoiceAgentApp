package com.personal.voiceagent.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

@Suppress("DEPRECATION")
class SecurePrefsManager(context: Context) {

    private val prefs: SharedPreferences by lazy {
        val masterKey = MasterKey.Builder(context.applicationContext)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()

        EncryptedSharedPreferences.create(
            context.applicationContext,
            PREFS_FILE_NAME,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    }

    fun getApiKey(): String = prefs.getString(KEY_API_KEY, "")?.trim().orEmpty()

    fun saveApiKey(apiKey: String) {
        prefs.edit().putString(KEY_API_KEY, apiKey.trim()).apply()
    }

    fun getWakeWord(): String =
        prefs.getString(KEY_WAKE_WORD, DEFAULT_WAKE_WORD)?.trim().orEmpty()
            .ifBlank { DEFAULT_WAKE_WORD }

    fun saveWakeWord(wakeWord: String) {
        val cleaned = wakeWord.trim().ifBlank { DEFAULT_WAKE_WORD }
        prefs.edit().putString(KEY_WAKE_WORD, cleaned).apply()
    }

    fun getModelName(): String =
        prefs.getString(KEY_MODEL_NAME, DEFAULT_MODEL_NAME)?.trim().orEmpty()
            .ifBlank { DEFAULT_MODEL_NAME }

    fun saveModelName(model: String) {
        prefs.edit().putString(KEY_MODEL_NAME, model.trim().ifBlank { DEFAULT_MODEL_NAME }).apply()
    }

    fun isLiveModeEnabled(): Boolean = prefs.getBoolean(KEY_LIVE_MODE, true)

    fun saveLiveModeEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_LIVE_MODE, enabled).apply()
    }

    fun isHandsFreeWakeLiveEnabled(): Boolean = prefs.getBoolean(KEY_HANDS_FREE_WAKE_LIVE, false)

    fun saveHandsFreeWakeLiveEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_HANDS_FREE_WAKE_LIVE, enabled).apply()
    }

    fun getLiveVoice(): String =
        prefs.getString(KEY_LIVE_VOICE, DEFAULT_LIVE_VOICE)?.trim().orEmpty()
            .ifBlank { DEFAULT_LIVE_VOICE }

    fun saveLiveVoice(voice: String) {
        prefs.edit().putString(KEY_LIVE_VOICE, voice.trim().ifBlank { DEFAULT_LIVE_VOICE }).apply()
    }

    fun getCustomVoiceId(): String = prefs.getString(KEY_CUSTOM_VOICE_ID, "")?.trim().orEmpty()

    fun saveCustomVoiceId(voiceId: String) {
        prefs.edit().putString(KEY_CUSTOM_VOICE_ID, voiceId.trim()).apply()
    }

    fun getPcTailscaleIp(): String = prefs.getString(KEY_PC_TAILSCALE_IP, "")?.trim().orEmpty()

    fun savePcTailscaleIp(ip: String) {
        prefs.edit().putString(KEY_PC_TAILSCALE_IP, ip.trim()).apply()
    }

    fun getPcTransferToken(): String =
        prefs.getString(KEY_PC_TRANSFER_TOKEN, DEFAULT_PC_TOKEN)?.trim().orEmpty()
            .ifBlank { DEFAULT_PC_TOKEN }

    fun savePcTransferToken(token: String) {
        prefs.edit().putString(KEY_PC_TRANSFER_TOKEN, token.trim().ifBlank { DEFAULT_PC_TOKEN }).apply()
    }

    companion object {
        private const val PREFS_FILE_NAME = "voice_agent_secure_prefs"
        private const val KEY_API_KEY = "gemini_api_key"
        private const val KEY_WAKE_WORD = "wake_word"
        private const val KEY_MODEL_NAME = "gemini_model_name"
        private const val KEY_LIVE_MODE = "live_mode_enabled"
        private const val KEY_HANDS_FREE_WAKE_LIVE = "hands_free_wake_live"
        private const val KEY_LIVE_VOICE = "live_voice_name"
        private const val KEY_CUSTOM_VOICE_ID = "custom_voice_id"
        private const val KEY_PC_TAILSCALE_IP = "pc_tailscale_ip"
        private const val KEY_PC_TRANSFER_TOKEN = "pc_transfer_token"

        const val DEFAULT_WAKE_WORD = "Oye Alice"
        const val DEFAULT_MODEL_NAME = "gemini-3.5-flash-lite"
        const val DEFAULT_LIVE_VOICE = "Aoede"
        const val DEFAULT_PC_TOKEN = "ALICE_PC_2026"

        val LIVE_VOICES = listOf(
            "Aoede" to "Cálida · Expresiva",
            "Orus" to "Directa · Técnica",
            "Kore" to "Clara · Ejecutiva",
            "Puck" to "Cercana · Dinámica",
            "Zephyr" to "Ágil · Brillante",
            "Fenrir" to "Firme · Energética",
            "Charon" to "Profunda · Serena",
            "Leda" to "Suave · Natural"
        )
    }
}
