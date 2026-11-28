package com.sunny.guardian.child.alerts

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class AlertsBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) {
            AlertsService.startIfEligible(context)
        }
    }
}
