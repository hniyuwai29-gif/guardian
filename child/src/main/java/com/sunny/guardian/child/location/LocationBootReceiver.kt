package com.sunny.guardian.child.location

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.sunny.guardian.child.diagnostics.DeviceDiagnostics

class LocationBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) {
            DeviceDiagnostics.record(context, "စက်ပြန်ဖွင့်မှု အကြောင်းကြားချက် ရရှိ — တည်နေရာ")
            LocationForegroundService.startIfEligible(context)
        }
    }
}
