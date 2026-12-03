package com.sunny.guardian.child.diagnostics

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import com.sunny.guardian.child.R
import com.sunny.guardian.core.firebase.FirebaseServices
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.tasks.await

/**
 * Step 33: in-app update check.
 *
 * The parent publishes release info to families/{familyId}/config/appUpdate.
 * The child compares it with its own versionCode at most every 6 hours
 * (piggybacked on heartbeats and app start). A newer release is stored
 * locally, recorded in diagnostics, and surfaced once via a neutral
 * notification plus a card in Setup check. Installation itself always goes
 * through the normal Android installer (no silent installs).
 */
internal object UpdateChecker {

    private const val PREFS = "guardian_update_prefs"
    private const val CHANNEL = "guardian_updates"
    private const val NOTICE = 32602
    private const val CHECK_INTERVAL_MS = 6 * 60 * 60 * 1000L

    data class PendingUpdate(
        val versionCode: Long,
        val versionName: String,
        val downloadUrl: String,
        val notes: String
    )

    fun ownVersionCode(context: Context): Long {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        return if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()
    }

    fun pending(context: Context): PendingUpdate? {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val code = prefs.getLong("pending_code", 0L)
        if (code <= ownVersionCode(context)) return null
        val url = prefs.getString("pending_url", null) ?: return null
        return PendingUpdate(
            code,
            prefs.getString("pending_name", "") ?: "",
            url,
            prefs.getString("pending_notes", "") ?: ""
        )
    }

    suspend fun checkNow(context: Context, force: Boolean = false) {
        val app = context.applicationContext
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        if (!force && now - prefs.getLong("last_check", 0L) < CHECK_INTERVAL_MS) return
        val familyId = Heartbeat.family(app) ?: return
        try {
            val doc = FirebaseServices.firestore
                .collection("families").document(familyId)
                .collection("config").document("appUpdate")
                .get().await()
            prefs.edit().putLong("last_check", now).apply()
            if (!doc.exists()) return
            val latest = doc.getLong("latestVersionCode") ?: return
            if (latest <= ownVersionCode(app)) {
                prefs.edit().remove("pending_code").apply()
                return
            }
            val name = doc.getString("latestVersionName") ?: ""
            val url = doc.getString("childDownloadUrl") ?: return
            val notes = doc.getString("notes") ?: ""
            val alreadyKnown = prefs.getLong("pending_code", 0L) == latest
            prefs.edit()
                .putLong("pending_code", latest)
                .putString("pending_name", name)
                .putString("pending_url", url)
                .putString("pending_notes", notes)
                .apply()
            if (!alreadyKnown) {
                DeviceDiagnostics.record(app, "အသစ် ရရှိနိုင်သည် — v$name ($latest)")
            }
            if (prefs.getLong("notified_code", 0L) != latest) {
                notifyUpdate(app, name)
                prefs.edit().putLong("notified_code", latest).apply()
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Update checks are best-effort; the next heartbeat retries.
        }
    }

    private fun notifyUpdate(context: Context, versionName: String) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, "WiFi · အသစ်ထွက်ရှိမှု", NotificationManager.IMPORTANCE_LOW)
        )
        if (!manager.areNotificationsEnabled()) return
        val open = PendingIntent.getActivity(
            context, NOTICE,
            Intent(context, SetupCheckActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
        manager.notify(
            NOTICE,
            NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_wifi_status)
                .setContentTitle("အသစ်ထွက်ပြီ — v$versionName")
                .setContentText("ဖွင့်၍ ဒေါင်းလုဒ် လုပ်နိုင်သည်")
                .setContentIntent(open)
                .setAutoCancel(true)
                .build()
        )
    }
}
