package com.sunny.guardian.child.polish

import com.sunny.guardian.child.diagnostics.SetupCheckActivity
import android.Manifest
import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.core.content.ContextCompat
import com.sunny.guardian.child.FamilyPreferences
import com.sunny.guardian.child.R
import com.sunny.guardian.child.blocking.AppBlockingGuideActivity
import com.sunny.guardian.child.blocking.BLOCKING_CONSENT
import com.sunny.guardian.child.blocking.isAppBlockingServiceEnabled
import com.sunny.guardian.child.apps.InstalledAppsSync
import com.sunny.guardian.child.communications.CallScreeningRole
import com.sunny.guardian.child.communications.CommunicationsSync
import com.sunny.guardian.child.communications.FilterSettingsStore
import com.sunny.guardian.child.gallery.GallerySync
import com.sunny.guardian.child.imagealerts.ImageScan
import com.sunny.guardian.child.audio.AudioRequest
import com.sunny.guardian.child.camera.CameraRequest
import com.sunny.guardian.child.screen.ScreenRequest
import com.sunny.guardian.child.screen.ScreenRequestActivity
import com.sunny.guardian.child.location.LocationForegroundService
import com.sunny.guardian.child.locking.LockCommandService
import com.sunny.guardian.child.notifications.NotificationSyncService
import com.sunny.guardian.child.usage.UsageStatsCollector
import com.sunny.guardian.child.usage.UsageTrackingConfig
import com.sunny.guardian.child.webfilter.WebFilterMonitor
import com.sunny.guardian.child.webfilter.WebFilterVpnService

class ChildSetupActivity : ComponentActivity() {
    private var permissions by mutableStateOf<List<PermissionStep>>(emptyList())

