package com.sunny.guardian.child.location

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class LocationBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) {
            LocationForegroundService.startIfEligible(context)
        }
    }
}
