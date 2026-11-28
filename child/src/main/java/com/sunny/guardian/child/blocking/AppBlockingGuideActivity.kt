package com.sunny.guardian.child.blocking

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.ComponentName
import android.content.Context
import android.content.ActivityNotFoundException
import android.widget.Toast
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.sunny.guardian.child.FamilyPreferences
import com.sunny.guardian.child.R

class AppBlockingGuideActivity : ComponentActivity() {
    private val preferences by lazy { FamilyPreferences.preferences(this) }
    private var serviceEnabled by mutableStateOf(false)
    private var consentGranted by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        consentGranted = preferences.getBoolean(BLOCKING_CONSENT, false)

        setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    Column(
                        modifier = Modifier.systemBarsPadding().verticalScroll(rememberScrollState()).padding(24.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        Text(stringResource(R.string.app_blocking_title), style = MaterialTheme.typography.headlineSmall)
                        Text(stringResource(R.string.app_blocking_disclosure))
                        Text(stringResource(R.string.app_blocking_instructions))
                        Text(stringResource(
                            if (serviceEnabled && consentGranted) R.string.app_blocking_on else R.string.app_blocking_off
                        ))
                        Button(onClick = {
                            setConsent(true)
                            try {
                                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                            } catch (_: ActivityNotFoundException) {
                                Toast.makeText(this@AppBlockingGuideActivity, R.string.setup_settings_error, Toast.LENGTH_LONG).show()
                            }
                        }) {
                            Text(stringResource(
                                if (consentGranted) R.string.app_blocking_open_settings else R.string.app_blocking_agree
                            ))
                        }
                        TextButton(onClick = {
                            setConsent(false)
                            finish()
                        }) {
                            Text(stringResource(
                                if (consentGranted) R.string.app_blocking_withdraw else R.string.app_blocking_decline
                            ))
                        }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        serviceEnabled = isAppBlockingServiceEnabled(this)
    }

    private fun setConsent(granted: Boolean) {
        preferences.edit().putBoolean(BLOCKING_CONSENT, granted).apply()
        consentGranted = granted
    }
}


internal fun isAppBlockingServiceEnabled(context: Context): Boolean {
    val service = ComponentName(context, AppBlockingService::class.java)
    return context.getSystemService(AccessibilityManager::class.java)
        .getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
        .any { ComponentName(it.resolveInfo.serviceInfo.packageName, it.resolveInfo.serviceInfo.name) == service }
}
