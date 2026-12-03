package com.sunny.guardian.parent

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.google.firebase.firestore.AggregateSource
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.Query
import com.sunny.guardian.core.firebase.FirebaseServices
import com.sunny.guardian.core.models.UsageReport
import com.sunny.guardian.parent.usage.UsageReportRepository
import java.time.LocalDate
import java.time.ZoneId
import java.util.Date
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.tasks.await

@Composable
internal fun TodayEvents(family: String) {
    val day = LocalDate.now()
    var count by remember(family, day) { mutableStateOf<Long?>(null) }
    var weekMinutes by remember(family, day) { mutableStateOf<Long?>(null) }
    var alert by remember(family, day) { mutableStateOf<Int?>(null) }
    LaunchedEffect(family, day) {
        val midnight = Date.from(day.atStartOfDay(ZoneId.systemDefault()).toInstant())
        try {
            val ref = FirebaseServices.firestore.collection("families").document(family)
            val reports = weekReports(family, day)
            weekMinutes = reports.takeIf { it.isNotEmpty() }?.sumOf { it.getLong("minutesUsed") ?: 0L }
            val latest = ref.collection("alerts").whereGreaterThanOrEqualTo("timestamp", midnight)
                .orderBy("timestamp", Query.Direction.DESCENDING).limit(1).get().await().documents.firstOrNull()
            alert = when (latest?.getString("type")) {
                "low_battery" -> R.string.alerts_low_battery
                "app_installed" -> R.string.alerts_app_installed
                "app_removed" -> R.string.alerts_app_removed
                else -> null
            }
            count = ref.collection("notifications").whereGreaterThanOrEqualTo("postedAt", midnight)
                .count().get(AggregateSource.SERVER).await().count
        } catch (e: CancellationException) { throw e } catch (_: Exception) { /* Optional summary. */ }
    }
    weekMinutes?.let { Text("ခုနစ်ရက် သုံးချိန် · " + formatUsage(it.toInt())) }
    count?.let { Text("ယနေ့ အသိပေးချက် · $it") }
    alert?.let { Text("နောက်ဆုံး သတိပေးချက် · " + stringResource(it)) }
}

internal fun formatBytes(bytes: Long): String = when {
    bytes >= 1_000_000_000L -> "%.2f GB".format(bytes / 1_000_000_000.0)
    bytes >= 1_000_000L -> "%.1f MB".format(bytes / 1_000_000.0)
    bytes >= 1_000L -> "%.1f KB".format(bytes / 1_000.0)
    else -> "$bytes B"
}

/**
 * Today's per-app mobile-data totals from the child's usage reports.
 * Shows the honest unavailable state when no report carries measured
 * mobileBytes (older child build or usage access not granted).
 */
@Composable
internal fun MobileDataToday(family: String) {
    var reports by remember(family) { mutableStateOf<List<UsageReport>?>(null) }
    var failed by remember(family) { mutableStateOf(false) }
    LaunchedEffect(family) {
        try {
            reports = UsageReportRepository().getTodayUsage(family)
        } catch (e: CancellationException) { throw e } catch (_: Exception) { failed = true }
    }
    val measured = reports?.filter { it.mobileBytes != null }
    when {
        failed -> Text("အက်ပ်အလိုက် မိုဘိုင်းဒေတာ · မရရှိသေးပါ")
        reports == null -> Text("အက်ပ်အလိုက် မိုဘိုင်းဒေတာ · ရယူနေသည်…")
        measured.isNullOrEmpty() -> Text("အက်ပ်အလိုက် မိုဘိုင်းဒေတာ · —")
        else -> {
            val total = measured.sumOf { it.mobileBytes ?: 0L }
            Text("ယနေ့ မိုဘိုင်းဒေတာ · " + formatBytes(total))
            measured.sortedByDescending { it.mobileBytes ?: 0L }
                .filter { (it.mobileBytes ?: 0L) > 0L }
                .take(3)
                .forEach { Text("${it.appPackage} · ${formatBytes(it.mobileBytes ?: 0L)}") }
        }
    }
}

