package com.sunny.guardian.parent.alerts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.google.firebase.firestore.Query
import com.sunny.guardian.core.firebase.FirebaseServices
import com.sunny.guardian.parent.R
import java.text.DateFormat
import java.util.Date
import java.util.Locale

@Composable
fun AlertsScreen(familyId: String) {
    var attempt by remember(familyId) { mutableIntStateOf(0) }
    var entries by remember(familyId, attempt) { mutableStateOf<List<FamilyAlert>?>(null) }
    var failed by remember(familyId, attempt) { mutableStateOf(false) }

    DisposableEffect(familyId, attempt) {
        val subscription = try {
            FirebaseServices.firestore.collection("families").document(familyId)
                .collection("alerts")
                .orderBy("timestamp", Query.Direction.DESCENDING)
                .addSnapshotListener { snapshot, error ->
                    if (error != null || snapshot == null) {
                        failed = true
                        return@addSnapshotListener
                    }
                    entries = snapshot.documents.mapNotNull { document ->
                        val timestamp = document.getTimestamp("timestamp") ?: return@mapNotNull null
                        val title = when (document.getString("type")) {
                            "low_battery" -> R.string.alerts_low_battery
                            "app_installed" -> R.string.alerts_app_installed
                            "app_removed" -> R.string.alerts_app_removed
                            else -> return@mapNotNull null
                        }
                        FamilyAlert(
                            id = document.id,
                            title = title,
                            appName = document.getString("appName"),
                            batteryPercent = document.getLong("batteryPercent")?.toInt(),
                            timestamp = timestamp.toDate()
                        )
                    }
                }
        } catch (_: IllegalStateException) {
            failed = true
            null
        }
        onDispose { subscription?.remove() }
    }

    val currentEntries = entries
    if (failed || currentEntries.isNullOrEmpty()) {
        Column(
            Modifier.fillMaxSize().padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            when {
                failed -> {
                    Text(stringResource(R.string.alerts_error), color = MaterialTheme.colorScheme.error)
                    Button(onClick = { attempt++ }) {
                        Text(stringResource(R.string.alerts_retry))
                    }
                }
                currentEntries == null -> CircularProgressIndicator()
                else -> Text(stringResource(R.string.alerts_empty))
            }
        }
        return
    }

    val dateFormat = remember {
        DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, Locale.forLanguageTag("my"))
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        items(currentEntries, key = { it.id }) { alert ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(stringResource(alert.title), style = MaterialTheme.typography.titleMedium)
                    alert.appName?.let { Text(it) }
                    alert.batteryPercent?.let { Text(stringResource(R.string.alerts_battery_percentage, it)) }
                    Text(dateFormat.format(alert.timestamp), style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

private data class FamilyAlert(
    val id: String,
    val title: Int,
    val appName: String?,
    val batteryPercent: Int?,
    val timestamp: Date
)
