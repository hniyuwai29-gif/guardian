package com.sunny.guardian.child.communications

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.sunny.guardian.child.FamilyPreferences
import com.sunny.guardian.child.R
import com.sunny.guardian.child.polish.ChildSetupActivity
import com.sunny.guardian.core.firebase.FirebaseServices
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.concurrent.TimeUnit

class CommunicationsSync(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val context = applicationContext
        val familyId = FamilyPreferences.getFamilyId(context) ?: return@withContext Result.success()
        val sources = CommunicationsSource.entries.filter { hasPermission(context, it.permission) }
        if (sources.isEmpty()) return@withContext Result.success()

        val notifications = context.getSystemService(NotificationManager::class.java)
        notifications.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, context.getString(R.string.communications_title), NotificationManager.IMPORTANCE_LOW)
        )
        if (!notifications.areNotificationsEnabled() ||
            notifications.getNotificationChannel(CHANNEL_ID).importance == NotificationManager.IMPORTANCE_NONE
        ) return@withContext Result.success()

        val setup = PendingIntent.getActivity(
            context, NOTIFICATION_ID, Intent(context, ChildSetupActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val indicator = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_wifi_status)
            .setContentTitle(context.getString(R.string.communications_title))
            .setContentText(context.getString(R.string.communications_syncing))
            .setContentIntent(setup)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .build()

        try {
            notifications.notify(NOTIFICATION_ID, indicator)
            FilterSettingsStore.startListening(context)
            FilterSettingsStore.refresh(context)
            val auth = FirebaseServices.auth
            val user = auth.currentUser ?: return@withContext Result.success()
            val projectId = auth.app.options.projectId ?: return@withContext Result.success()
            val token = user.getIdToken(false).await().token ?: return@withContext Result.retry()
            val uploader = CommunicationsUploader(projectId, familyId, token)
            var retry = false
            CommunicationsReceipts(context).use { receipts ->
                for (source in sources) {
                    fun visibleAndAuthorized(): Boolean =
                        !isStopped &&
                            FamilyPreferences.getFamilyId(context) == familyId &&
                            auth.currentUser?.uid == user.uid &&
                            hasPermission(context, source.permission) &&
                            notifications.areNotificationsEnabled() &&
                            notifications.activeNotifications.any { it.id == NOTIFICATION_ID }

                    if (!visibleAndAuthorized()) continue
                    val scope = "$familyId:${user.uid}:${source.collection}"
                    try {
                        val uploaded = receipts.uploaded(scope)
                        val records = source.read(context, uploaded, ::visibleAndAuthorized)
                        for (record in records) {
                            if (!visibleAndAuthorized()) break
                            uploader.create(source.collection, record.id, record)
                            var alertOk = true
                            if (source == CommunicationsSource.SMS && record.direction == "received") {
                                try {
                                    val matches = com.sunny.guardian.child.parity.SmsKeywordMatcher.find(
                                        record.body.orEmpty(), FilterSettingsStore.smsKeywords(context)
                                    )
                                    if (matches.isNotEmpty()) {
                                        SmsKeywordAlerts.write(context, record.address, record.timestamp, matches)
                                    }
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } catch (_: Exception) {
                                    // Leave the receipt unrecorded so the next
                                    // run retries the alert (the SMS create
                                    // itself is idempotent).
                                    alertOk = false
                                    retry = true
                                }
                            }
                            if (alertOk) receipts.record(scope, record.id)
                        }
                    } catch (_: SecurityException) {
                        // Android may revoke a provider permission during a run.
                    } catch (_: IOException) {
                        retry = true
                    }
                }
            }
            if (retry) Result.retry() else Result.success()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: IllegalStateException) {
            Result.success()
        } catch (_: Exception) {
            Result.retry()
        } finally {
            notifications.cancel(NOTIFICATION_ID)
        }
    }

    companion object {
        const val CHANNEL_ID = "guardian_communications_sync"
        private const val NOTIFICATION_ID = 1901

        fun schedule(context: Context) {
            if (FamilyPreferences.getFamilyId(context) == null) return
            if (!hasPermission(context, Manifest.permission.READ_CALL_LOG) &&
                !hasPermission(context, Manifest.permission.READ_SMS)
            ) return

            val work = PeriodicWorkRequestBuilder<CommunicationsSync>(15, TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                CHANNEL_ID, ExistingPeriodicWorkPolicy.KEEP, work
            )
        }
    }
}

internal fun hasPermission(context: Context, permission: String): Boolean =
    ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
