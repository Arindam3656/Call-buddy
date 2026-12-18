package com.wrongplayer.callbuddy

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Typeface
import android.os.Bundle
import android.text.format.DateFormat
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** List of calls the AI answered, newest first. Tap one to read the full chat. */
class CallLogActivity : Activity() {
    private val pad by lazy { (16 * resources.displayMetrics.density).toInt() }
    private lateinit var list: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, pad * 2, pad, pad * 3) }
        root.addView(TextView(this).apply { text = "Answered calls"; textSize = 26f; setTypeface(typeface, Typeface.BOLD) })
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(list)
        root.addView(Button(this).apply {
            text = "Clear all"; isAllCaps = false
            setOnClickListener {
                AlertDialog.Builder(this@CallLogActivity)
                    .setMessage("Delete all saved calls?")
                    .setPositiveButton("Delete") { _, _ -> CallStore.clear(this@CallLogActivity); fill() }
                    .setNegativeButton("Cancel", null).show()
            }
        })
        setContentView(ScrollView(this).apply { addView(root) })
    }

    override fun onResume() { super.onResume(); fill() }

    private fun fill() {
        list.removeAllViews()
        val all = CallStore.load(this)
        if (all.length() == 0) {
            list.addView(TextView(this).apply { text = "No calls yet."; setPadding(0, pad, 0, pad) })
            return
        }
        for (i in 0 until all.length()) {
            val o = all.getJSONObject(i)
            val whenText = DateFormat.format("d MMM, h:mm a", o.optLong("time")).toString()
            val tv = TextView(this).apply {
                text = "${o.optString("number")}  ·  $whenText\n${o.optString("summary")}"
                textSize = 15f
                setPadding(0, pad, 0, pad)
                setOnClickListener {
                    AlertDialog.Builder(this@CallLogActivity)
                        .setTitle(o.optString("number"))
                        .setMessage(o.optString("transcript").ifBlank { "(no transcript)" })
                        .setPositiveButton("Close", null).show()
                }
            }
            list.addView(tv)
        }
    }
}
