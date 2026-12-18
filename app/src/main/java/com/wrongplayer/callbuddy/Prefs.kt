package com.wrongplayer.callbuddy

import android.content.Context
import android.content.SharedPreferences

/** All user settings, stored on the phone only. */
class Prefs(context: Context) {
    private val sp: SharedPreferences =
        context.applicationContext.getSharedPreferences("callbuddy", Context.MODE_PRIVATE)

    var enabled: Boolean
        get() = sp.getBoolean("enabled", false)
        set(v) = sp.edit().putBoolean("enabled", v).apply()

    var apiKey: String
        get() = sp.getString("apiKey", "") ?: ""
        set(v) = sp.edit().putString("apiKey", v.trim()).apply()

    var model: String
        get() = sp.getString("model", DEFAULT_MODEL) ?: DEFAULT_MODEL
        set(v) = sp.edit().putString("model", v.trim().ifEmpty { DEFAULT_MODEL }).apply()

    var myName: String
        get() = sp.getString("myName", "") ?: ""
        set(v) = sp.edit().putString("myName", v.trim()).apply()

    var aboutMe: String
        get() = sp.getString("aboutMe", DEFAULT_ABOUT) ?: DEFAULT_ABOUT
        set(v) = sp.edit().putString("aboutMe", v).apply()

    var greeting: String
        get() = sp.getString("greeting", DEFAULT_GREETING) ?: DEFAULT_GREETING
        set(v) = sp.edit().putString("greeting", v).apply()

    var extraRules: String
        get() = sp.getString("extraRules", "") ?: ""
        set(v) = sp.edit().putString("extraRules", v).apply()

    /** Seconds to let the phone ring before the AI picks up. */
    var answerDelaySec: Int
        get() = sp.getInt("answerDelay", 12)
        set(v) = sp.edit().putInt("answerDelay", v.coerceIn(0, 60)).apply()

    /** 0 = MIC, 1 = VOICE_RECOGNITION, 2 = VOICE_COMMUNICATION, 3 = VOICE_CALL */
    var micSource: Int
        get() = sp.getInt("micSource", 0)
        set(v) = sp.edit().putInt("micSource", v).apply()

    /** 0 = call channel, 1 = media channel */
    var voiceChannel: Int
        get() = sp.getInt("voiceChannel", 0)
        set(v) = sp.edit().putInt("voiceChannel", v).apply()

    /** Minimum loudness counted as speech. Lower = more sensitive. */
    var sensitivity: Int
        get() = sp.getInt("sensitivity", 350)
        set(v) = sp.edit().putInt("sensitivity", v.coerceIn(50, 3000)).apply()

    fun displayName(): String = myName.ifBlank { "the owner" }

    fun greetingText(): String = greeting.replace("{name}", displayName())

    companion object {
        const val DEFAULT_MODEL = "gemini-flash-latest"
        const val DEFAULT_ABOUT =
            "I run a gaming YouTube channel called WRONG PLAYER. I talk casually in Hinglish, " +
                "friendly and chill, I say things like 'bhai', 'haan bolo', 'koi tension nahi'."
        const val DEFAULT_GREETING =
            "हेलो! मैं {name} का AI assistant बोल रहा हूँ, {name} अभी फ़ोन नहीं उठा पा रहे। बताइए, क्या काम था?"
    }
}
