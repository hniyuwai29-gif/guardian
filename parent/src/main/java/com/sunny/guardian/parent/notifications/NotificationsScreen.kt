package com.sunny.guardian.parent.notifications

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

@Composable
fun NotificationsScreen(familyId: String) {
    var attempt by remember(familyId) { mutableIntStateOf(0) }
    var entries by remember(familyId, attempt) { mutableStateOf<List<SyncedNotification>?>(null) }
    var failed by remember(familyId, attempt) { mutableStateOf(false) }

    DisposableEffect(familyId, attempt) {
        val subscription = try {
            FirebaseServices.firestore.collection("families").document(familyId)
                .collection("notifications")
                .orderBy("postedAt", Query.Direction.DESCENDING)
                .addSnapshotListener { snapshot, error ->
                    if (error != null || snapshot == null) {
                        failed = true
                        return@addSnapshotListener
                    }
                    entries = snapshot.documents.mapNotNull { document ->
                        val appPackage = document.getString("appPackage") ?: return@mapNotNull null
                        val postedAt = document.getTimestamp("postedAt") ?: return@mapNotNull null
                        SyncedNotification(
                            id = document.id,
                            appPackage = appPackage,
                            appName = document.getString("appName").orEmpty().ifBlank { appPackage },
                            title = document.getString("title").orEmpty(),
                            text = document.getString("text").orEmpty(),
                            postedAt = postedAt.toDate()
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
                    Text(stringResource(R.string.notifications_error), color = MaterialTheme.colorScheme.error)
                    Button(onClick = { attempt++ }) {
                        Text(stringResource(R.string.notifications_retry))
                    }
                }
                currentEntries == null -> CircularProgressIndicator()
                else -> Text(stringResource(R.string.notifications_empty))
            }
        }
        return
    }

    // Firestore supplies newest entries first. Grouping preserves the first-seen
    // app order and the order of entries inside each app.
    val context = androidx.compose.ui.platform.LocalContext.current
    val prefs = remember { context.getSharedPreferences("parent_display_filters", 0) }
    var muted by remember(familyId) { mutableStateOf(prefs.getStringSet("notifications:$familyId", emptySet()).orEmpty().toSet()) }
    val groups = remember(currentEntries) { currentEntries.groupBy { it.appPackage } }
    val dateFormat = remember { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT) }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        groups.forEach { (appPackage, notifications) ->
            item(key = "app:$appPackage") {
                Column(Modifier.padding(top = 8.dp)) {
                    androidx.compose.material3.FilterChip(appPackage in muted, {
                        muted = if (appPackage in muted) muted - appPackage else muted + appPackage
                        prefs.edit().putStringSet("notifications:$familyId", muted).apply()
                    }, { Text("ဤအက်ပ် အသိပေးချက်များ ဝှက်ရန်") })
                    androidx.compose.material3.TextButton(onClick = { context.startActivity(android.content.Intent(context,
                        com.sunny.guardian.parent.blocking.BlockedAppsActivity::class.java)) }) { Text("ဤအက်ပ် ပိတ်ဆို့ရန်") }
                    Text(notifications.first().appName, style = MaterialTheme.typography.titleMedium)
                    if (notifications.first().appName != appPackage) {
                        Text(appPackage, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            if (appPackage !in muted) items(notifications, key = { "notification:${it.id}" }) { notification ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (notification.title.isNotBlank()) {
                            Text(notification.title, style = MaterialTheme.typography.titleSmall)
                        }
                        if (notification.text.isNotBlank()) {
                            Text(notification.text)
                        } else if (notification.title.isBlank()) {
                            Text(stringResource(R.string.notifications_no_content))
                        }
                        Text(dateFormat.format(notification.postedAt), style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}

private data class SyncedNotification(
    val id: String,
    val appPackage: String,
    val appName: String,
    val title: String,
    val text: String,
    val postedAt: Date
)
