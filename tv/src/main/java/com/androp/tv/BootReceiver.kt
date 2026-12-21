package com.androp.tv

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Starts the receiver when the TV boots, so phones can send without opening the app first. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) ReceiverService.start(context)
    }
}
