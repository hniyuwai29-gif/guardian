package com.sunny.guardian.child.camera

import android.content.Context
import android.content.Intent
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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import com.sunny.guardian.child.R
import com.sunny.guardian.child.locking.declineSessionCommand
import com.sunny.guardian.child.polish.ChildSetupActivity
import com.sunny.guardian.core.firebase.CameraSnapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

class CameraRequestActivity : ComponentActivity() {
    private var request by mutableStateOf<CameraRequest?>(null)
    private var missingPermissions by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        request = if (savedInstanceState?.getBoolean("promptAnswered") == true) null
            else CameraRequest.from(this, intent)
        setContent {
            val status by CameraSnapshotService.status.collectAsState()
            MaterialTheme {
                Column(
                    Modifier.fillMaxSize().systemBarsPadding().padding(24.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Text(stringResource(R.string.camera_channel), style = MaterialTheme.typography.headlineSmall)
                    Text(stringResource(if (missingPermissions) R.string.camera_permissions else status))
                    request?.let { pending ->
                        Text(stringResource(R.string.camera_approval_hint))
                        Button(onClick = {
                            missingPermissions = !pending.start(this@CameraRequestActivity)
                            if (!missingPermissions) request = null
                        }) { Text(stringResource(R.string.audio_approve)) }
                        Button(onClick = {
                            request = null
                            decline(pending)
                        }) { Text(stringResource(R.string.audio_decline)) }
                    }
                    if (status == R.string.camera_active) {
                        Button(onClick = { CameraSnapshotService.stop(this@CameraRequestActivity) }) {
                            Text(stringResource(R.string.camera_stop))
                        }
                    }
                    if (missingPermissions) {
                        Button(onClick = { startActivity(Intent(this@CameraRequestActivity, ChildSetupActivity::class.java)) }) {
                            Text(stringResource(R.string.setup_title))
                        }
                    }
                }
            }
        }
    }

    private fun decline(pending: CameraRequest) {
        lifecycleScope.launch {
            try {
                declineSessionCommand(CameraSnapshots.request(pending.familyId, pending.photoId))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                missingPermissions = false
            } finally {
                finish()
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("promptAnswered", request == null)
        super.onSaveInstanceState(outState)
    }

    companion object {
        fun statusIntent(context: Context) = Intent(context, CameraRequestActivity::class.java)
    }
}
