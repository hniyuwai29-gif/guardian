package com.sunny.guardian.child.camera

import com.sunny.guardian.child.diagnostics.DeviceDiagnostics
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.os.Build
import android.util.Log
import android.util.Size
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.lifecycle.awaitInstance
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.Source
import com.sunny.guardian.child.R
import com.sunny.guardian.child.locking.acknowledgeLiveSession
import com.sunny.guardian.core.firebase.CameraLiveSessions
import com.sunny.guardian.core.media.MediaStorage
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

class CameraLiveService : LifecycleService() {
    override fun onCreate() {
        super.onCreate()
        DeviceDiagnostics.record(this, "ဝန်ဆောင်မှု စတင် — CameraLiveService")
    }

    private var request: CameraLiveRequest? = null
    private var listener: ListenerRegistration? = null
    private var provider: ProcessCameraProvider? = null
    private var camera: Camera? = null
    private var capture: ImageCapture? = null
    private var torchApplied = false
    private var previous: String? = null
    private var published: String? = null
    private var pendingFrame: String? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        if (intent?.action == STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (request != null) return START_NOT_STICKY
        val incoming = CameraLiveRequest.from(this, intent)
        request = incoming
        if (incoming == null || !CameraRequest.allowed(this)) {
            stopSelf()
            return START_NOT_STICKY
        }
        try {
            showNotification()
        } catch (_: RuntimeException) {
            stopSelf()
            return START_NOT_STICKY
        }
        lifecycleScope.launch {
            try {
                stream(incoming)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w(TAG, "Live camera session stopped", error)
            } finally {
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    private suspend fun stream(request: CameraLiveRequest) {
        val snapshot = withTimeout(5_000) { request.document.get(Source.SERVER).await() }
        if (!request.matches(snapshot) || snapshot.getString("phase") != "requested") return
        val facing = snapshot.getString("facing") ?: return
        val tier = Tier.of(snapshot.getString("frameTier"))

        withTimeout(3_000) {
            while (!notificationVisible()) {
                check(CameraRequest.allowed(this@CameraLiveService))
                delay(100)
            }
        }
        if (!request.transition("requested", "live")) return
        listener = request.document.addSnapshotListener { current, error ->
            if (error != null || current == null || !request.matches(current) ||
                current.getString("phase") != "live"
            ) {
                stopSelf()
                return@addSnapshotListener
            }
            current.getBoolean("torchRequested")?.let { wanted ->
                if (wanted != torchApplied) applyTorch(request, wanted)
            }
        }
        check(canShare(request))
        bindCamera(facing, tier)
        if (!acknowledgeLiveSession(request.document, request.sessionId)) return
        mutableSharing.value = true
        lifecycleScope.launch {
            while (canShare(request)) delay(250)
            stopSelf()
        }

        var sequence = 0L
        var failures = 0
        while (canShare(request)) {
            val bytes = captureFrame(tier)
            if (bytes == null) {
                if (++failures >= 5) return
                delay(500)
                continue
            }
            failures = 0
            if (!canShare(request)) return
            check(bytes.size.toLong() in 1..CameraLiveSessions.MAX_FRAME_BYTES)
            val frame = CameraLiveSessions.frame(request.familyId, request.sessionId, sequence)
            pendingFrame = frame
            MediaStorage.upload(frame, bytes, "image/jpeg")
            check(canShare(request))
            // Include the session ID so rules reject a delayed write to a replacement session.
            request.document.update("sessionId", request.sessionId, "latest", sequence).await()
            previous?.let { CoroutineScope(Dispatchers.IO).launch { deleteFrames(listOf(it)) } }
            previous = published
            published = frame
            pendingFrame = null
            sequence++
            delay(tier.delayMs)
        }
    }

    private suspend fun bindCamera(facing: String, tier: Tier) {
        val selector = when (facing) {
            "front" -> CameraSelector.DEFAULT_FRONT_CAMERA
            "back" -> CameraSelector.DEFAULT_BACK_CAMERA
            else -> error("Unknown camera facing")
        }
        val cameraProvider = ProcessCameraProvider.awaitInstance(this)
        provider = cameraProvider
        val resolution = ResolutionSelector.Builder()
            .setResolutionStrategy(ResolutionStrategy(tier.size, ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER))
            .build()
        val imageCapture = ImageCapture.Builder()
            .setResolutionSelector(resolution)
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
            .build()
        capture = imageCapture
        camera = cameraProvider.bindToLifecycle(this, selector, imageCapture)
    }

    private suspend fun captureFrame(tier: Tier): ByteArray? {
        val imageCapture = capture ?: return null
        val captured = suspendCancellableCoroutine<Pair<ByteArray, Int>?> { continuation ->
            imageCapture.takePicture(
                ContextCompat.getMainExecutor(this),
                object : ImageCapture.OnImageCapturedCallback() {
                    override fun onCaptureSuccess(image: ImageProxy) {
                        val result = try {
                            val buffer = image.planes[0].buffer
                            val bytes = ByteArray(buffer.remaining()).also { buffer.get(it) }
                            bytes to image.imageInfo.rotationDegrees
                        } catch (_: Exception) {
                            null
                        } finally {
                            image.close()
                        }
                        if (continuation.isActive) continuation.resume(result)
                    }

                    override fun onError(exception: ImageCaptureException) {
                        Log.w(TAG, "Live camera capture failed", exception)
                        if (continuation.isActive) continuation.resume(null)
                    }
                }
            )
        } ?: return null
        return withContext(Dispatchers.Default) {
            val (jpeg, rotation) = captured
            val bitmap = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size) ?: return@withContext null
            val rotated = if (rotation == 0) bitmap else Bitmap.createBitmap(
                bitmap, 0, 0, bitmap.width, bitmap.height,
                Matrix().apply { postRotate(rotation.toFloat()) }, true
            )
            try {
                ByteArrayOutputStream().use { buffer ->
                    check(rotated.compress(Bitmap.CompressFormat.JPEG, tier.quality, buffer))
                    buffer.toByteArray()
                }
            } finally {
                if (rotated !== bitmap) rotated.recycle()
                bitmap.recycle()
            }
        }
    }

    private fun applyTorch(request: CameraLiveRequest, on: Boolean) {
        val bound = camera ?: return
        if (!bound.cameraInfo.hasFlashUnit()) {
            writeTorchState(request, "unavailable")
            return
        }
        // CameraX drives CameraManager.setTorchMode under the hood and keeps the
        // torch lit across captures, unlike a raw setTorchMode call.
        val future = bound.cameraControl.enableTorch(on)
        future.addListener({
            try {
                future.get()
                torchApplied = on
                writeTorchState(request, if (on) "on" else "off")
            } catch (error: Exception) {
                Log.w(TAG, "Could not change camera torch", error)
                writeTorchState(request, "unavailable")
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun writeTorchState(request: CameraLiveRequest, state: String) {
        lifecycleScope.launch {
            try {
                request.document.update("torchState", state).await()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // Session may already have ended; the parent keeps the last state.
            }
        }
    }

    private fun showNotification() {
        val open = PendingIntent.getActivity(this, NOTIFICATION_ID, Intent(this, CameraLiveActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, NOTIFICATION_ID, Intent(this, javaClass).setAction(STOP),
            PendingIntent.FLAG_IMMUTABLE)
        val notification = NotificationCompat.Builder(this, CameraRequest.CHANNEL)
            .setSmallIcon(R.drawable.ic_wifi_status)
            .setContentTitle(getString(R.string.camera_live_active))
            .setContentText(getString(R.string.camera_live_active_hint))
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

    private fun canShare(request: CameraLiveRequest): Boolean =
        request.matchesFamily(this) && CameraRequest.allowed(this) && notificationVisible()

    private fun CameraLiveRequest.matchesFamily(context: Context): Boolean =
        com.sunny.guardian.child.FamilyPreferences.getFamilyId(context) == familyId

    private suspend fun deleteFrames(frames: List<String>) {
        try {
            MediaStorage.delete(frames)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Log.w(TAG, "Could not remove live camera frames", error)
        }
    }

    override fun onDestroy() {
        listener?.remove()
        if (torchApplied) {
            try {
                camera?.cameraControl?.enableTorch(false)
            } catch (_: Exception) {
            }
            torchApplied = false
        }
        capture?.let { provider?.unbind(it) }
        capture = null
        camera = null
        mutableSharing.value = false
        val frames = listOfNotNull(pendingFrame, published, previous)
        CoroutineScope(Dispatchers.IO).launch { deleteFrames(frames) }
        request?.let { stopped ->
            CoroutineScope(Dispatchers.IO).launch {
                try {
                    withTimeoutOrNull(3_000) { stopped.transition(null, "ended") }
                } catch (error: Exception) {
                    Log.w(TAG, "Could not update stopped camera session", error)
                }
            }
        }
        super.onDestroy()
        DeviceDiagnostics.record(this, "ဝန်ဆောင်မှု ရပ်ဆိုင်း — CameraLiveService")
    }

    private enum class Tier(val size: Size, val delayMs: Long, val quality: Int) {
        LOW(Size(800, 600), 2_000, 60),
        MEDIUM(Size(1280, 960), 500, 70),
        HIGH(Size(1600, 1200), 200, 75);

        companion object {
            fun of(name: String?): Tier = when (name) {
                "low" -> LOW
                "high" -> HIGH
                else -> MEDIUM
            }
        }
    }

    companion object {
        private const val TAG = "GuardianCameraLive"
        private const val NOTIFICATION_ID = 123
        private const val STOP = "com.sunny.guardian.child.camera.LIVE_STOP"
        private val mutableSharing = MutableStateFlow(false)
        val sharing = mutableSharing.asStateFlow()

        fun stop(context: Context) {
            context.stopService(Intent(context, CameraLiveService::class.java))
        }
    }
}