private suspend fun weekReports(family: String, today: LocalDate): List<DocumentSnapshot> =
    FirebaseServices.firestore.collection("families").document(family).collection("usageReports")
        .whereGreaterThanOrEqualTo("date", today.minusDays(6).toString())
        .whereLessThanOrEqualTo("date", today.toString()).get().await().documents

@Composable
internal fun WeeklyReport(family: String) {
    val today = LocalDate.now()
    val days = (0L..6L).map(today::minusDays)
    var docs by remember(family, today) { mutableStateOf<List<DocumentSnapshot>?>(null) }
    var failed by remember { mutableStateOf(false) }
    var retry by remember { mutableIntStateOf(0) }
    LaunchedEffect(family, today, retry) {
        failed = false
        try {
            docs = weekReports(family, today)
        } catch (e: CancellationException) { throw e } catch (_: Exception) { failed = true }
    }
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        when {
            failed -> item { TextButton(onClick = { retry++ }) { Text("မှတ်တမ်း ဖတ်မရပါ · ပြန်စမ်းရန်") } }
            docs == null -> item { CircularProgressIndicator() }
            else -> days.forEach { day ->
                item {
                    val records = docs.orEmpty().filter { it.getString("date") == day.toString() }
                    Section(day.toString()) {
                        if (records.isEmpty()) Text("မှတ်တမ်း မရှိသေးပါ") else {
                            val apps = records.groupBy { it.getString("appPackage").orEmpty() }
                                .mapValues { (_, rows) -> rows.sumOf { it.getLong("minutesUsed") ?: 0L } }
                            Text(formatUsage(apps.values.sum().toInt()), style = MaterialTheme.typography.headlineSmall)
                            val mobileTotal = records.mapNotNull { it.getLong("mobileBytes") }.sum()
                            if (records.any { it.contains("mobileBytes") }) {
                                Text("မိုဘိုင်းဒေတာ · " + formatBytes(mobileTotal))
                            }
                            apps.entries.sortedByDescending { it.value }.take(5).forEach {
                                Text("${it.key} · ${formatUsage(it.value.toInt())}")
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun Requests(family: String) {
    var requests by remember(family) { mutableStateOf<List<DocumentSnapshot>?>(null) }
    var failed by remember { mutableStateOf(false) }
    var writeError by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(emptySet<String>()) }
    DisposableEffect(family) {
        val registration = FirebaseServices.firestore.collection("families").document(family)
            .collection("requests").whereEqualTo("status", "pending").addSnapshotListener { snapshot, error ->
                failed = error != null
                requests = snapshot?.documents?.sortedByDescending { it.getTimestamp("createdAt") }
            }
        onDispose { registration.remove() }
    }
    when {
        failed -> Text("တောင်းဆိုမှုများ ဖတ်မရပါ")
        requests == null -> Text("ရယူနေသည်…")
        requests!!.isEmpty() -> Text("စောင့်ဆိုင်းနေသော တောင်းဆိုမှု မရှိပါ")
    }
    requests.orEmpty().forEach { doc ->
        val minutes = doc.getLong("minutes")
        val extra = doc.getString("type") == "extra_time"
        Text(if (extra) "အချိန်ထပ်တောင်းသည် · $minutes မိနစ်" else "အက်ပ်ဖွင့်ခွင့် · ${doc.getString("packageName")}")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (approve in listOf(true, false)) {
                OutlinedButton(enabled = doc.id !in busy, onClick = {
                    busy = busy + doc.id
                    writeError = false
                    val update = mutableMapOf<String, Any>("status" to if (approve) "approved" else "denied")
                    if (approve) update["approvedAt"] = com.google.firebase.firestore.FieldValue.serverTimestamp()
                    if (approve && extra && minutes != null) update["approvedMinutes"] = minutes
                    doc.reference.update(update).addOnCompleteListener {
                        busy = busy - doc.id
                        writeError = !it.isSuccessful
                    }
                }) { Text(if (approve) "ခွင့်ပြုရန်" else "ငြင်းပယ်ရန်") }
            }
        }
    }
    if (writeError) Text("ဆုံးဖြတ်ချက်ကို မသိမ်းနိုင်ပါ")
}
