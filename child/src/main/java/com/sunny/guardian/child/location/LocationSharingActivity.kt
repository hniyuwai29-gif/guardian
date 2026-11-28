package com.sunny.guardian.child.location

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding

import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text

import androidx.compose.runtime.*

import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

import androidx.core.content.ContextCompat
import com.sunny.guardian.child.R

class LocationSharingActivity : ComponentActivity() {

    private var foregroundGranted by mutableStateOf(false)
    private var backgroundGranted by mutableStateOf(false)
    private var notificationsGranted by mutableStateOf(false)
    private var sharingEnabled by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        refreshPermissions()

        setContent {
            MaterialTheme {

                LocationSharingScreen(
                    familyId = LocationPreferences.getFamilyId(this),
                    foregroundGranted = foregroundGranted,
                    backgroundGranted = backgroundGranted,
                    notificationsGranted = notificationsGranted,
                    sharingEnabled = sharingEnabled,
                    onRequestForeground = {
                        requestForegroundPermissions()
                    },
                    onRequestBackground = {
                        requestBackgroundPermission()
                    },
                    onRequestNotifications = {
                        requestNotificationPermission()
                    },
                    onStart = {
                        startSharing()
                    },
                    onStop = {
                        stopSharing()
                    }
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshPermissions()
        LocationForegroundService.startIfEligible(this)
    }

    private fun refreshPermissions() {

        foregroundGranted =
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.ACCESS_FINE_LOCATION
            ) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.ACCESS_COARSE_LOCATION
            ) == PackageManager.PERMISSION_GRANTED

        backgroundGranted =
            Build.VERSION.SDK_INT < 29 ||
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.ACCESS_BACKGROUND_LOCATION
            ) == PackageManager.PERMISSION_GRANTED

        notificationsGranted =
            Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED

