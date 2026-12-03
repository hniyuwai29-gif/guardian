package com.sunny.guardian.child.polish

import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.sunny.guardian.child.R
import com.sunny.guardian.child.alerts.AlertsService
import com.sunny.guardian.child.webfilter.WebFilterMonitor

class TransparencyActivity : ComponentActivity() {
    override fun onResume() {
        super.onResume()
        AlertsService.startIfEligible(this)
        WebFilterMonitor.refresh(this)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            PolishScreen(R.string.transparency_title, onBack = { finish() }) {
                Text(stringResource(R.string.transparency_intro))
                PolishCard(R.string.transparency_usage_title) {
                    Text(stringResource(R.string.transparency_usage))
                    Text(stringResource(R.string.transparency_mobile_data))
                }
                PolishCard(R.string.setup_location) {
                    Text(stringResource(R.string.transparency_location))
                    Text(stringResource(R.string.transparency_geofencing))
                }
                PolishCard(R.string.app_blocking_title) {
                    Text(stringResource(R.string.transparency_blocking))
                    Text(stringResource(R.string.transparency_game_limits))
                }
                PolishCard(R.string.setup_photos) {
                    Text(stringResource(R.string.transparency_photos))
                    Text(stringResource(R.string.image_scan_disclosure))
                    TextButton(onClick = {
                        startActivity(Intent(this@TransparencyActivity, ChildSetupActivity::class.java))
                    }) {
                        Text(stringResource(R.string.setup_title))
                    }
                }
                PolishCard(R.string.notification_sync_title) {
                    Text(stringResource(R.string.transparency_notification_sync))
                    Text(stringResource(R.string.transparency_social_detection))
                }
                PolishCard(R.string.communications_title) {
                    Text(stringResource(R.string.communications_transparency))
                    TextButton(onClick = {
                        startActivity(Intent(this@TransparencyActivity, ChildSetupActivity::class.java))
                    }) {
                        Text(stringResource(R.string.setup_title))
                    }
                }
                PolishCard(R.string.parity_title) {
                    Text(stringResource(R.string.transparency_installed_apps))
                    Text(stringResource(R.string.transparency_call_filter))
                    Text(stringResource(R.string.transparency_sms_keywords))
                    Text(stringResource(R.string.transparency_driving))
                    TextButton(onClick = {
                        startActivity(Intent(this@TransparencyActivity, ChildSetupActivity::class.java))
                    }) {
                        Text(stringResource(R.string.setup_title))
                    }
                }
                PolishCard(R.string.sos_button) {
                    Text(stringResource(R.string.sos_transparency))
                }
                PolishCard(R.string.alerts_title) {
                    Text(stringResource(R.string.alerts_transparency))
                    Text(stringResource(R.string.alerts_notification_required))
                    TextButton(onClick = {
                        startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                            putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
                        })
                    }) {
                        Text(stringResource(R.string.alerts_notification_settings))
                    }
                }
                PolishCard(R.string.web_filter_title) {
                    Text(stringResource(R.string.web_filter_permission_hint))
                    TextButton(onClick = {
                        startActivity(Intent(this@TransparencyActivity, ChildSetupActivity::class.java))
                    }) {
                        Text(stringResource(R.string.setup_title))
                    }
                }
                Text(stringResource(R.string.transparency_notifications))
            }
        }
    }
}

@Composable
internal fun PolishScreen(title: Int, onBack: () -> Unit, content: @Composable () -> Unit) {
    MaterialTheme {
        Surface(Modifier.fillMaxSize()) {
            Column(
                Modifier.systemBarsPadding().verticalScroll(rememberScrollState()).padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                TextButton(onClick = onBack) {
                    Text(stringResource(R.string.setup_back))
                }
                Text(stringResource(title), style = MaterialTheme.typography.headlineSmall)
                content()
            }
        }
    }
}

@Composable
internal fun PolishCard(title: Int, content: @Composable () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(title), style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}
