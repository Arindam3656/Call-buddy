package com.wrongplayer.callbuddy

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.widget.*

class MainActivity : Activity() {

    private lateinit var prefs: Prefs
    private lateinit var status: TextView
    private lateinit var testLog: TextView
    private lateinit var testBtn: Button
    private var testSession: CallSession? = null

    private lateinit var enabledSw: Switch
    private lateinit var keyEt: EditText
    private lateinit var modelEt: EditText
    private lateinit var nameEt: EditText
    private lateinit var aboutEt: EditText
    private lateinit var greetEt: EditText
    private lateinit var rulesEt: EditText
    private lateinit var delayEt: EditText
    private lateinit var sensEt: EditText
    private lateinit var micSp: Spinner
    private lateinit var voiceSp: Spinner

    private val pad by lazy { (16 * resources.displayMetrics.density).toInt() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad * 2, pad, pad * 3)
        }
        val scroll = ScrollView(this).apply { addView(root) }
        setContentView(scroll)

        root.addView(TextView(this).apply {
            text = "CallBuddy"; textSize = 28f; setTypeface(typeface, Typeface.BOLD)
        })
        root.addView(note("Your AI picks up calls you don't answer and talks like you."))

        status = TextView(this).apply { textSize = 15f; setPadding(0, pad, 0, pad / 2) }
        root.addView(status)

        header(root, "1. Setup")
        root.addView(button("Grant permissions") { askPermissions() })
        root.addView(button("Turn on accessibility service") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            Toast.makeText(this, "Find 'CallBuddy' and switch it on", Toast.LENGTH_LONG).show()
        })
        root.addView(note("If Android says it's a 'restricted setting': open App info for CallBuddy, tap ⋮ (top right) → Allow restricted settings, then try again."))
        root.addView(button("Get a free Gemini API key") {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://aistudio.google.com/app/apikey")))
        })

        header(root, "2. Assistant")
        enabledSw = Switch(this).apply {
            text = "AI answers my calls"; textSize = 17f; isChecked = prefs.enabled
            setPadding(0, pad / 2, 0, pad / 2)
        }
        root.addView(enabledSw)
        keyEt = field(root, "Gemini API key", prefs.apiKey, password = true)
        nameEt = field(root, "Your name", prefs.myName)
        aboutEt = field(root, "About you and how you talk", prefs.aboutMe, lines = 4)
        greetEt = field(root, "Greeting ({name} = your name)", prefs.greeting, lines = 3)
        rulesEt = field(root, "Extra instructions (optional)", prefs.extraRules, lines = 3)
        delayEt = field(root, "Ring for how many seconds before AI answers", prefs.answerDelaySec.toString(), number = true)

        header(root, "3. If it doesn't hear or speak properly")
        root.addView(label("Mic source"))
        micSp = spinner(MIC_CHOICES, prefs.micMode)
        root.addView(micSp)
        root.addView(note("Auto tries each mic until one isn't muted by Android during the call. Keep it on Auto unless the call log shows a problem."))
        root.addView(label("AI voice plays on"))
        voiceSp = spinner(arrayOf("Call audio (default)", "Media audio"), prefs.voiceChannel)
        root.addView(voiceSp)
        sensEt = field(root, "Speech threshold (lower = more sensitive, default ${Prefs.DEFAULT_SENSITIVITY})", prefs.sensitivity.toString(), number = true)
        modelEt = field(root, "Gemini model", prefs.model)

        root.addView(button("Save settings") { save(); Toast.makeText(this, "Saved", Toast.LENGTH_SHORT).show() })

        header(root, "4. Try it")
        root.addView(note("Talk to your assistant here without a call, to check how it sounds."))
        testBtn = button("Start test chat") { toggleTest() }
        root.addView(testBtn)
        testLog = TextView(this).apply { textSize = 14f; setTextIsSelectable(true); setPadding(0, pad / 2, 0, pad) }
        root.addView(testLog)

        root.addView(button("See answered calls") { startActivity(Intent(this, CallLogActivity::class.java)) })
    }

    override fun onResume() {
        super.onResume()
        refreshStatus()
    }

    override fun onPause() {
        super.onPause()
        save()
    }

    override fun onDestroy() {
        testSession?.stop()
        super.onDestroy()
    }

    private fun save() {
        prefs.enabled = enabledSw.isChecked
        prefs.apiKey = keyEt.text.toString()
        prefs.myName = nameEt.text.toString()
        prefs.aboutMe = aboutEt.text.toString()
        prefs.greeting = greetEt.text.toString().ifBlank { Prefs.DEFAULT_GREETING }
        prefs.extraRules = rulesEt.text.toString()
        prefs.answerDelaySec = delayEt.text.toString().toIntOrNull() ?: 12
        prefs.sensitivity = sensEt.text.toString().toIntOrNull() ?: Prefs.DEFAULT_SENSITIVITY
        prefs.model = modelEt.text.toString()
        prefs.micMode = micSp.selectedItemPosition
        prefs.voiceChannel = voiceSp.selectedItemPosition
        refreshStatus()
    }

    private fun refreshStatus() {
        val missing = neededPermissions().filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        val a11y = CallAssistantService.instance != null
        val lines = mutableListOf<String>()
        lines += if (missing.isEmpty()) "✅ Permissions granted" else "❌ Permissions missing (${missing.size})"
        lines += if (a11y) "✅ Accessibility service on" else "❌ Accessibility service off"
        lines += if (prefs.apiKey.isNotBlank()) "✅ API key added" else "❌ No API key"
        val ready = missing.isEmpty() && a11y && prefs.apiKey.isNotBlank()
        lines += when {
            ready && prefs.enabled -> "🟢 Ready: AI will answer after ${prefs.answerDelaySec}s of ringing"
            ready -> "⚪ Ready, but switched off"
            else -> "🔴 Finish setup above"
        }
        status.text = lines.joinToString("\n")
    }

    private fun neededPermissions(): List<String> {
        val p = mutableListOf(
            Manifest.permission.RECORD_AUDIO,
            Manifest.permission.READ_PHONE_STATE,
            Manifest.permission.READ_CALL_LOG,
            Manifest.permission.ANSWER_PHONE_CALLS,
        )
        if (Build.VERSION.SDK_INT >= 33) p += Manifest.permission.POST_NOTIFICATIONS
        return p
    }

    private fun askPermissions() {
        requestPermissions(neededPermissions().toTypedArray(), 1)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        refreshStatus()
    }

    private fun toggleTest() {
        val running = testSession
        if (running != null) {
            running.stop(); testSession = null; testBtn.text = "Start test chat"; return
        }
        save()
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            askPermissions(); return
        }
        testLog.text = ""
        val s = CallSession(this, prefs, "test",
            onEvent = { line -> runOnUiThread { testLog.append(line + "\n") } },
            onWantsHangUp = { runOnUiThread { testLog.append("(AI would hang up now)\n"); toggleTestOff() } })
        testSession = s
        testBtn.text = "Stop test chat"
        s.start()
    }

    private fun toggleTestOff() {
        testSession?.stop(); testSession = null; testBtn.text = "Start test chat"
    }

    // ---------- tiny UI helpers ----------

    private fun header(root: LinearLayout, t: String) = root.addView(TextView(this).apply {
        text = t; textSize = 20f; setTypeface(typeface, Typeface.BOLD); setPadding(0, pad * 2, 0, pad / 2)
    })

    private fun note(t: String) = TextView(this).apply { text = t; textSize = 14f; setTextColor(Color.DKGRAY) }

    private fun label(t: String) = TextView(this).apply { text = t; textSize = 14f; setPadding(0, pad / 2, 0, 0) }

    private fun button(t: String, onClick: () -> Unit) = Button(this).apply {
        text = t; isAllCaps = false
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        setOnClickListener { onClick() }
    }

    private fun spinner(items: Array<String>, sel: Int) = Spinner(this).apply {
        adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, items)
        setSelection(sel.coerceIn(0, items.size - 1))
    }

    private fun field(root: LinearLayout, hint: String, value: String, lines: Int = 1,
                      password: Boolean = false, number: Boolean = false): EditText {
        root.addView(label(hint))
        val et = EditText(this).apply {
            setText(value)
            inputType = when {
                password -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                number -> InputType.TYPE_CLASS_NUMBER
                lines > 1 -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
                else -> InputType.TYPE_CLASS_TEXT
            }
            if (lines > 1) { minLines = lines; gravity = android.view.Gravity.TOP or android.view.Gravity.START }
        }
        root.addView(et)
        return et
    }

    companion object {
        val MIC_CHOICES = arrayOf(
            "Auto (recommended)", "Voice recognition", "Mic", "Voice communication", "Unprocessed", "Camcorder"
        )
    }

    @Suppress("unused")
    private fun View.gone() { visibility = View.GONE }
}