    private val photoPermission =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            refreshChecklist()
        }

    private val communicationsPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) {
            refreshChecklist()
        }

    private val smsPermissions =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            refreshChecklist()
        }

    private val callScreeningRole =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            refreshChecklist()
        }

    private val vpnPermission = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (VpnService.prepare(this) != null) {
            Toast.makeText(this, R.string.web_filter_permission_denied, Toast.LENGTH_LONG).show()
        }
        refreshChecklist()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            PolishScreen(R.string.setup_title, onBack = { finish() }) {
                Text(stringResource(R.string.setup_intro))
                Button(onClick = { startActivity(Intent(this@ChildSetupActivity, SetupCheckActivity::class.java)) }) {
                    Text(stringResource(R.string.install_check_title))
                }
                permissions.forEach { step -> PermissionCard(step) }
                Text(stringResource(R.string.setup_pair_again))
                Button(onClick = { startActivity(Intent(this@ChildSetupActivity, TransparencyActivity::class.java)) }) {
                    Text(stringResource(R.string.transparency_title))
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshChecklist()
    }

    private fun refreshChecklist() {
        WebFilterMonitor.refresh(this)
        CommunicationsSync.schedule(this)
        InstalledAppsSync.schedule(this)
        FilterSettingsStore.startListening(this)
        ImageScan.schedule(this)
        val appSettings = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))
        val usageAccess = UsageStatsCollector(this).hasUsageAccess()
        val accessibility = isAppBlockingServiceEnabled(this)
        val accessibilityConsent = FamilyPreferences.preferences(this).getBoolean(BLOCKING_CONSENT, false)
        val foregroundLocation = hasPermission(Manifest.permission.ACCESS_COARSE_LOCATION) ||
            hasPermission(Manifest.permission.ACCESS_FINE_LOCATION)
        val backgroundLocation = Build.VERSION.SDK_INT < 29 ||
            hasPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        val notifications = getSystemService(NotificationManager::class.java)
        val requiredChannels = listOf(
            UsageTrackingConfig.NOTIFICATION_CHANNEL_ID,
            LocationForegroundService.CHANNEL_ID,
            LockCommandService.CHANNEL_ID,
            GallerySync.CHANNEL,
            ImageScan.CHANNEL,
            AudioRequest.CHANNEL,
            CameraRequest.CHANNEL,
            ScreenRequest.CHANNEL,
            NotificationSyncService.CHANNEL_ID,
            CommunicationsSync.CHANNEL_ID,
            WebFilterVpnService.CHANNEL_ID
        )
        val notificationsEnabled = notifications.areNotificationsEnabled() && requiredChannels.none { id ->
            notifications.getNotificationChannel(id)?.importance == NotificationManager.IMPORTANCE_NONE
        }

        permissions = listOf(
            PermissionStep(
                R.string.web_filter_title,
                status(VpnService.prepare(this) == null),
                R.string.web_filter_permission_hint,
                R.string.web_filter_permission_action
            ) {
                val request = VpnService.prepare(this)
                if (request == null) {
                    WebFilterMonitor.refresh(this)
                } else {
                    try {
                        vpnPermission.launch(request)
                    } catch (_: ActivityNotFoundException) {
                        Toast.makeText(this, R.string.web_filter_permission_denied, Toast.LENGTH_LONG).show()
                    }
                }
            },
            PermissionStep(R.string.setup_usage, status(usageAccess), R.string.setup_usage_hint) {
                openSettings(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS), appSettings)
            },
            PermissionStep(
                R.string.setup_accessibility,
                if (accessibility && !accessibilityConsent) R.string.setup_accessibility_consent else status(accessibility),
                R.string.setup_accessibility_hint,
                R.string.setup_accessibility_review
            ) {
                startActivity(Intent(this, AppBlockingGuideActivity::class.java))
            },
            PermissionStep(
                R.string.setup_location,
                if (foregroundLocation && !backgroundLocation) R.string.setup_location_partial else status(foregroundLocation),
                if (Build.VERSION.SDK_INT >= 29) R.string.setup_location_hint else R.string.setup_location_legacy_hint
            ) {
                openSettings(appSettings)
            },
            PermissionStep(
                R.string.setup_photos,
                if (GallerySync.hasMediaAccess(this) && !hasPermission(GallerySync.mediaPermission)) {
                    R.string.setup_photos_partial
                } else {
                    status(GallerySync.hasMediaAccess(this))
                },
                if (Build.VERSION.SDK_INT >= 34) R.string.setup_photos_hint else R.string.setup_photos_legacy_hint,
                R.string.image_scan_photo_permission
            ) {
                if (hasPermission(GallerySync.mediaPermission) ||
                    (!GallerySync.hasMediaAccess(this) &&
                        !shouldShowRequestPermissionRationale(GallerySync.mediaPermission) &&
                        FamilyPreferences.preferences(this).getBoolean(PHOTO_PERMISSION_REQUESTED, false))
                ) {
                    openSettings(appSettings)
                } else {
                    FamilyPreferences.preferences(this).edit().putBoolean(PHOTO_PERMISSION_REQUESTED, true).apply()
                    photoPermission.launch(GallerySync.mediaPermissions())
                }
            },
            PermissionStep(
                R.string.setup_microphone,
                status(hasPermission(Manifest.permission.RECORD_AUDIO)),
                R.string.setup_microphone_hint
            ) {
                openSettings(appSettings)
            },
            PermissionStep(
                R.string.setup_camera,
                status(hasPermission(Manifest.permission.CAMERA)),
                R.string.setup_camera_hint
            ) {
                openSettings(appSettings)
            },
            PermissionStep(
                R.string.screen_title,
                R.string.setup_screen_session,
                R.string.setup_screen_hint,
                R.string.setup_screen_open
            ) {
                startActivity(Intent(this, ScreenRequestActivity::class.java))
            },
            PermissionStep(
                R.string.notification_sync_title,
                status(NotificationSyncService.isAccessGranted(this)),
                R.string.setup_notification_access_hint
            ) {
                openSettings(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            },
            PermissionStep(
                R.string.setup_communications_calls,
                status(hasPermission(Manifest.permission.READ_CALL_LOG)),
                R.string.setup_communications_calls_hint,
                R.string.setup_communications_allow
            ) {
                communicationsPermission.launch(Manifest.permission.READ_CALL_LOG)
            },
            PermissionStep(
                R.string.setup_communications_sms,
                status(
                    hasPermission(Manifest.permission.READ_SMS) &&
                        hasPermission(Manifest.permission.RECEIVE_SMS)
                ),
                R.string.setup_communications_sms_hint,
                R.string.setup_communications_allow
            ) {
                smsPermissions.launch(
                    arrayOf(Manifest.permission.READ_SMS, Manifest.permission.RECEIVE_SMS)
                )
            },
            PermissionStep(
                R.string.setup_call_screening,
                when {
                    Build.VERSION.SDK_INT < 29 -> R.string.setup_call_screening_unsupported
                    CallScreeningRole.isHeld(this) -> R.string.setup_granted
                    else -> R.string.setup_missing
                },
                R.string.setup_call_screening_hint,
                R.string.setup_call_screening_action
            ) {
                val request = CallScreeningRole.requestIntent(this)
                if (request == null) {
                    Toast.makeText(this, R.string.setup_settings_error, Toast.LENGTH_LONG).show()
                } else {
                    try {
                        callScreeningRole.launch(request)
                    } catch (_: ActivityNotFoundException) {
                        Toast.makeText(this, R.string.setup_settings_error, Toast.LENGTH_LONG).show()
                    }
                }
            },
            PermissionStep(
                R.string.setup_communications_contacts,
                status(hasPermission(Manifest.permission.READ_CONTACTS)),
                R.string.setup_communications_contacts_hint,
                R.string.setup_communications_allow
            ) {
                communicationsPermission.launch(Manifest.permission.READ_CONTACTS)
            },
            PermissionStep(R.string.setup_notifications, status(notificationsEnabled), R.string.setup_notifications_hint) {
                openSettings(
                    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName),
                    appSettings
                )
            }
        )
    }

    private fun hasPermission(permission: String): Boolean =
        ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

    private fun openSettings(intent: Intent, fallback: Intent? = null) {
        try {
            startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            if (fallback != null) {
                openSettings(fallback)
            } else {
                Toast.makeText(this, R.string.setup_settings_error, Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun status(granted: Boolean): Int =
        if (granted) R.string.setup_granted else R.string.setup_missing
}

private const val PHOTO_PERMISSION_REQUESTED = "photo_permission_requested"

private data class PermissionStep(
    val title: Int,
    val status: Int,
    val hint: Int,
    val actionLabel: Int = R.string.setup_settings,
    val onOpen: () -> Unit
)

@Composable
private fun PermissionCard(step: PermissionStep) {
    PolishCard(step.title) {
        Text(stringResource(step.status), style = MaterialTheme.typography.titleSmall)
        Text(stringResource(step.hint))
        Button(onClick = step.onOpen) {
            Text(stringResource(step.actionLabel))
        }
    }
}
