package com.wrongplayer.callbuddy

import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL

/** Tiny client for Google's Gemini API (free tier key from aistudio.google.com). */
class GeminiClient(private val apiKey: String, private val model: String) {

    data class Turn(val heard: String, val reply: String, val endCall: Boolean)

    class ApiException(message: String) : Exception(message)

    /** Conversation so far, as Gemini "contents" entries (text only, to keep requests small). */
    private val history = JSONArray()

    private var useThinkingOff = true

    fun addModelLine(text: String) {
        history.put(content("model", JSONArray().put(JSONObject().put("text", text))))
    }

    /**
     * Sends the caller's latest audio (or a text note when there is no audio)
     * and returns what the assistant should say.
     */
    fun nextTurn(systemPrompt: String, pcm16k: ShortArray?, note: String?): Turn {
        val parts = JSONArray()
        if (pcm16k != null) {
            parts.put(
                JSONObject().put(
                    "inline_data",
                    JSONObject()
                        .put("mime_type", "audio/wav")
                        .put("data", Base64.encodeToString(toWav(pcm16k, 16000), Base64.NO_WRAP))
                )
            )
            parts.put(JSONObject().put("text", "(This is the caller's latest audio. Transcribe it into \"heard\" and reply.)"))
        } else {
            parts.put(JSONObject().put("text", note ?: "(no audio)"))
        }

        val contents = JSONArray()
        for (i in 0 until history.length()) contents.put(history.get(i))
        contents.put(content("user", parts))

        val raw = generate(systemPrompt, contents, json = true)
        val turn = parseTurn(raw)

        // Store the turn as plain text so later requests don't resend audio.
        val userText = if (pcm16k != null) "Caller said: " + turn.heard.ifBlank { "(unclear)" } else (note ?: "")
        history.put(content("user", JSONArray().put(JSONObject().put("text", userText))))
        history.put(content("model", JSONArray().put(JSONObject().put("text", raw))))
        return turn
    }

    /** Plain text request, used for the after-call summary. */
    fun simple(prompt: String): String {
        val contents = JSONArray().put(content("user", JSONArray().put(JSONObject().put("text", prompt))))
        return generate(null, contents, json = false).trim()
    }

    private fun generate(systemPrompt: String?, contents: JSONArray, json: Boolean): String {
        val body = JSONObject().put("contents", contents)
        if (systemPrompt != null) {
            body.put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemPrompt))))
        }
        val gen = JSONObject().put("temperature", 0.8).put("maxOutputTokens", 1024)
        if (json) gen.put("responseMimeType", "application/json")
        if (useThinkingOff) gen.put("thinkingConfig", JSONObject().put("thinkingBudget", 0))
        body.put("generationConfig", gen)

        var (code, text) = post(body)
        if (code == 400 && useThinkingOff) {
            // Some models don't accept a thinking budget: retry without it.
            useThinkingOff = false
            gen.remove("thinkingConfig")
            val r = post(body)
            code = r.first; text = r.second
        }
        if (code !in 200..299) {
            val msg = try {
                JSONObject(text).getJSONObject("error").getString("message")
            } catch (e: Exception) { text.take(300) }
            throw ApiException("Gemini error $code: $msg")
        }
        val obj = JSONObject(text)
        val cands = obj.optJSONArray("candidates") ?: throw ApiException("Gemini returned no answer")
        val partsOut = cands.getJSONObject(0).optJSONObject("content")?.optJSONArray("parts")
            ?: throw ApiException("Gemini returned an empty answer")
        val sb = StringBuilder()
        for (i in 0 until partsOut.length()) {
            val p = partsOut.getJSONObject(i)
            if (p.optBoolean("thought", false)) continue
            sb.append(p.optString("text", ""))
        }
        return sb.toString()
    }

    private fun post(body: JSONObject): Pair<Int, String> {
        val url = URL("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
        val conn = url.openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "POST"
            conn.connectTimeout = 10000
            conn.readTimeout = 30000
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            conn.setRequestProperty("x-goog-api-key", apiKey)
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            return Pair(code, text)
        } finally {
            conn.disconnect()
        }
    }

    private fun parseTurn(raw: String): Turn {
        val cleaned = raw.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        return try {
            val o = JSONObject(cleaned)
            Turn(o.optString("heard", ""), o.optString("reply", ""), o.optBoolean("end_call", false))
        } catch (e: Exception) {
            Turn("", cleaned, false)
        }
    }

    private fun content(role: String, parts: JSONArray) = JSONObject().put("role", role).put("parts", parts)

    companion object {
        fun toWav(pcm: ShortArray, rate: Int): ByteArray {
            val dataLen = pcm.size * 2
            val out = ByteArrayOutputStream(44 + dataLen)
            fun i32(v: Int) { out.write(v and 0xff); out.write(v shr 8 and 0xff); out.write(v shr 16 and 0xff); out.write(v shr 24 and 0xff) }
            fun i16(v: Int) { out.write(v and 0xff); out.write(v shr 8 and 0xff) }
            out.write("RIFF".toByteArray()); i32(36 + dataLen); out.write("WAVE".toByteArray())
            out.write("fmt ".toByteArray()); i32(16); i16(1); i16(1); i32(rate); i32(rate * 2); i16(2); i16(16)
            out.write("data".toByteArray()); i32(dataLen)
            for (s in pcm) i16(s.toInt())
            return out.toByteArray()
        }
    }
}
