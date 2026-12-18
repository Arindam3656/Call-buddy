package com.wrongplayer.callbuddy

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.telecom.TelecomManager
import android.telephony.PhoneStateListener
import android.telephony.TelephonyManager
import android.view.accessibility.AccessibilityEvent

/**
 * Runs in the background while "CallBuddy call assistant" is switched on in
 * Accessibility settings. Android lets accessibility services use the
 * microphone during a call, which normal apps can't.
 */
class CallAssistantService : AccessibilityService() {

    private val main = Handler(Looper.getMainLooper())
    private lateinit var prefs: Prefs
    private var telephony: TelephonyManager? = null
    private var listener: PhoneStateListener? = null

    private var lastState = TelephonyManager.CALL_STATE_IDLE
    private var ringingNumber: String? = null
    private var answeredByAi = false
    private var session: CallSession? = null
    private var savedSpeaker = false
    private var savedVolume = -1

    private val answerRunnable = Runnable { answerIfStillRinging() }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        prefs = Prefs(this)
        createChannels()
        telephony = getSystemService(Context.TELEPHONY_SERVICE) as TelephonyManager
        listener = object : PhoneStateListener() {
            @Deprecated("Deprecated in Java")
            override fun onCallStateChanged(state: Int, phoneNumber: String?) {
                onCallState(state, phoneNumber)
            }
        }
        try {
            @Suppress("DEPRECATION")
            telephony?.listen(listener, PhoneStateListener.LISTEN_CALL_STATE)
        } catch (e: SecurityException) {
            notify(NOTIF_INFO, "CallBuddy needs phone permission", "Open CallBuddy and tap 'Grant permissions'.")
        }
    }

    override fun onDestroy() {
        @Suppress("DEPRECATION")
        try { telephony?.listen(listener, PhoneStateListener.LISTEN_NONE) } catch (_: Exception) {}
        endSession(save = true)
        if (instance === this) instance = null
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    // ---------- call handling ----------

    private fun onCallState(state: Int, number: String?) {
        when (state) {
            TelephonyManager.CALL_STATE_RINGING -> {
                if (!number.isNullOrBlank()) ringingNumber = number
                if (lastState == TelephonyManager.CALL_STATE_IDLE) {
                    answeredByAi = false
                    if (prefs.enabled && prefs.apiKey.isNotBlank()) {
                        main.removeCallbacks(answerRunnable)
                        main.postDelayed(answerRunnable, prefs.answerDelaySec * 1000L)
                    }
                }
            }
            TelephonyManager.CALL_STATE_OFFHOOK -> {
                main.removeCallbacks(answerRunnable)
                if (answeredByAi && session == null) {
                    // Give the call a moment to connect, then take over.
                    main.postDelayed({ startAi() }, 900)
                }
            }
            TelephonyManager.CALL_STATE_IDLE -> {
                main.removeCallbacks(answerRunnable)
                endSession(save = true)
                answeredByAi = false
                ringingNumber = null
            }
        }
        lastState = state
    }

    @SuppressLint("MissingPermission")
    private fun answerIfStillRinging() {
        if (lastState != TelephonyManager.CALL_STATE_RINGING || !prefs.enabled) return
        try {
            val tm = getSystemService(Context.TELECOM_SERVICE) as TelecomManager
            answeredByAi = true
            @Suppress("DEPRECATION")
            tm.acceptRingingCall()
        } catch (e: Exception) {
            answeredByAi = false
            notify(NOTIF_INFO, "CallBuddy couldn't answer", e.message ?: "Permission missing")
        }
    }

    private fun startAi() {
        if (session != null || lastState != TelephonyManager.CALL_STATE_OFFHOOK) return
        speakerOn()
        val number = ringingNumber
        notify(NOTIF_CALL, "AI is on the call", "Talking to ${number ?: "caller"}", takeOver = true)
        val s = CallSession(this, prefs, number,
            onEvent = { },
            onWantsHangUp = { main.postDelayed({ hangUp() }, 500) })
        session = s
        s.start()
    }

    /** User tapped "Take over": stop the AI and go back to the earpiece. */
    fun takeOver() {
        main.post {
            endSession(save = true)
            speakerRestore()
            cancel(NOTIF_CALL)
        }
    }

    @SuppressLint("MissingPermission")
    private fun hangUp() {
        try {
            val tm = getSystemService(Context.TELECOM_SERVICE) as TelecomManager
            @Suppress("DEPRECATION")
            tm.endCall()
        } catch (_: Exception) {}
    }

    private fun endSession(save: Boolean) {
        val s = session ?: return
        session = null
        s.stop()
        speakerRestore()
        cancel(NOTIF_CALL)
        if (!save) return
        val number = ringingNumber
        Thread {
            s.join(3000)
            val transcript = s.transcript.toString()
            var summary = s.error?.let { "AI hit a problem: $it" } ?: "No summary"
            if (s.error == null && transcript.contains("Caller:")) {
                summary = try {
                    GeminiClient(prefs.apiKey, prefs.model).simple(
                        "Summarise this phone call for ${prefs.displayName()} in one or two short lines: " +
                            "who called, what they want, and anything to do. Use simple Hinglish/English.\n\n$transcript"
                    )
                } catch (e: Exception) { "Call answered by AI (summary failed)." }
            } else if (s.error == null) {
                summary = "Caller didn't say anything."
            }
            CallStore.add(this, number, s.startedAt, summary, transcript)
            notify(NOTIF_SUMMARY, "Call from ${number ?: "unknown"}", summary)
        }.start()
    }

    // ---------- audio routing ----------

    /**
     * Puts the call on loudspeaker at full volume, so the phone's mic hears the
     * caller and the caller hears the AI's voice through the mic. The dialer can
     * reset routing right after a call connects, so this is applied again a bit later.
     */
    private fun speakerOn() {
        val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        if (savedVolume < 0) savedVolume = am.getStreamVolume(AudioManager.STREAM_VOICE_CALL)
        @Suppress("DEPRECATION")
        if (Build.VERSION.SDK_INT < 31) savedSpeaker = am.isSpeakerphoneOn
        applySpeaker(am)
        main.postDelayed({ if (session != null) applySpeaker(am) }, 1500)
        main.postDelayed({ if (session != null) { applySpeaker(am); session?.note(routeReport(am)) } }, 4000)
    }

    private fun routeReport(am: AudioManager): String {
        val mode = when (am.mode) {
            AudioManager.MODE_IN_CALL -> "in call"
            AudioManager.MODE_IN_COMMUNICATION -> "in communication"
            AudioManager.MODE_NORMAL -> "normal"
            AudioManager.MODE_RINGTONE -> "ringtone"
            else -> am.mode.toString()
        }
        val device = if (Build.VERSION.SDK_INT >= 31) {
            when (am.communicationDevice?.type) {
                AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "loudspeaker"
                AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> "earpiece"
                null -> "none"
                else -> "type ${am.communicationDevice?.type}"
            }
        } else {
            @Suppress("DEPRECATION")
            if (am.isSpeakerphoneOn) "loudspeaker" else "earpiece"
        }
        val vol = "${am.getStreamVolume(AudioManager.STREAM_VOICE_CALL)}/${am.getStreamMaxVolume(AudioManager.STREAM_VOICE_CALL)}"
        return "Audio: mode $mode, call audio on $device, call volume $vol, Android ${Build.VERSION.RELEASE}, ${Build.MANUFACTURER} ${Build.MODEL}"
    }

    private fun applySpeaker(am: AudioManager) {
        try {
            am.setStreamVolume(AudioManager.STREAM_VOICE_CALL, am.getStreamMaxVolume(AudioManager.STREAM_VOICE_CALL), 0)
        } catch (_: Exception) {}
        var routed = false
        if (Build.VERSION.SDK_INT >= 31) {
            try {
                if (am.communicationDevice?.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER) return
                val spk = am.availableCommunicationDevices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
                if (spk != null) routed = am.setCommunicationDevice(spk)
            } catch (_: Exception) {}
        }
        if (!routed) {
            try {
                @Suppress("DEPRECATION")
                am.isSpeakerphoneOn = true
            } catch (_: Exception) {}
        }
    }

    private fun speakerRestore() {
        val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        if (Build.VERSION.SDK_INT >= 31) {
            try { am.clearCommunicationDevice() } catch (_: Exception) {}
            @Suppress("DEPRECATION")
            try { am.isSpeakerphoneOn = false } catch (_: Exception) {}
        } else {
            @Suppress("DEPRECATION")
            am.isSpeakerphoneOn = savedSpeaker
        }
        if (savedVolume >= 0) {
            try { am.setStreamVolume(AudioManager.STREAM_VOICE_CALL, savedVolume, 0) } catch (_: Exception) {}
            savedVolume = -1
        }
    }

    // ---------- notifications ----------

    private fun createChannels() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Call assistant", NotificationManager.IMPORTANCE_HIGH))
    }

    private fun notify(id: Int, title: String, text: String, takeOver: Boolean = false) {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, CallLogActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val b = Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.sym_action_call)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setAutoCancel(!takeOver)
            .setOngoing(takeOver)
        if (takeOver) {
            val pi = PendingIntent.getBroadcast(
                this, 1, Intent(this, TakeOverReceiver::class.java), PendingIntent.FLAG_IMMUTABLE
            )
            b.addAction(Notification.Action.Builder(null, "Take over call", pi).build())
        }
        try { getSystemService(NotificationManager::class.java).notify(id, b.build()) } catch (_: Exception) {}
    }

    private fun cancel(id: Int) {
        getSystemService(NotificationManager::class.java).cancel(id)
    }

    companion object {
        @Volatile var instance: CallAssistantService? = null
        const val CHANNEL = "calls"
        const val NOTIF_CALL = 1
        const val NOTIF_SUMMARY = 2
        const val NOTIF_INFO = 3
    }
}
