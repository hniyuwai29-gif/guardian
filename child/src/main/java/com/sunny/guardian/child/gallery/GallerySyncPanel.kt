package com.sunny.guardian.child.gallery

import android.Manifest
import android.app.NotificationManager
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.google.firebase.FirebaseApp
import com.sunny.guardian.child.R
import kotlinx.coroutines.delay

@Composable
internal fun GallerySyncPanel() {
    val context = LocalContext.current
    val configured = FirebaseApp.getApps(context).isNotEmpty()
    var active by remember { mutableStateOf(false) }
    var permissionNeeded by remember { mutableStateOf(false) }

    fun updateStatus() {
        active = GallerySync.hasMediaAccess(context) && GallerySync.isVisible(context)
    }

    fun enable() {
        permissionNeeded = !GallerySync.enable(context)
        updateStatus()
    }

    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        enable()
    }
    val mediaPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (GallerySync.hasMediaAccess(context) && Build.VERSION.SDK_INT >= 33 &&
            !context.getSystemService(NotificationManager::class.java).areNotificationsEnabled()
        ) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            enable()
        }
    }

    LaunchedEffect(context) {
        while (true) {
            updateStatus()
            delay(1000)
        }
    }

    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.gallery_title))
            Text(stringResource(R.string.gallery_disclosure))
            Text(stringResource(when {
                !configured -> R.string.gallery_unavailable
                active -> R.string.gallery_active
                else -> R.string.gallery_inactive
            }))
            if (configured) {
                Button(onClick = {
                    permissionNeeded = false
                    if (active) {
                        GallerySync.disable(context)
                        updateStatus()
                    } else {
                        val permissions = buildList {
                            add(GallerySync.mediaPermission)
                            if (Build.VERSION.SDK_INT >= 34) add(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
                        }
                        mediaPermission.launch(permissions.toTypedArray())
                    }
                }) {
                    Text(stringResource(if (active) R.string.gallery_disable else R.string.gallery_enable))
                }
            }
            if (permissionNeeded) {
                Text(stringResource(R.string.gallery_permissions))
                Button(onClick = {
                    context.startActivity(
                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                            .setData(android.net.Uri.fromParts("package", context.packageName, null))
                    )
                }) {
                    Text(stringResource(R.string.gallery_settings))
                }
            }
        }
    }
}
