package com.sunny.guardian.child.camera

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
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
import com.sunny.guardian.child.R
import com.sunny.guardian.child.locking.declineSessionCommand
import com.sunny.guardian.core.firebase.CameraLiveSessions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

class CameraLiveActivity : ComponentActivity() {
    private var status by mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val request = CameraLiveRequest.from(this, intent)
        setContent {
            DisposableEffect(request) {
                val registration = request?.let {
                    CameraLiveSessions.current(it.familyId).addSnapshotListener { snapshot, error ->
                        if (error != null) {
                            status = R.string.camera_failed
                        } else if (snapshot != null && !snapshot.metadata.isFromCache &&
                            (snapshot.getString("sessionId") != it.sessionId || snapshot.getString("phase") == "ended")
                        ) {
                            status = R.string.camera_inactive
                        }
                    }
                }
                onDispose { registration?.remove() }
            }
            MaterialTheme {
                val sharing by CameraLiveService.sharing.collectAsState()
                Column(
                    Modifier.fillMaxSize().systemBarsPadding().padding(24.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Text(stringResource(R.string.camera_channel), style = MaterialTheme.typography.headlineSmall)
                    when {
                        sharing -> {
                            Text(stringResource(R.string.camera_live_active))
                            Button(onClick = { CameraLiveService.stop(this@CameraLiveActivity) }) {
                                Text(stringResource(R.string.camera_stop))
                            }
                        }
                        status != 0 -> Text(stringResource(status))
                        request != null -> {
                            Text(stringResource(R.string.camera_live_approval_hint))
                            Button(onClick = { approve(request) }) { Text(stringResource(R.string.camera_live_approve)) }
                            Button(onClick = { decline(request) }) { Text(stringResource(R.string.audio_decline)) }
                        }
                        else -> Text(stringResource(R.string.camera_inactive))
                    }
                }
            }
        }
    }

    private fun approve(request: CameraLiveRequest) {
        if (!CameraRequest.allowed(this)) {
            status = R.string.camera_permissions
            return
        }
        try {
            ContextCompat.startForegroundService(this, request.intent(this, CameraLiveService::class.java))
            status = R.string.camera_live_starting
            lifecycleScope.launch {
                delay(8_000)
                if (status == R.string.camera_live_starting) status = R.string.camera_inactive
            }
        } catch (_: IllegalStateException) {
            status = R.string.camera_failed
        } catch (_: SecurityException) {
            status = R.string.camera_failed
        }
    }

    private fun decline(request: CameraLiveRequest) {
        status = R.string.camera_inactive
        lifecycleScope.launch {
            try {
                withTimeout(5_000) {
                    declineSessionCommand(request.document, request.sessionId)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                status = R.string.camera_failed
            }
        }
    }
}
