package com.wrongplayer.callbuddy

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Saves past AI-answered calls (number, time, summary, transcript) on the phone. */
object CallStore {
    private fun file(c: Context) = File(c.filesDir, "calls.json")

    @Synchronized
    fun load(c: Context): JSONArray = try {
        JSONArray(file(c).readText())
    } catch (e: Exception) { JSONArray() }

    @Synchronized
    fun add(c: Context, number: String?, time: Long, summary: String, transcript: String) {
        val all = load(c)
        val entry = JSONObject()
            .put("number", number ?: "Unknown")
            .put("time", time)
            .put("summary", summary)
            .put("transcript", transcript)
        val out = JSONArray().put(entry)
        for (i in 0 until minOf(all.length(), 99)) out.put(all.get(i))
        file(c).writeText(out.toString())
    }

    @Synchronized
    fun clear(c: Context) { file(c).delete() }
}
