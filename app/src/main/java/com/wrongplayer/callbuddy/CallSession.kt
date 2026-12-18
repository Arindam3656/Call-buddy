package com.wrongplayer.callbuddy

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * One conversation: greet, then loop listen -> Gemini -> speak until stopped.
 * Runs on its own thread. Works the same during a real call (speakerphone on)
 * or in test mode (no call).
 */
class CallSession(
    private val context: Context,
    private val prefs: Prefs,
    private val callerNumber: String?,
    private val onEvent: (String) -> Unit,
    private val onWantsHangUp: () -> Unit,
) {
    @Volatile private var stopped = false
    private var thread: Thread? = null
    private var tts: TextToSpeech? = null
    private var record: AudioRecord? = null
    private var currentSource = -1
    private val triedSources = mutableSetOf<Int>()
    private var lastListenWasDeadSilent = false
    private val inCall = callerNumber != "test"
    val transcript = StringBuilder()
    val startedAt = System.currentTimeMillis()
    var error: String? = null
        private set

    fun start() {
        thread = Thread({ runSafely() }, "CallSession").also { it.start() }
    }

    fun stop() {
        stopped = true
        try { record?.stop() } catch (_: Exception) {}
        try { tts?.stop() } catch (_: Exception) {}
    }

    fun join(ms: Long) { thread?.join(ms) }

    val isRunning: Boolean get() = thread?.isAlive == true

    private fun log(who: String, text: String) {
        if (text.isBlank()) return
        transcript.append(who).append(": ").append(text).append('\n')
        onEvent("$who: $text")
    }

    /** A note for the call log (not sent to Gemini), so problems can be seen afterwards. */
    fun note(text: String) = info(text)

    private fun info(text: String) {
        transcript.append("[").append(text).append("]\n")
        onEvent("($text)")
    }

    private fun runSafely() {
        try {
            run()
        } catch (e: Exception) {
            error = e.message ?: e.toString()
            onEvent("Error: $error")
        } finally {
            try { record?.release() } catch (_: Exception) {}
            try { tts?.shutdown() } catch (_: Exception) {}
            record = null; tts = null
        }
    }

    private fun run() {
        if (prefs.apiKey.isBlank()) throw IllegalStateException("Add your Gemini API key in the app first.")
        initTts()
        val gemini = GeminiClient(prefs.apiKey, prefs.model)
        val system = buildSystemPrompt()

        val greeting = prefs.greetingText()
        gemini.addModelLine("{\"heard\":\"\",\"reply\":${org.json.JSONObject.quote(greeting)},\"end_call\":false}")
        log("AI", greeting)
        speak(greeting)

        openMic()
        var silentRounds = 0
        while (!stopped) {
            val audio = listen(maxWaitMs = 12000)
            if (stopped) break
            if (audio == null && lastListenWasDeadSilent && prefs.micMode == 0) {
                // Not even background noise: Android muted this mic. Try another one.
                info("Mic '${sourceName(currentSource)}' went completely silent")
                switchMic()
                continue
            }
            val turn = if (audio == null) {
                silentRounds++
                if (silentRounds > 2) { onEvent("Caller silent, ending."); onWantsHangUp(); break }
                gemini.nextTurn(system, null, "(The caller has been silent for about 12 seconds.)")
            } else {
                silentRounds = 0
                onEvent("…thinking")
                gemini.nextTurn(system, audio, null)
            }
            if (stopped) break
            log("Caller", turn.heard)
            log("AI", turn.reply)
            if (turn.reply.isNotBlank()) speak(turn.reply)
            if (turn.endCall) { onWantsHangUp(); break }
        }
    }

    private fun buildSystemPrompt(): String {
        val name = prefs.displayName()
        val who = if (callerNumber.isNullOrBlank()) "an unknown number" else callerNumber
        return """
You are answering a live phone call for $name. You are $name's AI voice assistant and you talk just like $name: same vibe, same words, same energy.
About $name and how they talk: ${prefs.aboutMe}

The call is from $who. It is heard through a speakerphone, so the audio may be noisy or cut off.
Rules:
- Keep every reply short: 1 or 2 spoken sentences. No emojis, lists or markdown.
- Reply in the language the caller uses (Hindi, English or Hinglish).
- Write Hindi words in Devanagari script so the voice pronounces them right; English words can stay in English letters.
- If the caller sincerely asks whether you are a real person or an AI, honestly say you are $name's AI assistant.
- Never agree to payments, deals or money transfers, and never share OTPs, passwords, addresses or other personal details. Say $name will get back to them.
- Don't make promises for $name; take a message instead. Try to learn who is calling and why so $name can call back.
- If the audio was unclear, politely ask them to repeat.
- When the conversation is clearly over (they say bye, or you have their message and they have nothing more), say a short goodbye and set end_call to true.
${prefs.extraRules}

Answer only with JSON: {"heard": "<exact words the caller just said, empty if unintelligible>", "reply": "<what you will say out loud>", "end_call": true or false}
""".trim()
    }

    // ---------- speaking ----------

    private fun initTts() {
        val ready = CountDownLatch(1)
        var ok = false
        tts = TextToSpeech(context.applicationContext) { status ->
            ok = status == TextToSpeech.SUCCESS
            ready.countDown()
        }
        ready.await(8, TimeUnit.SECONDS)
        if (!ok) throw IllegalStateException("Text-to-speech isn't available. Install 'Speech Services by Google'.")
        val usage = if (prefs.voiceChannel == 0) AudioAttributes.USAGE_VOICE_COMMUNICATION else AudioAttributes.USAGE_MEDIA
        tts!!.setAudioAttributes(
            AudioAttributes.Builder().setUsage(usage).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
        )
    }

    private fun speak(text: String) {
        val engine = tts ?: return
        if (stopped) return
        val hindi = text.any { it in '\u0900'..'\u097F' }
        val locale = if (hindi) Locale("hi", "IN") else Locale("en", "IN")
        if (engine.isLanguageAvailable(locale) >= TextToSpeech.LANG_AVAILABLE) engine.language = locale
        engine.setSpeechRate(1.05f)

        val done = CountDownLatch(1)
        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            override fun onDone(utteranceId: String?) { done.countDown() }
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) { done.countDown() }
            override fun onError(utteranceId: String?, errorCode: Int) { done.countDown() }
            override fun onStop(utteranceId: String?, interrupted: Boolean) { done.countDown() }
        })
        val params = android.os.Bundle().apply { putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, 1f) }
        engine.speak(text, TextToSpeech.QUEUE_FLUSH, params, "u" + System.nanoTime())
        done.await(40, TimeUnit.SECONDS)
        // Let the speaker go quiet before listening, so we don't hear ourselves.
        Thread.sleep(350)
    }

    // ---------- listening ----------

    /**
     * Opens a microphone source that actually delivers sound.
     *
     * During a phone call Android hands most apps pure silence (all-zero samples)
     * from the normal MIC source. An accessibility service is allowed to record
     * with VOICE_RECOGNITION, but phone makers differ, so in Auto mode we try
     * each source and keep the first one that isn't silenced.
     */
    private fun openMic(skip: Set<Int> = emptySet()) {
        val fixed = MIC_SOURCES.getOrNull(prefs.micMode - 1)
        val ordered = if (fixed != null) listOf(fixed) else {
            val last = prefs.lastGoodMicSource
            (if (last in AUTO_ORDER) listOf(last) else emptyList()) + AUTO_ORDER.filter { it != last }
        }
        val candidates = ordered.filter { it !in skip }

        for (source in candidates) {
            if (stopped) return
            val r = createRecord(source) ?: continue
            val ok = fixed != null || probe(r)
            if (ok) {
                record = r
                currentSource = source
                if (inCall) prefs.lastGoodMicSource = source
                info("Listening with mic: ${sourceName(source)}")
                return
            }
            info("Mic '${sourceName(source)}' is muted by Android, trying the next one")
            try { r.release() } catch (_: Exception) {}
        }
        throw IllegalStateException(
            "Android muted every microphone during the call on this phone, so the AI couldn't hear the caller. " +
                "Pick a mic source by hand in CallBuddy settings (section 3) and try again."
        )
    }

    @SuppressLint("MissingPermission")
    private fun createRecord(source: Int): AudioRecord? {
        return try {
            val minBuf = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            val r = AudioRecord(source, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(minBuf, FRAME * 10))
            if (r.state != AudioRecord.STATE_INITIALIZED) { r.release(); null } else r
        } catch (e: Exception) {
            null
        }
    }

    /** Records for a moment and says whether the source gives real sound (not forced silence). */
    private fun probe(r: AudioRecord): Boolean {
        return try {
            r.startRecording()
            if (r.recordingState != AudioRecord.RECORDSTATE_RECORDING) return false
            val frame = ShortArray(FRAME)
            var peak = 0
            val until = System.currentTimeMillis() + PROBE_MS
            while (System.currentTimeMillis() < until && !stopped) {
                val n = r.read(frame, 0, FRAME)
                if (n < 0) return false
                for (i in 0 until n) { val v = abs(frame[i].toInt()); if (v > peak) peak = v }
            }
            val silencedByOs = Build.VERSION.SDK_INT >= 29 && r.activeRecordingConfiguration?.isClientSilenced == true
            info("Mic test '${sourceName(r.audioSource)}': loudest $peak" + if (silencedByOs) ", muted by Android" else "")
            peak > 0 && !silencedByOs
        } catch (e: Exception) {
            false
        } finally {
            try { r.stop() } catch (_: Exception) {}
        }
    }

    /** If the current source went silent mid-call, switch to the next one. */
    private fun switchMic() {
        val bad = currentSource
        try { record?.release() } catch (_: Exception) {}
        record = null
        if (prefs.lastGoodMicSource == bad) prefs.lastGoodMicSource = -1
        triedSources += bad
        openMic(skip = triedSources)
    }

    private fun sourceName(source: Int) = when (source) {
        MediaRecorder.AudioSource.VOICE_RECOGNITION -> "Voice recognition"
        MediaRecorder.AudioSource.MIC -> "Mic"
        MediaRecorder.AudioSource.VOICE_COMMUNICATION -> "Voice communication"
        MediaRecorder.AudioSource.UNPROCESSED -> "Unprocessed"
        MediaRecorder.AudioSource.CAMCORDER -> "Camcorder"
        else -> "source $source"
    }

    /**
     * Waits for the caller to speak and returns one utterance, or null if nobody
     * spoke within [maxWaitMs]. Simple loudness-based voice detection.
     */
    private fun listen(maxWaitMs: Long): ShortArray? {
        val r = record ?: return null
        r.startRecording()
        lastListenWasDeadSilent = false
        try {
            val frame = ShortArray(FRAME)
            val preRoll = ArrayDeque<ShortArray>()
            val speech = ArrayList<ShortArray>()
            var noise = -1.0
            var loudRun = 0
            var quietRun = 0
            var inSpeech = false
            val start = System.currentTimeMillis()
            var calibrate = 10
            var peak = 0

            while (!stopped) {
                val n = r.read(frame, 0, FRAME)
                if (n <= 0) { if (stopped) return null; continue }
                val chunk = frame.copyOf(n)
                for (v in chunk) { val a = abs(v.toInt()); if (a > peak) peak = a }
                val level = rms(chunk)
                if (calibrate > 0) { noise = if (noise < 0) level else (noise + level) / 2; calibrate--; continue }
                // Speech must stand out from background noise, but never require more
                // than 4x the threshold: on speakerphone the line hiss can be loud.
                val threshold = (noise * 2.5).coerceIn(prefs.sensitivity.toDouble(), prefs.sensitivity * 4.0)

                if (!inSpeech) {
                    preRoll.addLast(chunk); if (preRoll.size > 15) preRoll.removeFirst()
                    if (level > threshold) loudRun++ else { loudRun = 0; noise = noise * 0.98 + level * 0.02 }
                    if (loudRun >= 3) {
                        inSpeech = true; quietRun = 0
                        speech.addAll(preRoll); preRoll.clear()
                        onEvent("…listening")
                    } else if (System.currentTimeMillis() - start > maxWaitMs) {
                        lastListenWasDeadSilent = peak == 0
                        info("Heard no speech for ${maxWaitMs / 1000}s. Loudest sound $peak, background ${noise.toInt()}, " +
                            "needed above ${threshold.toInt()} (of 32767)")
                        return null
                    }
                } else {
                    speech.add(chunk)
                    if (level > threshold) quietRun = 0 else quietRun++
                    val tooLong = speech.size * FRAME > RATE * 15
                    if (quietRun * FRAME_MS >= END_SILENCE_MS || tooLong) {
                        val total = speech.sumOf { it.size }
                        if (total < RATE / 3) { // under ~0.3 s: a click or bump, ignore
                            inSpeech = false; speech.clear(); loudRun = 0
                            continue
                        }
                        val out = ShortArray(total)
                        var pos = 0
                        for (s in speech) { s.copyInto(out, pos); pos += s.size }
                        return out
                    }
                }
            }
            return null
        } finally {
            try { r.stop() } catch (_: Exception) {}
        }
    }

    private fun rms(a: ShortArray): Double {
        var sum = 0.0
        for (s in a) sum += s.toDouble() * s
        return sqrt(sum / a.size.coerceAtLeast(1))
    }

    companion object {
        const val RATE = 16000
        const val FRAME_MS = 20
        const val FRAME = RATE * FRAME_MS / 1000
        const val END_SILENCE_MS = 1100
        const val PROBE_MS = 700L

        /** Sources for the manual choices in settings, in the same order (index = micMode - 1). */
        val MIC_SOURCES = listOf(
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            MediaRecorder.AudioSource.MIC,
            MediaRecorder.AudioSource.VOICE_COMMUNICATION,
            MediaRecorder.AudioSource.UNPROCESSED,
            MediaRecorder.AudioSource.CAMCORDER,
        )

        /**
         * Auto order. VOICE_RECOGNITION comes first: it is the source Android lets an
         * accessibility service record from during a call. Plain MIC is silenced
         * during calls on most phones, which is why the AI used to hear nothing.
         */
        val AUTO_ORDER = listOf(
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            MediaRecorder.AudioSource.UNPROCESSED,
            MediaRecorder.AudioSource.MIC,
            MediaRecorder.AudioSource.CAMCORDER,
            MediaRecorder.AudioSource.VOICE_COMMUNICATION,
        )
    }
}
