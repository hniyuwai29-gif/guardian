package com.sunny.guardian.child.camera

import com.sunny.guardian.child.diagnostics.DeviceDiagnostics
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.util.Size
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.lifecycle.awaitInstance
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.google.firebase.Timestamp
import com.google.firebase.firestore.FieldValue
import com.sunny.guardian.child.R
import com.sunny.guardian.core.firebase.CameraSnapshots
import com.sunny.guardian.core.firebase.FirebaseServices
import com.sunny.guardian.core.media.MediaStorage
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class CameraSnapshotService : LifecycleService() {
    override fun onCreate() {
        super.onCreate()
        DeviceDiagnostics.record(this, "ဝန်ဆောင်မှု စတင် — CameraSnapshotService")
    }

    private var busy = false
    private var provider: ProcessCameraProvider? = null
    private var capture: ImageCapture? = null
    private var captureJob: Job? = null
    private var file: File? = null
    private var pending: CameraRequest? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        if (intent?.action == STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (busy) return START_NOT_STICKY
        val request = CameraRequest.from(this, intent)
        if (request == null || !CameraRequest.allowed(this)) {
            stopSelf()
            return START_NOT_STICKY
        }
        try {
            showNotification()
        } catch (_: SecurityException) {
            request.notifyChild(this)
            stopSelf()
            return START_NOT_STICKY
        } catch (_: IllegalStateException) {
            request.notifyChild(this)
            stopSelf()
            return START_NOT_STICKY
        }
        busy = true
        pending = request
        mutableStatus.value = R.string.camera_active
        captureJob = lifecycleScope.launch {
            val result = try {
                withTimeoutOrNull(30_000L) { captureSnapshot(request) } ?: R.string.camera_failed
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                R.string.camera_failed
            }
            mutableStatus.value = result
            stopSelf()
        }
        return START_NOT_STICKY
    }

    private suspend fun captureSnapshot(request: CameraRequest): Int {
        val uid = FirebaseServices.auth.currentUser?.uid ?: return R.string.camera_failed
        val requestRef = CameraSnapshots.request(request.familyId, request.photoId)
        while (!notificationVisible()) {
            check(CameraRequest.allowed(this))
            delay(100)
        }
        val record = FirebaseServices.firestore.runTransaction { transaction ->
            val current = transaction.get(requestRef)
            if (current.getString("status") != "pending" || current.getString("childUid") != uid ||
                current.getBoolean("captureApproved") == true
            ) return@runTransaction null
            transaction.update(requestRef, "captureApproved", true)
            current
        }.await() ?: return R.string.camera_inactive
        val facing = record.getString("facing")
        val expiresAt = record.getTimestamp("expiresAt") ?: return R.string.camera_inactive
        val selector = when (facing) {
            "front" -> CameraSelector.DEFAULT_FRONT_CAMERA
            "back" -> CameraSelector.DEFAULT_BACK_CAMERA
            else -> return R.string.camera_failed
        }
        val cameraProvider = ProcessCameraProvider.awaitInstance(this)
        check(CameraRequest.allowed(this) && notificationVisible() && Timestamp.now() < expiresAt)
        provider = cameraProvider
        val resolution = ResolutionSelector.Builder()
            .setResolutionStrategy(ResolutionStrategy(
                Size(1600, 1200),
                ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER
            ))
            .build()
        val imageCapture = ImageCapture.Builder().setResolutionSelector(resolution).build()
        capture = imageCapture
        cameraProvider.bindToLifecycle(this, selector, imageCapture)

        val imageFile = File.createTempFile("snapshot-", ".jpg", cacheDir)
        file = imageFile
        val visibilityCheck = lifecycleScope.launch {
            while (CameraRequest.allowed(this@CameraSnapshotService) && notificationVisible()) delay(100)
            stopSelf()
        }
        val takenAt = try {
            takePicture(imageCapture, imageFile)
        } finally {
            releaseCamera()
            visibilityCheck.cancel()
        }
        check(imageFile.length() in 1..CameraSnapshots.MAX_BYTES)
        MediaStorage.upload(
            this, CameraSnapshots.image(request.familyId, request.photoId), Uri.fromFile(imageFile), "image/jpeg"
        )

        val family = FirebaseServices.firestore.collection("families").document(request.familyId)
        val completedAt = FieldValue.serverTimestamp()
        FirebaseServices.firestore.batch()
            .set(CameraSnapshots.history(request.familyId).document(request.photoId),
                mapOf("takenAt" to takenAt, "facing" to facing, "takenBy" to uid))
            .update(requestRef, "status", "complete")
            .update(family.collection("commands").document(request.photoId),
                mapOf("status" to "done", "completedAt" to completedAt))
            .set(family.collection("commandResults").document(request.photoId),
                mapOf("completedAt" to completedAt, "outcome" to "done"))
            .commit().await()
        pending = null
        return R.string.camera_finished
    }

    private suspend fun takePicture(imageCapture: ImageCapture, file: File): Timestamp =
        suspendCancellableCoroutine { continuation ->
            imageCapture.takePicture(
                ImageCapture.OutputFileOptions.Builder(file).build(),
                ContextCompat.getMainExecutor(this),
                object : ImageCapture.OnImageSavedCallback {
                    override fun onImageSaved(result: ImageCapture.OutputFileResults) {
                        if (continuation.isActive) continuation.resume(Timestamp.now())
                    }

                    override fun onError(exception: ImageCaptureException) {
                        if (continuation.isActive) continuation.resumeWithException(exception)
                    }
                }
            )
        }

    private fun showNotification() {
        val open = PendingIntent.getActivity(this, 0, CameraRequestActivity.statusIntent(this),
            PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 0, Intent(this, javaClass).setAction(STOP),
            PendingIntent.FLAG_IMMUTABLE)
        val notification = NotificationCompat.Builder(this, CameraRequest.CHANNEL)
            .setSmallIcon(R.drawable.ic_wifi_status)
            .setContentTitle(getString(R.string.camera_active))
            .setContentText(getString(R.string.camera_active_hint))
            .setContentIntent(open)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setOngoing(true)
            .setDeleteIntent(stop)
            .addAction(0, getString(R.string.camera_stop), stop)
            .build()
        val type = if (Build.VERSION.SDK_INT >= 30) ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA else 0
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, type)
    }

    private fun notificationVisible(): Boolean =
        CameraRequest.notificationManager(this).activeNotifications.any { it.id == NOTIFICATION_ID }

    private fun releaseCamera() {
        capture?.let { provider?.unbind(it) }
        capture = null
    }

    override fun onDestroy() {
        captureJob?.cancel()
        releaseCamera()
        file?.delete()
        pending?.let { CameraSnapshots.request(it.familyId, it.photoId).update("status", "failed") }
        if (mutableStatus.value == R.string.camera_active) mutableStatus.value = R.string.camera_inactive
        super.onDestroy()
        DeviceDiagnostics.record(this, "ဝန်ဆောင်မှု ရပ်ဆိုင်း — CameraSnapshotService")
    }

    companion object {
        private const val NOTIFICATION_ID = 120
        private const val STOP = "com.sunny.guardian.child.camera.STOP"
        private val mutableStatus = MutableStateFlow(R.string.camera_inactive)
        val status = mutableStatus.asStateFlow()

        fun stop(context: Context) {
            context.stopService(Intent(context, CameraSnapshotService::class.java))
        }
    }
}
