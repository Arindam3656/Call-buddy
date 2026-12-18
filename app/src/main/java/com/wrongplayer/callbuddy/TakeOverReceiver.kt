package com.wrongplayer.callbuddy

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class TakeOverReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        CallAssistantService.instance?.takeOver()
    }
}
