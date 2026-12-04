package com.sunny.guardian.child.screen

import com.sunny.guardian.child.diagnostics.DeviceDiagnostics
import android.app.Activity
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.IntentCompat
import com.google.firebase.firestore.ListenerRegistration
import com.sunny.guardian.child.FamilyPreferences
import com.sunny.guardian.child.R
import com.sunny.guardian.child.locking.acknowledgeLiveSession
import com.sunny.guardian.core.firebase.FirebaseServices
import com.sunny.guardian.core.firebase.Recordings
import com.sunny.guardian.core.firebase.ScreenSessions
import com.sunny.guardian.core.media.MediaStorage
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

class ScreenCaptureService : Service() {
    override fun onCreate() {
        super.onCreate()
        DeviceDiagnostics.record(this, "ဝန်ဆောင်မှု စတင် — ScreenCaptureService")
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var request: ScreenRequest? = null
    private var listener: ListenerRegistration? = null
    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var previous: String? = null
    private var published: String? = null
    private var pendingFrame: String? = null

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() = stopSelf()

        override fun onCapturedContentResize(width: Int, height: Int) {
            val virtualDisplay = display ?: return
            val next = newReader(width, height)
            try {
                virtualDisplay.resize(next.width, next.height, resources.displayMetrics.densityDpi)
                virtualDisplay.surface = next.surface
            } catch (error: RuntimeException) {
                next.close()
                stopSelf()
                return
            }
            reader?.close()
            reader = next
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (request != null) return START_NOT_STICKY

        val incoming = ScreenRequest.from(this, intent)
        val consent = intent?.let { IntentCompat.getParcelableExtra(it, CONSENT, Intent::class.java) }
        request = incoming
        if (incoming == null || consent == null || !ScreenRequest.notificationsAllowed(this)) {
            stopSelf()
            return START_NOT_STICKY
        }

        try {
            showNotification()
        } catch (_: RuntimeException) {
            stopSelf()
            return START_NOT_STICKY
        }

        scope.launch {
            try {
                withTimeout(3_000) {
                    while (!notificationVisible()) {
                        check(ScreenRequest.notificationsAllowed(this@ScreenCaptureService))
                        delay(100)
                    }
                }
                if (!incoming.transition("requested", "live")) return@launch
                listener = incoming.document.addSnapshotListener { snapshot, error ->
                    if (error != null || snapshot == null ||
                        !incoming.matches(snapshot) || snapshot.getString("phase") != "live"
                    ) stopSelf()
                }

                check(canShare(incoming))
                startProjection(consent)
                if (!acknowledgeLiveSession(incoming.document, incoming.sessionId)) return@launch
                mutableSharing.value = true
                launch {
                    while (canShare(incoming)) delay(250)
                    stopSelf()
                }
                stream(incoming)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                android.util.Log.w("GuardianScreen", "Screen capture stopped", error)
            } finally {
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    private fun showNotification() {
        val stop = PendingIntent.getService(
            this, NOTIFICATION_ID, Intent(this, ScreenCaptureService::class.java).setAction(STOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        val open = PendingIntent.getActivity(
            this, NOTIFICATION_ID, Intent(this, ScreenRequestActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(this, ScreenRequest.CHANNEL)
            .setSmallIcon(R.drawable.ic_wifi_status)
            .setContentTitle(getString(R.string.screen_active))
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(open)
            .setDeleteIntent(stop)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(0, getString(R.string.screen_stop), stop)
            .build()

        ServiceCompat.startForeground(
            this, NOTIFICATION_ID, notification,
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        )
    }

    private fun notificationVisible(): Boolean =
        ScreenRequest.notificationManager(this).activeNotifications.any { it.id == NOTIFICATION_ID }

    private fun canShare(request: ScreenRequest): Boolean =
        FamilyPreferences.getFamilyId(this) == request.familyId &&
            ScreenRequest.notificationsAllowed(this) && notificationVisible()

    private fun startProjection(consent: Intent) {
        val manager = getSystemService(MediaProjectionManager::class.java)
        val capture = checkNotNull(manager.getMediaProjection(Activity.RESULT_OK, consent))
        projection = capture
        capture.registerCallback(projectionCallback, Handler(Looper.getMainLooper()))

        val metrics = resources.displayMetrics
        val bounds = if (Build.VERSION.SDK_INT >= 30) {
            getSystemService(WindowManager::class.java).maximumWindowMetrics.bounds
        } else {
            null
        }
        val images = newReader(bounds?.width() ?: metrics.widthPixels, bounds?.height() ?: metrics.heightPixels)
        reader = images
        display = checkNotNull(capture.createVirtualDisplay(
            "Guardian", images.width, images.height, metrics.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, images.surface, null, null
        ))
    }

    private fun newReader(width: Int, height: Int): ImageReader {
        val longest = maxOf(width, height)
        val scale = minOf(640.0 / longest, 1.0)
        return ImageReader.newInstance(
            (width * scale).toInt().coerceAtLeast(1), (height * scale).toInt().coerceAtLeast(1),
            PixelFormat.RGBA_8888, 2
        )
    }

    private suspend fun stream(request: ScreenRequest) {
        var sequence = 0L
        var savedFrames = 0L
        var savedBytes = 0L
        var lastSavedAt = 0L
        val startedAt = System.currentTimeMillis()
        while (canShare(request)) {
            val bitmap = readFrame()
            if (bitmap != null) {
                val bytes = try {
                    withContext(Dispatchers.Default) {
                        ByteArrayOutputStream().use { buffer ->
                            check(bitmap.compress(Bitmap.CompressFormat.JPEG, 65, buffer))
                            buffer.toByteArray()
                        }
                    }
                } finally {
                    bitmap.recycle()
                }
                if (!canShare(request)) return
                check(bytes.size.toLong() in 1..ScreenSessions.MAX_FRAME_BYTES)
                val frame = ScreenSessions.frame(request.familyId, request.sessionId, sequence)
                pendingFrame = frame
                MediaStorage.upload(frame, bytes, "image/jpeg")
                check(canShare(request))
                // Include the session ID so rules reject a delayed write to a replacement session.
                request.document.update("sessionId", request.sessionId, "latest", sequence).await()
                previous?.let {
                    CoroutineScope(Dispatchers.IO).launch { deleteFrames(listOf(it)) }
                }
                previous = published
                published = frame
                pendingFrame = null
                sequence++
                val now = System.currentTimeMillis()
                if (savedFrames < Recordings.SCREEN_MAX_FRAMES &&
                    (savedFrames == 0L || now - lastSavedAt >= Recordings.SCREEN_FRAME_INTERVAL_MS)
                ) {
                    lastSavedAt = now
                    savedBytes += bytes.size
                    saveRecordingFrame(request, bytes, savedFrames, savedBytes, (now - startedAt) / 1000)
                    savedFrames++
                }
            }
            delay(750)
        }
    }

    private suspend fun saveRecordingFrame(
        request: ScreenRequest,
        bytes: ByteArray,
        index: Long,
        totalBytes: Long,
        durationSec: Long
    ) {
        try {
            MediaStorage.upload(
                Recordings.screenFrame(request.familyId, request.sessionId, index), bytes, "image/jpeg"
            )
            val indexDoc = Recordings.collection(request.familyId).document(Recordings.screenId(request.sessionId))
            if (index == 0L) {
                indexDoc.set(mapOf(
                    "type" to "screen",
                    "createdAt" to com.google.firebase.firestore.FieldValue.serverTimestamp(),
                    "storagePath" to Recordings.screenPrefix(request.familyId, request.sessionId),
                    "durationSec" to durationSec,
                    "sizeBytes" to totalBytes,
                    "sessionId" to request.sessionId,
                    "frameCount" to 1L
                )).await()
            } else {
                indexDoc.update(mapOf(
                    "frameCount" to index + 1,
                    "durationSec" to durationSec,
                    "sizeBytes" to totalBytes
                )).await()
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            android.util.Log.w("GuardianScreen", "Could not save a recording screenshot", error)
        }
    }

    private fun readFrame(): Bitmap? {
        return reader?.acquireLatestImage()?.use { image ->
            val plane = image.planes.first()
            val rowBytes = image.width * plane.pixelStride
            val pixels = if (rowBytes == plane.rowStride) {
                plane.buffer
            } else {
                ByteBuffer.allocate(rowBytes * image.height).apply {
                    val row = plane.buffer.duplicate()
                    repeat(image.height) { index ->
                        val start = index * plane.rowStride
                        row.limit(start + rowBytes)
                        row.position(start)
                        put(row)
                    }
                    rewind()
                }
            }
            Bitmap.createBitmap(image.width, image.height, Bitmap.Config.ARGB_8888).apply {
                copyPixelsFromBuffer(pixels)
            }
        }
    }

    override fun onDestroy() {
        scope.cancel()
        listener?.remove()
        projection?.unregisterCallback(projectionCallback)
        display?.release()
        reader?.close()
        projection?.stop()
        mutableSharing.value = false
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        val frames = listOfNotNull(pendingFrame, published, previous)
        CoroutineScope(Dispatchers.IO).launch { deleteFrames(frames) }
        request?.let { stopped ->
            CoroutineScope(Dispatchers.IO).launch {
                try {
                    stopped.transition(null, "ended")
                } catch (error: Exception) {
                    android.util.Log.w("GuardianScreen", "Could not update stopped session", error)
                }
            }
        }
        super.onDestroy()
        DeviceDiagnostics.record(this, "ဝန်ဆောင်မှု ရပ်ဆိုင်း — ScreenCaptureService")
    }

    private suspend fun deleteFrames(frames: List<String>) {
        try {
            MediaStorage.deleteScreenFrames(frames)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            android.util.Log.w("GuardianScreen", "Could not remove screen frames", error)
        }
    }

    companion object {
        const val CONSENT = "screenConsent"
        private const val NOTIFICATION_ID = 131
        private const val STOP = "com.sunny.guardian.child.screen.STOP"
        private val mutableSharing = MutableStateFlow(false)
        val sharing = mutableSharing.asStateFlow()

        fun stop(context: Context) {
            context.stopService(Intent(context, ScreenCaptureService::class.java))
        }
    }
}
