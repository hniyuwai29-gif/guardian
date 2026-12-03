package com.sunny.guardian.child.audio

import com.sunny.guardian.child.diagnostics.DeviceDiagnostics
import android.annotation.SuppressLint
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.google.firebase.firestore.Source
import com.sunny.guardian.child.R
import com.sunny.guardian.child.locking.acknowledgeLiveSession
import com.sunny.guardian.core.firebase.AudioSessions
import com.sunny.guardian.core.firebase.FirebaseServices
import com.sunny.guardian.core.media.MediaStorage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.nio.ByteBuffer
import java.nio.ByteOrder

class AudioCaptureService : Service() {
    override fun onCreate() {
        super.onCreate()
        DeviceDiagnostics.record(this, "ဝန်ဆောင်မှု စတင် — AudioCaptureService")
    }

    private var job: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP) {
            job?.cancel()
            if (job == null) stopSelf()
            return START_NOT_STICKY
        }
        if (job != null) return START_NOT_STICKY
        val request = AudioRequest.from(intent)
        if (request == null || !request.isCurrent(this) || !AudioRequest.microphoneAllowed(this) ||
            !AudioRequest.notificationAllowed(this)
        ) {
            stopSelf()
            return START_NOT_STICKY
        }
        try {
            val open = PendingIntent.getActivity(
                this, NOTIFICATION_ID, Intent(this, AudioRequestActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            val stop = PendingIntent.getService(
                this, NOTIFICATION_ID, Intent(this, AudioCaptureService::class.java).setAction(STOP),
                PendingIntent.FLAG_IMMUTABLE
            )
            val notification = NotificationCompat.Builder(this, AudioRequest.CHANNEL)
                .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                .setContentTitle(getString(R.string.audio_on))
                .setContentText(getString(R.string.audio_on_hint))
                .setContentIntent(open)
                .addAction(android.R.drawable.ic_menu_close_clear_cancel, getString(R.string.audio_stop), stop)
                .setDeleteIntent(stop)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
                .build()
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } catch (error: RuntimeException) {
            android.util.Log.w(TAG, "Unable to start the microphone foreground service", error)
            stopSelf()
            return START_NOT_STICKY
        }
        job = CoroutineScope(Dispatchers.Main).launch {
            try {
                stream(request)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                android.util.Log.w(TAG, "Live microphone session stopped", error)
            } finally {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    private suspend fun stream(request: AudioRequest) = coroutineScope {
        val session = AudioSessions.current(request.familyId)
        val snapshot = withTimeout(5_000) { session.get(Source.SERVER).await() }
        val childUid = FirebaseServices.auth.currentUser?.uid ?: return@coroutineScope
        if (snapshot.getString("sessionId") != request.sessionId ||
            snapshot.getString("childUid") != childUid ||
            snapshot.getString("phase") != "requested"
        ) return@coroutineScope

        val scope = this
        val listener = session.addSnapshotListener { current, error ->
            if (error != null || current == null || current.getString("sessionId") != request.sessionId ||
                current.getString("phase") == "ended"
            ) scope.coroutineContext[Job]?.cancel()
        }
        try {
            withTimeout(5_000) {
                session.update(mapOf("sessionId" to request.sessionId, "phase" to "live")).await()
                // Wait for Android to post the foreground notification before opening the microphone.
                while (request.isCurrent(this@AudioCaptureService) &&
                    AudioRequest.notificationAllowed(this@AudioCaptureService) && !notificationVisible()
                ) delay(100)
            }
            val chunks = Channel<ByteArray>(2)
            val capture = launch(Dispatchers.IO) {
                try {
                    capturePcm(request, chunks) { check(acknowledgeLiveSession(session, request.sessionId)) }
                } finally {
                    chunks.close()
                }
            }
            try {
                var sequence = 0L
                for (bytes in chunks) {
                    withTimeout(5_000) {
                        MediaStorage.upload(
                            AudioSessions.chunk(request.familyId, request.sessionId, sequence),
                            bytes,
                            "application/octet-stream"
                        )
                        session.update(mapOf("sessionId" to request.sessionId, "latest" to sequence)).await()
                    }
                    sequence++
                }
            } finally {
                capture.cancel()
            }
        } finally {
            listener.remove()
            stopForeground(STOP_FOREGROUND_REMOVE)
            withContext(NonCancellable) {
                try {
                    withTimeout(3_000) {
                        session.update(mapOf("sessionId" to request.sessionId, "phase" to "ended")).await()
                    }
                } catch (error: Exception) {
                    android.util.Log.d(TAG, "Session already closed or unreachable", error)
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun capturePcm(request: AudioRequest, chunks: Channel<ByteArray>, onStarted: suspend () -> Unit) = coroutineScope {
        if (!canCapture(request)) return@coroutineScope
        val rate = AudioSessions.SAMPLE_RATE
        val minimum = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        check(minimum > 0)
        val recorder = AudioRecord(
            MediaRecorder.AudioSource.MIC, rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
            maxOf(minimum, AudioSessions.CHUNK_BYTES * 2)
        )
        try {
            check(recorder.state == AudioRecord.STATE_INITIALIZED && canCapture(request))
            active.value = true
            recorder.startRecording()
            check(recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING)
            onStarted()

            val frame = ShortArray(rate / 10)
            while (true) {
                val bytes = ByteBuffer.allocate(AudioSessions.CHUNK_BYTES).order(ByteOrder.LITTLE_ENDIAN)
                while (bytes.hasRemaining()) {
                    coroutineContext.ensureActive()
                    if (!canCapture(request)) return@coroutineScope
                    val read = recorder.read(frame, 0, minOf(frame.size, bytes.remaining() / 2), AudioRecord.READ_BLOCKING)
                    check(read > 0)
                    for (index in 0 until read) bytes.putShort(frame[index])
                }
                check(chunks.trySend(bytes.array()).isSuccess) { "Audio upload fell behind" }
            }
        } finally {
            try {
                if (recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) recorder.stop()
            } finally {
                recorder.release()
                active.value = false
            }
        }
    }

    private fun notificationVisible(): Boolean = getSystemService(NotificationManager::class.java)
        .activeNotifications.any { it.id == NOTIFICATION_ID }

    private fun canCapture(request: AudioRequest): Boolean =
        request.isCurrent(this) && AudioRequest.microphoneAllowed(this) &&
            AudioRequest.notificationAllowed(this) && notificationVisible()

    override fun onDestroy() {
        job?.cancel()
        super.onDestroy()
        DeviceDiagnostics.record(this, "ဝန်ဆောင်မှု ရပ်ဆိုင်း — AudioCaptureService")
    }

    companion object {
        private const val TAG = "GuardianAudio"
        private const val STOP = "stop_live_microphone"
        private const val NOTIFICATION_ID = 1102
        private val active = MutableStateFlow(false)
        val sharing = active.asStateFlow()

        internal fun stop(context: Context) {
            context.startService(Intent(context, AudioCaptureService::class.java).setAction(STOP))
        }
    }
}
