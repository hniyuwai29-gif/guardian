package com.sunny.guardian.child.screen

import android.app.Activity
import android.content.Intent
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.os.Build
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.google.firebase.Timestamp
import com.google.firebase.firestore.Source
import com.sunny.guardian.child.R
import com.sunny.guardian.child.locking.declineSessionCommand
import com.sunny.guardian.child.polish.ChildSetupActivity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

class ScreenRequestActivity : ComponentActivity() {
    private var status by mutableStateOf(R.string.screen_inactive)
    private val consent = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val request = ScreenRequest.from(this, intent)
        val data = result.data
        if (request != null) {
            if (result.resultCode == Activity.RESULT_OK && data != null && ScreenRequest.notificationsAllowed(this)) {
                try {
                    val service = request.intent(this, ScreenCaptureService::class.java)
                        .putExtra(ScreenCaptureService.CONSENT, data)
                    ContextCompat.startForegroundService(this, service)
                    status = R.string.screen_inactive
                } catch (_: RuntimeException) {
                    endRequest(request, R.string.screen_error)
                }
            } else {
                endRequest(request, R.string.screen_inactive, declined = result.resultCode == Activity.RESULT_CANCELED)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                val sharing by ScreenCaptureService.sharing.collectAsState()
                Column(
                    Modifier.fillMaxSize().systemBarsPadding().padding(24.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Text(stringResource(R.string.screen_title), style = MaterialTheme.typography.headlineSmall)
                    if (sharing) {
                        ScreenSharingStatus { ScreenCaptureService.stop(this@ScreenRequestActivity) }
                    } else {
                        Text(stringResource(status))
                        if (status == R.string.screen_notifications_required) {
                            Button(onClick = {
                                startActivity(Intent(this@ScreenRequestActivity, ChildSetupActivity::class.java))
                            }) { Text(stringResource(R.string.setup_title)) }
                        }
                    }
                }
            }
        }
        consentLaunched = savedInstanceState?.getBoolean("consentLaunched") == true
        if (!consentLaunched) {
            ScreenRequest.from(this, intent)?.let(::requestConsent)
        }
    }

    private var consentLaunched = false

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("consentLaunched", consentLaunched)
        super.onSaveInstanceState(outState)
    }

    private fun requestConsent(request: ScreenRequest) {
        lifecycleScope.launch {
            try {
                val snapshot = request.document.get(Source.SERVER).await()
                if (!request.matches(snapshot) || snapshot.getString("phase") != "requested" ||
                    snapshot.getTimestamp("expiresAt")?.let { Timestamp.now() < it } != true
                ) return@launch
                if (!ScreenRequest.notificationsAllowed(this@ScreenRequestActivity)) {
                    endRequest(request, R.string.screen_notifications_required)
                    return@launch
                }
                status = R.string.screen_request_hint
                val manager = getSystemService(MediaProjectionManager::class.java)
                val captureIntent = if (Build.VERSION.SDK_INT >= 34) {
                    manager.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
                } else {
                    manager.createScreenCaptureIntent()
                }
                consent.launch(captureIntent)
                consentLaunched = true
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                status = R.string.screen_error
            }
        }
    }

    private fun endRequest(request: ScreenRequest, message: Int, declined: Boolean = false) {
        status = message
        lifecycleScope.launch {
            try {
                if (declined) declineSessionCommand(request.document, request.sessionId)
                else request.transition("requested", "ended")
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                status = R.string.screen_error
            }
        }
    }
}

@Composable
internal fun ScreenSharingStatus(onStop: () -> Unit) {
    Text(stringResource(R.string.screen_active))
    Button(onClick = onStop) { Text(stringResource(R.string.screen_stop)) }
}
