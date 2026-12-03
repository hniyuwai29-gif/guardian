package com.sunny.guardian.parent.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.google.firebase.firestore.MetadataChanges
import com.sunny.guardian.core.firebase.AudioSessions
import com.sunny.guardian.parent.commands.awaitSessionCommand
import com.sunny.guardian.parent.commands.sendSessionCommand
import com.sunny.guardian.parent.commands.sessionCommandStatus
import com.sunny.guardian.parent.R
import com.sunny.guardian.core.media.MediaStorage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID

@Composable
internal fun AudioScreen(familyId: String, lifecycle: Lifecycle) {
    val scope = rememberCoroutineScope()
    val session = remember { AudioScreenSession() }
    var openSessionId by remember(familyId) { mutableStateOf<String?>(null) }
    var commandId by rememberSaveable(familyId) { mutableStateOf<String?>(null) }
    val commandStatus = sessionCommandStatus(familyId, commandId)
    var status by remember { mutableIntStateOf(R.string.audio_ready) }

    DisposableEffect(familyId) {
        val registration = AudioSessions.current(familyId)
            .addSnapshotListener(MetadataChanges.INCLUDE) { snapshot, error ->
                if (error != null) {
                    openSessionId = null
                } else if (snapshot != null && !snapshot.metadata.isFromCache) {
                    val phase = snapshot.getString("phase")
                    openSessionId = snapshot.getString("sessionId")
                        ?.takeIf { phase == "requested" || phase == "live" }
                }
            }
        onDispose { registration.remove() }
    }

    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) session.job?.cancel()
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            session.job?.cancel()
        }
    }

    Column(Modifier.fillMaxWidth().padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(stringResource(R.string.audio_title), style = MaterialTheme.typography.headlineSmall)
        Text(stringResource(R.string.audio_description))
        Text(stringResource(status))
        if (commandId != null) Text(stringResource(commandStatus))
        val running = status == R.string.audio_waiting || status == R.string.audio_playing
        val existingSession = openSessionId
        Button(
            onClick = {
                if (session.job?.isActive == true) {
                    if (running) session.job?.cancel()
                } else {
                    if (session.job?.isCompleted == false) return@Button
                    session.job = scope.launch {
                        if (existingSession != null) {
                            try {
                                commandId = closeSession(familyId, existingSession)
                                status = R.string.audio_ended
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (_: Exception) {
                                status = R.string.audio_error
                            }
                            return@launch
                        }
                        status = R.string.audio_waiting
                        try {
                            listen(familyId, { commandId = it }) { status = R.string.audio_playing }
                            status = R.string.audio_ended
                        } catch (cancelled: CancellationException) {
                            status = R.string.audio_ended
                            throw cancelled
                        } catch (_: Exception) {
                            status = R.string.audio_error
                        }
                    }
                }
            }
        ) {
            Text(stringResource(if (running || existingSession != null) R.string.audio_stop else R.string.audio_request))
        }
        Text("အသံဖမ်း မှတ်တမ်းများ", style = MaterialTheme.typography.titleMedium)
        Text("သိမ်းထားသော အသံမှတ်တမ်း မရှိပါ")
    }
}

private class AudioScreenSession(var job: Job? = null)

private data class LiveState(val phase: String, val latest: Long)

private suspend fun listen(familyId: String, onCommand: (String) -> Unit, onPlaying: () -> Unit) {
    val sessionId = UUID.randomUUID().toString().replace("-", "")
    var startId: String? = null
    var stopRequired = true
    try {
        val commandId = withContext(NonCancellable) {
            sendSessionCommand(familyId, "audio_start", mapOf("sessionId" to sessionId)).also {
                startId = it
                onCommand(it)
            }
        }
        if (awaitSessionCommand(familyId, commandId) == "done") {
            playSession(familyId, sessionId, onPlaying)
        }
        stopRequired = false
    } finally {
        if (startId != null && stopRequired) withContext(NonCancellable) {
            try {
                onCommand(closeSession(familyId, sessionId))
            } catch (error: Exception) {
                android.util.Log.d("GuardianAudio", "Remote stop failed", error)
            }
        }
    }
}

private suspend fun closeSession(familyId: String, sessionId: String): String =
    sendSessionCommand(familyId, "audio_stop", mapOf("sessionId" to sessionId))

private suspend fun playSession(familyId: String, sessionId: String, onPlaying: () -> Unit) = coroutineScope {
    val latest = MutableStateFlow<Long?>(null)
    val monitor = launch {
        sessionUpdates(familyId, sessionId).takeWhile { it.phase != "ended" }.collect {
            if (it.phase == "live" && it.latest >= 0) latest.value = it.latest
        }
    }
    val player = launch(Dispatchers.IO) {
        latest.filterNotNull().first()
        val track = createTrack()
        try {
            check(track.state == AudioTrack.STATE_INITIALIZED)
            track.play()
            var next = 0L
            while (true) {
                ensureActive()
                val newest = latest.filterNotNull().first { it >= next }
                // Skip a backlog so reconnection resumes close to the live edge.
                next = maxOf(next, newest - 1)
                val bytes = withTimeoutOrNull(5_000) {
                    MediaStorage.getBytes(AudioSessions.chunk(familyId, sessionId, next), AudioSessions.CHUNK_BYTES.toLong())
                } ?: error("Audio download timed out")
                check(bytes.size == AudioSessions.CHUNK_BYTES)
                withContext(Dispatchers.Main) { onPlaying() }
                var offset = 0
                while (offset < bytes.size) {
                    ensureActive()
                    val written = track.write(bytes, offset, bytes.size - offset, AudioTrack.WRITE_NON_BLOCKING)
                    check(written >= 0)
                    offset += written
                    if (written == 0) delay(20)
                }
                next++
            }
        } finally {
            track.release()
        }
    }
    try {
        monitor.join()
    } finally {
        player.cancel()
    }
}

private fun sessionUpdates(familyId: String, sessionId: String) = callbackFlow {
    val registration = AudioSessions.current(familyId).addSnapshotListener(MetadataChanges.INCLUDE) { snapshot, error ->
        when {
            error != null -> close(error)
            snapshot != null && !snapshot.metadata.isFromCache -> {
                if (snapshot.getString("sessionId") != sessionId) {
                    trySend(LiveState("ended", -1))
                } else {
                    trySend(LiveState(snapshot.getString("phase").orEmpty(), snapshot.getLong("latest") ?: -1))
                }
            }
        }
    }
    awaitClose { registration.remove() }
}

private fun createTrack(): AudioTrack {
    val rate = AudioSessions.SAMPLE_RATE
    val channels = AudioFormat.CHANNEL_OUT_MONO
    val encoding = AudioFormat.ENCODING_PCM_16BIT
    val minimum = AudioTrack.getMinBufferSize(rate, channels, encoding)
    check(minimum > 0)
    return AudioTrack.Builder()
        .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
        .setAudioFormat(AudioFormat.Builder().setSampleRate(rate).setChannelMask(channels).setEncoding(encoding).build())
        .setTransferMode(AudioTrack.MODE_STREAM)
        .setBufferSizeInBytes(maxOf(minimum, rate / 2))
        .build()
}
