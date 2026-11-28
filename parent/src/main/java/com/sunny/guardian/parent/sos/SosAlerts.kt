package com.sunny.guardian.parent.sos

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.google.firebase.firestore.Query
import com.sunny.guardian.core.firebase.FirebaseServices
import com.sunny.guardian.parent.R
import java.text.DateFormat
import java.util.Date
import java.util.Locale

@Composable
internal fun rememberSosAlerts(familyId: String): SosAlertsState {
    var attempt by remember(familyId) { mutableIntStateOf(0) }
    var paired by remember(familyId, attempt) { mutableStateOf<Boolean?>(null) }
    var pairingFailed by remember(familyId, attempt) { mutableStateOf(false) }
    var entries by remember(familyId, attempt, paired) { mutableStateOf<List<SosAlert>?>(null) }
    var alertsFailed by remember(familyId, attempt, paired) { mutableStateOf(false) }

    DisposableEffect(familyId, attempt) {
        val subscription = try {
            FirebaseServices.firestore.collection("families").document(familyId)
                .addSnapshotListener { snapshot, error ->
                    if (error != null || snapshot == null) {
                        paired = null
                        pairingFailed = true
                    } else if (snapshot.exists() || !snapshot.metadata.isFromCache) {
                        paired = snapshot.getBoolean("active") != false &&
                            !snapshot.getString("childDeviceId").isNullOrBlank()
                    }
                }
        } catch (_: IllegalStateException) {
            pairingFailed = true
            null
        }
        onDispose { subscription?.remove() }
    }

    DisposableEffect(familyId, attempt, paired) {
        val subscription = if (paired == true) {
            FirebaseServices.firestore.collection("families").document(familyId)
                .collection("sos")
                .orderBy("timestamp", Query.Direction.DESCENDING)
                .limit(50)
                .addSnapshotListener { snapshot, error ->
                    if (error != null || snapshot == null) {
                        alertsFailed = true
                    } else {
                        entries = snapshot.documents.mapNotNull { document ->
                            val timestamp = document.getTimestamp("timestamp") ?: return@mapNotNull null
                            SosAlert(
                                document.id, timestamp.toDate(),
                                document.getDouble("lat"), document.getDouble("lng")
                            )
                        }
                    }
                }
        } else {
            null
        }
        onDispose { subscription?.remove() }
    }

    return SosAlertsState(
        entries = if (paired == false) emptyList() else entries,
        failed = pairingFailed || alertsFailed,
        retry = { attempt++ }
    )
}

@Composable
internal fun SosBanner(state: SosAlertsState, onOpenHistory: () -> Unit) {
    if (!state.failed) {
        state.entries?.firstOrNull()?.let { alert ->
            Card(
                onClick = onOpenHistory,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)
                    .semantics { liveRegion = LiveRegionMode.Assertive },
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)
            ) {
                SosDetails(alert)
            }
        }
    }
}

@Composable
internal fun SosHistory(state: SosAlertsState) {
    val alerts = state.entries
    when {
        state.failed -> Column(Modifier.padding(16.dp)) {
            Text(stringResource(R.string.sos_error), color = MaterialTheme.colorScheme.error)
            TextButton(onClick = state.retry) { Text(stringResource(R.string.alerts_retry)) }
        }
        alerts == null -> Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            CircularProgressIndicator()
            Text(stringResource(R.string.sos_loading))
        }
        alerts.isEmpty() -> Text(stringResource(R.string.sos_empty), Modifier.padding(16.dp))
        else -> LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(alerts, key = { it.id }) { alert ->
                Card(
                    Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)
                ) {
                    SosDetails(alert)
                }
            }
        }
    }
}

@Composable
private fun SosDetails(alert: SosAlert) {
    val format = remember {
        DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, Locale.forLanguageTag("my"))
    }
    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(R.string.sos_alert_title), style = MaterialTheme.typography.titleMedium)
        Text(
            if (alert.lat != null && alert.lng != null) {
                stringResource(R.string.sos_coordinates, alert.lat, alert.lng)
            } else {
                stringResource(R.string.sos_no_location)
            }
        )
        Text(format.format(alert.timestamp), style = MaterialTheme.typography.bodySmall)
    }
}

internal data class SosAlertsState(
    val entries: List<SosAlert>?,
    val failed: Boolean,
    val retry: () -> Unit
)

internal data class SosAlert(val id: String, val timestamp: Date, val lat: Double?, val lng: Double?)
