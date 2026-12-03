package com.sunny.guardian.child.locking

import com.sunny.guardian.child.diagnostics.DeviceDiagnostics
import com.google.firebase.messaging.FirebaseMessagingService

internal const val MANUAL_LOCK_FAMILY = "manual_lock_family"
internal const val MANUAL_LOCK_UNTIL = "manual_lock_until"

class GuardianMessagingService : FirebaseMessagingService() {
    override fun onDestroy() {
        super.onDestroy()
        DeviceDiagnostics.record(this, "ဝန်ဆောင်မှု ရပ်ဆိုင်း — GuardianMessagingService")
    }

    override fun onCreate() {
        super.onCreate()
        DeviceDiagnostics.record(this, "ဝန်ဆောင်မှု စတင် — GuardianMessagingService")
    }

    override fun onNewToken(token: String) {
        // The worker fetches the current token, which may rotate again before it runs.
        LockTokenUploadWorker.enqueue(this)
    }
}
