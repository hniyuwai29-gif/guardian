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
import com.sunny.guardian.child.R
import com.sunny.guardian.child.polish.ChildSetupActivity

class CameraRequestActivity : ComponentActivity() {
    private var request: CameraRequest? = null
    private var missingPermissions by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) request = CameraRequest.from(this, intent)
        setContent {
            val status by CameraSnapshotService.status.collectAsState()
            MaterialTheme {
                Column(
                    Modifier.fillMaxSize().systemBarsPadding().padding(24.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Text(stringResource(R.string.camera_channel), style = MaterialTheme.typography.headlineSmall)
                    Text(stringResource(if (missingPermissions) R.string.camera_permissions else status))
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

    override fun onPostResume() {
        super.onPostResume()
        val pending = request ?: return
        request = null
        missingPermissions = !pending.start(this)
    }

    companion object {
        fun statusIntent(context: Context) = Intent(context, CameraRequestActivity::class.java)
    }
}
