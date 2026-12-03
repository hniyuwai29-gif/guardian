package com.sunny.guardian.child.alerts

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.sunny.guardian.child.diagnostics.DeviceDiagnostics

class AlertsBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) {
            DeviceDiagnostics.record(context, "စက်ပြန်ဖွင့်မှု အကြောင်းကြားချက် ရရှိ — သတိပေးချက်")
            AlertsService.startIfEligible(context)
        }
    }
}
