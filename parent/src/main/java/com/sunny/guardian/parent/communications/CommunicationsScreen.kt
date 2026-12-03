package com.sunny.guardian.parent.communications

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.google.firebase.firestore.MetadataChanges
import com.google.firebase.firestore.Query
import com.sunny.guardian.core.firebase.FirebaseServices
import com.sunny.guardian.parent.R
import kotlinx.coroutines.delay
import java.text.DateFormat
import java.util.Date

@Composable
fun CommunicationsScreen(familyId: String) {
    var showSms by rememberSaveable(familyId) { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = !showSms,
                onClick = { showSms = false },
                label = { Text(stringResource(R.string.communications_calls)) }
            )
            FilterChip(
                selected = showSms,
                onClick = { showSms = true },
                label = { Text(stringResource(R.string.communications_sms)) }
            )
        }
        var edit by rememberSaveable { mutableStateOf(false) }
        androidx.compose.material3.TextButton(onClick = { edit = true }) {
            Text(if (showSms) "စာတို စကားလုံးများ ပြင်ဆင်ရန်" else "ဖုန်းနံပါတ် စစ်ထုတ်မှု ပြင်ဆင်ရန်")
        }
        if (edit) FilterEditor(familyId, showSms) { edit = false }
        if (showSms) SmsKeywordAlerts(familyId)
        androidx.compose.foundation.layout.Box(Modifier.weight(1f)) {
            CommunicationsHistory(familyId, showSms)
        }
    }
}

@Composable
private fun SmsKeywordAlerts(familyId: String) {
    var entries by remember(familyId) { mutableStateOf<List<KeywordAlert>?>(null) }
    var failed by remember(familyId) { mutableStateOf(false) }

    DisposableEffect(familyId) {
        val subscription = try {
            FirebaseServices.firestore.collection("families").document(familyId)
                .collection("smsAlerts")
                .orderBy("timestamp", Query.Direction.DESCENDING)
                .limit(50)
                .addSnapshotListener { snapshot, error ->
                    if (error != null || snapshot == null) {
                        failed = true
                    } else {
                        failed = false
                        entries = snapshot.documents.mapNotNull { document ->
                            val timestamp = document.getTimestamp("timestamp") ?: return@mapNotNull null
                            KeywordAlert(
                                id = document.id,
                                address = document.getString("address").orEmpty(),
                                keyword = document.getString("keyword").orEmpty(),
                                snippet = document.getString("snippet").orEmpty(),
                                timestamp = timestamp.toDate()
                            )
                        }
                    }
                }
        } catch (_: IllegalStateException) {
            failed = true
            null
        }
        onDispose { subscription?.remove() }
    }

    val alerts = entries
    if (failed) {
        Text(
            stringResource(R.string.communications_keyword_alerts_error),
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.padding(horizontal = 16.dp)
        )
        return
    }
    if (alerts.isNullOrEmpty()) return

    val dateFormat = remember { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT) }
    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            stringResource(R.string.communications_keyword_alerts),
            style = MaterialTheme.typography.titleMedium
        )
        Column(
            Modifier
                .fillMaxWidth()
                .heightIn(max = 320.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
        alerts.forEach { alert ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        alert.address.ifBlank { stringResource(R.string.communications_unknown_address) },
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(stringResource(R.string.communications_keyword, alert.keyword))
                    if (alert.snippet.isNotBlank()) Text(alert.snippet)
                    Text(dateFormat.format(alert.timestamp), style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        }
    }
}

private data class KeywordAlert(
    val id: String,
    val address: String,
    val keyword: String,
    val snippet: String,
    val timestamp: Date
)

@Composable
private fun CommunicationsHistory(familyId: String, showSms: Boolean) {
    var attempt by remember(familyId, showSms) { mutableIntStateOf(0) }
    var records by remember(familyId, showSms, attempt) { mutableStateOf<List<HistoryEntry>?>(null) }
    var failed by remember(familyId, showSms, attempt) { mutableStateOf(false) }

    LaunchedEffect(familyId, showSms, attempt, records) {
        if (records == null) {
            delay(15_000)
            failed = true
        }
    }

    DisposableEffect(familyId, showSms, attempt) {
        val subscription = try {
            FirebaseServices.firestore.collection("families").document(familyId)
                .collection(if (showSms) "sms" else "calls")
                .orderBy("timestamp", Query.Direction.DESCENDING)
                .addSnapshotListener(MetadataChanges.INCLUDE) { snapshot, error ->
                    if (error != null || snapshot == null) {
                        failed = true
                    } else if (snapshot.metadata.isFromCache) {
                        // Wait for the server to authorize access to this family's records.
                        records = null
                    } else {
                        failed = false
                        records = snapshot.documents.mapNotNull { document ->
                            val timestamp = document.getTimestamp("timestamp") ?: return@mapNotNull null
                            HistoryEntry(
                                id = document.id,
                                address = document.getString("address").orEmpty(),
                                displayName = document.getString("displayName").orEmpty(),
                                direction = document.getString("direction").orEmpty(),
                                timestamp = timestamp.toDate(),
                                durationSeconds = document.getLong("durationSeconds"),
                                body = document.getString("body")
                            )
                        }
                    }
                }
        } catch (_: IllegalStateException) {
            failed = true
            null
        }
        onDispose { subscription?.remove() }
    }

    val entries = records
    if (failed || entries.isNullOrEmpty()) {
        Column(
            Modifier.fillMaxSize().padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            when {
                failed -> {
                    Text(stringResource(R.string.communications_error), color = MaterialTheme.colorScheme.error)
                    Button(onClick = { attempt++ }) { Text(stringResource(R.string.notifications_retry)) }
                }
                entries == null -> Text(stringResource(R.string.communications_loading))
                else -> Text(stringResource(if (showSms) R.string.communications_sms_empty else R.string.communications_calls_empty))
            }
        }
        return
    }

    val dateFormat = remember { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT) }
    key(showSms) {
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(entries, key = { it.id }) { entry ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        val address = entry.address.ifBlank { stringResource(R.string.communications_unknown_address) }
                        Text(entry.displayName.ifBlank { address }, style = MaterialTheme.typography.titleMedium)
                        if (entry.displayName.isNotBlank()) Text(address)
                        Text(stringResource(directionLabel(entry.direction)))
                        entry.durationSeconds?.let {
                            Text(stringResource(R.string.communications_duration, it))
                        }
                        entry.body?.let { Text(it) }
                        Text(dateFormat.format(entry.timestamp), style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}

private fun directionLabel(direction: String): Int = when (direction) {
    "incoming" -> R.string.communications_incoming
    "outgoing" -> R.string.communications_outgoing
    "missed" -> R.string.communications_missed
    "rejected" -> R.string.communications_rejected
    "blocked" -> R.string.communications_blocked
    "voicemail" -> R.string.communications_voicemail
    "answered_externally" -> R.string.communications_external
    "sent" -> R.string.communications_sent
    "received" -> R.string.communications_received
    else -> R.string.communications_other
}

private data class HistoryEntry(
    val id: String,
    val address: String,
    val displayName: String,
    val direction: String,
    val timestamp: Date,
    val durationSeconds: Long?,
    val body: String?
)