        sharingEnabled =
            LocationPreferences.isEnabled(this)
    }

    private fun requestForegroundPermissions() {

        requestPermissionsLauncher.launch(
            arrayOf(
                Manifest.permission.ACCESS_COARSE_LOCATION,
                Manifest.permission.ACCESS_FINE_LOCATION
            )
        )
    }

    private val requestPermissionsLauncher =
        registerForActivityResult(
            ActivityResultContracts.RequestMultiplePermissions()
        ) {
            refreshPermissions()
        }

    private fun requestBackgroundPermission() {

        if (Build.VERSION.SDK_INT < 29) {
            refreshPermissions()
            return
        }

        if (Build.VERSION.SDK_INT == 29) {

            backgroundPermissionLauncher.launch(
                Manifest.permission.ACCESS_BACKGROUND_LOCATION
            )

        } else {

            // Android 11+: background access must be
            // enabled through the app settings screen.
            val intent = Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:$packageName")
            )

            startActivity(intent)
        }
    }

    private val backgroundPermissionLauncher =
        registerForActivityResult(
            ActivityResultContracts.RequestPermission()
        ) {
            refreshPermissions()
        }

    private fun requestNotificationPermission() {

        if (Build.VERSION.SDK_INT >= 33) {

            notificationPermissionLauncher.launch(
                Manifest.permission.POST_NOTIFICATIONS
            )

        } else {
            refreshPermissions()
        }
    }

    private val notificationPermissionLauncher =
        registerForActivityResult(
            ActivityResultContracts.RequestPermission()
        ) {
            refreshPermissions()
        }

    private fun startSharing() {

        refreshPermissions()

        val familyId =
            LocationPreferences.getFamilyId(this)

        if (familyId == null) {
            return
        }

        if (
            !foregroundGranted ||
            !backgroundGranted ||
            !notificationsGranted
        ) {
            return
        }

        try {

            LocationPreferences.setEnabled(
                this,
                true
            )

            // Start from this visible activity.
            LocationForegroundService.start(this)

            LocationScheduler.schedule(this)

            refreshPermissions()

        } catch (exception: Exception) {

            LocationPreferences.setEnabled(
                this,
                false
            )

            android.widget.Toast.makeText(
                this,
                R.string.error_start_location,
                android.widget.Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun stopSharing() {

        LocationPreferences.setEnabled(
            this,
            false
        )

        LocationScheduler.cancel(this)

        LocationForegroundService.stop(this)

        refreshPermissions()
    }
}

@Composable
fun LocationSharingScreen(
    familyId: String?,
    foregroundGranted: Boolean,
    backgroundGranted: Boolean,
    notificationsGranted: Boolean,
    sharingEnabled: Boolean,
    onRequestForeground: () -> Unit,
    onRequestBackground: () -> Unit,
    onRequestNotifications: () -> Unit,
    onStart: () -> Unit,
    onStop: () -> Unit
) {

    var acknowledged by remember {
        mutableStateOf(false)
    }

    val allPermissionsGranted =
        foregroundGranted &&
            backgroundGranted &&
            notificationsGranted

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background
    ) {

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp),

            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.Start
        ) {

            Text(
                text = "Guardian Child",
                style = MaterialTheme.typography.headlineMedium
            )

            Spacer(modifier = Modifier.height(12.dp))

            Text(
                text = "Location Sharing",
                style = MaterialTheme.typography.titleLarge
            )

            Spacer(modifier = Modifier.height(16.dp))

            Card(
                modifier = Modifier.fillMaxWidth()
            ) {

                Column(
                    modifier = Modifier.padding(16.dp)
                ) {

                    Text(
                        text = "What does location sharing do?",
                        style = MaterialTheme.typography.titleMedium
                    )

                    Spacer(modifier = Modifier.height(8.dp))

                    Text(
                        text = """
                            When you enable this feature, Guardian
                            collects your phone's location approximately
                            every 15 minutes.

                            Location coordinates and timestamps are
                            uploaded to the paired family's Firebase
                            account.

                            The parent can view the latest reported
                            location and past routes. Guardian also
                            reports when a location update shows that
                            you entered or left a parent-defined safe zone.

                            A persistent notification is displayed
                            while location sharing is active.

                            You can stop location sharing at any time.
                            Stopping it cancels future scheduled
                            location uploads.

                            Approximate or precise location depends
                            on the permission you choose.
                        """.trimIndent(),
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            Text(
                text = "Paired family",
                style = MaterialTheme.typography.labelLarge
            )

            Text(
                text = familyId ?: "Not paired",
                style = MaterialTheme.typography.bodySmall
            )

            Spacer(modifier = Modifier.height(16.dp))

            PermissionRow(
                title = "Foreground location",
                granted = foregroundGranted,
                onClick = onRequestForeground
            )

            Spacer(modifier = Modifier.height(8.dp))

            PermissionRow(
                title = "Background location (Allow all the time)",
                granted = backgroundGranted,
                onClick = onRequestBackground
            )

            Spacer(modifier = Modifier.height(8.dp))

            PermissionRow(
                title = "Notifications",
                granted = notificationsGranted,
                onClick = onRequestNotifications
            )

            Spacer(modifier = Modifier.height(12.dp))

            androidx.compose.foundation.layout.Row(
                verticalAlignment = Alignment.CenterVertically
            ) {

                Checkbox(
                    checked = acknowledged,
                    onCheckedChange = {
                        acknowledged = it
                    }
                )

                Text(
                    text = "I understand and agree to share my location with the paired family."
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            if (sharingEnabled) {

                Button(
                    onClick = onStop,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Stop Location Sharing")
                }

                Text(
                    text = "Location sharing is currently enabled.",
                    color = MaterialTheme.colorScheme.primary
                )

            } else {

                Button(
                    onClick = onStart,
                    enabled = familyId != null &&
                        allPermissionsGranted &&
                        acknowledged,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Start Location Sharing")
                }
            }
        }
    }
}

@Composable
private fun PermissionRow(
    title: String,
    granted: Boolean,
    onClick: () -> Unit
) {

    androidx.compose.foundation.layout.Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {

        Column(
            modifier = Modifier.weight(1f)
        ) {

            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium
            )

            Text(
                text = if (granted) "Granted" else "Not granted",
                color = if (granted) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.error
                },
                style = MaterialTheme.typography.bodySmall
            )
        }

        Button(
            onClick = onClick,
            enabled = !granted
        ) {
            Text("Enable")
        }
    }
}
