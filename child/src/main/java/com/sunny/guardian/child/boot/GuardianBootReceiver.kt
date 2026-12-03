package com.sunny.guardian.child.boot

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.sunny.guardian.child.diagnostics.DeviceDiagnostics

/**
 * Step 29: after the phone reboots (or the app is updated), restart the
 * core foreground services and re-arm the watchdog. BOOT_COMPLETED and
 * QUICKBOOT_POWERON are exempt from the Android 12+ background
 * foreground-service start restrictions, so the services can start
 * directly; the work runs on a background thread via goAsync so the
 * receiver never blocks the main thread.
 */
class GuardianBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED &&
            action != ACTION_QUICKBOOT_POWERON &&
            action != ACTION_QUICKBOOT_POWERON_HTC &&
            action != Intent.ACTION_MY_PACKAGE_REPLACED
        ) return

        val app = context.applicationContext
        DeviceDiagnostics.record(app, "စက်ပြန်ဖွင့်မှု အကြောင်းကြားချက် ရရှိ — အဓိက ဝန်ဆောင်မှုများ")
        ServiceRestarter.scheduleWatchdog(app)
        com.sunny.guardian.child.diagnostics.Heartbeat.arm(app)

        val pending = goAsync()
        Thread {
            try {
                ServiceRestarter.restartCoreServices(app, "boot")
            } finally {
                pending.finish()
            }
        }.start()
    }

    companion object {
        private const val ACTION_QUICKBOOT_POWERON = "android.intent.action.QUICKBOOT_POWERON"
        private const val ACTION_QUICKBOOT_POWERON_HTC = "com.htc.intent.action.QUICKBOOT_POWERON"
    }
}
