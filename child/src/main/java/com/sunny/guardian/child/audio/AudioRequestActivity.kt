package com.sunny.guardian.child.audio

import android.Manifest
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.google.firebase.firestore.Source
import com.sunny.guardian.child.R
import com.sunny.guardian.core.firebase.AudioSessions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout

class AudioRequestActivity : ComponentActivity() {
    private var status by mutableIntStateOf(0)
    private val microphonePermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        status = if (granted) 0 else R.string.audio_permissions
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val request = AudioRequest.from(intent)
        setContent {
            DisposableEffect(request) {
                val registration = request?.takeIf { it.isCurrent(this@AudioRequestActivity) }?.let {
                    AudioSessions.current(it.familyId).addSnapshotListener { snapshot, error ->
                        if (error != null) {
                            status = R.string.audio_unavailable
                        } else if (snapshot != null && !snapshot.metadata.isFromCache &&
                            (snapshot.getString("sessionId") != it.sessionId || snapshot.getString("phase") == "ended")
                        ) {
                            status = R.string.audio_inactive
                        }
                    }
                }
                onDispose { registration?.remove() }
            }
            MaterialTheme {
                val sharing by AudioCaptureService.sharing.collectAsState()
                Column(
                    Modifier.fillMaxSize().systemBarsPadding().padding(24.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Text(stringResource(R.string.audio_channel), style = MaterialTheme.typography.headlineSmall)
                    when {
                        sharing -> {
                            Text(stringResource(R.string.audio_on))
                            Button(onClick = { AudioCaptureService.stop(this@AudioRequestActivity) }) {
                                Text(stringResource(R.string.audio_stop))
                            }
                        }
                        status != 0 -> {
                            Text(stringResource(status))
                            if (status == R.string.audio_permissions && request?.isCurrent(this@AudioRequestActivity) == true) {
                                Button(onClick = { microphonePermission.launch(Manifest.permission.RECORD_AUDIO) }) {
                                    Text(stringResource(R.string.audio_grant_mic))
                                }
                            }
                        }
                        request?.isCurrent(this@AudioRequestActivity) == true -> {
                            Text(stringResource(R.string.audio_approval_hint))
                            Button(onClick = { approve(request) }) { Text(stringResource(R.string.audio_approve)) }
                            Button(onClick = { decline(request) }) { Text(stringResource(R.string.audio_decline)) }
                        }
                        else -> Text(stringResource(R.string.audio_inactive))
                    }
                }
            }
        }
    }

    private fun approve(request: AudioRequest) {
        if (!AudioRequest.microphoneAllowed(this)) {
            microphonePermission.launch(Manifest.permission.RECORD_AUDIO)
            return
        }
        if (!request.isCurrent(this) || !AudioRequest.notificationAllowed(this)) {
            status = R.string.audio_unavailable
            return
        }
        try {
            ContextCompat.startForegroundService(this, request.intent(this, AudioCaptureService::class.java))
            status = R.string.audio_starting
            lifecycleScope.launch {
                delay(6_000)
                if (status == R.string.audio_starting) status = R.string.audio_inactive
            }
        } catch (_: IllegalStateException) {
            status = R.string.audio_unavailable
        } catch (_: SecurityException) {
            status = R.string.audio_unavailable
        }
    }

    private fun decline(request: AudioRequest) {
        status = R.string.audio_inactive
        lifecycleScope.launch {
            try {
                withTimeout(5_000) {
                    val ref = AudioSessions.current(request.familyId)
                    val snapshot = ref.get(Source.SERVER).await()
                    if (snapshot.getString("sessionId") == request.sessionId && snapshot.getString("phase") == "requested") {
                        ref.update(mapOf("sessionId" to request.sessionId, "phase" to "ended")).await()
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                status = R.string.audio_unavailable
            }
        }
    }
}
