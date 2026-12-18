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

    /**
     * Which microphone source to record the caller with.
     * 0 = Auto (tries each source until one isn't silenced), 1 = Voice recognition,
     * 2 = Mic, 3 = Voice communication, 4 = Unprocessed, 5 = Camcorder.
     * Stored under a new key: the old setting defaulted to plain Mic, which
     * Android silences during calls, so old values are deliberately not reused.
     */
    var micMode: Int
        get() = sp.getInt("micMode", 0)
        set(v) = sp.edit().putInt("micMode", v).apply()

    /** The source that last worked during a call (Auto mode tries it first). */
    var lastGoodMicSource: Int
        get() = sp.getInt("lastGoodMicSource", -1)
        set(v) = sp.edit().putInt("lastGoodMicSource", v).apply()

    /** 0 = call channel, 1 = media channel */
    var voiceChannel: Int
        get() = sp.getInt("voiceChannel", 0)
        set(v) = sp.edit().putInt("voiceChannel", v).apply()

    /** Minimum loudness counted as speech. Lower = more sensitive. */
    var sensitivity: Int
        get() = sp.getInt("speechThreshold", DEFAULT_SENSITIVITY)
        set(v) = sp.edit().putInt("speechThreshold", v.coerceIn(30, 3000)).apply()

    fun displayName(): String = myName.ifBlank { "the owner" }

    fun greetingText(): String = greeting.replace("{name}", displayName())

    companion object {
        const val DEFAULT_SENSITIVITY = 180
        const val DEFAULT_MODEL = "gemini-flash-latest"
        const val DEFAULT_ABOUT =
            "I run a gaming YouTube channel called WRONG PLAYER. I talk casually in Hinglish, " +
                "friendly and chill, I say things like 'bhai', 'haan bolo', 'koi tension nahi'."
        const val DEFAULT_GREETING =
            "हेलो! मैं {name} का AI assistant बोल रहा हूँ, {name} अभी फ़ोन नहीं उठा पा रहे। बताइए, क्या काम था?"
    }
}
