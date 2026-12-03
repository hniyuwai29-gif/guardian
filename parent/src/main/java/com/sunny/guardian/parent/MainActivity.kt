package com.sunny.guardian.parent

import android.content.Intent
import android.os.Bundle
import android.widget.Toast

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.foundation.shape.RoundedCornerShape

import androidx.compose.material3.*

import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.Source
import com.sunny.guardian.core.firebase.FirebaseServices
import com.sunny.guardian.core.firebase.PairingRepository
import com.sunny.guardian.core.models.UsageReport
import com.sunny.guardian.parent.imagealerts.ImageAlertMessagingService
import com.sunny.guardian.parent.usage.UsageDashboardConfig
import com.sunny.guardian.parent.usage.UsageReportRepository

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

class MainActivity : ComponentActivity() {

    private var openImageAlerts by mutableIntStateOf(0)

    private var currentFamilyId by mutableStateOf<String?>(null)

    @OptIn(ExperimentalMaterial3Api::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        currentFamilyId =
            FamilyPreferences.getFamilyId(this)

        handleImageAlertIntent(intent)
        setContent {
            MaterialTheme(colorScheme = guardianColors) {

                val familyId = currentFamilyId

                if (familyId.isNullOrBlank()) {

                    PairingRequiredScreen(
                        onPair = {
                            openPairing()
                        }
                    )

                } else {

                    key(familyId) {
                        ParentHome(familyId, lifecycle, openImageAlerts, { openImageAlerts = 0 }, ::openPairing)
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()

        currentFamilyId =
            FamilyPreferences.getFamilyId(this)
        ImageAlertMessagingService.register(this)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleImageAlertIntent(intent)
    }

    private fun handleImageAlertIntent(intent: Intent) {
        if (intent.getBooleanExtra(ImageAlertMessagingService.OPEN_IMAGE_ALERTS, false)) {
            intent.removeExtra(ImageAlertMessagingService.OPEN_IMAGE_ALERTS)
            openImageAlerts++
        }
    }

    private fun openPairing() {
        startActivity(
            Intent(this, PairingActivity::class.java)
        )
    }
}

@Composable
private fun PairingRequiredScreen(
    onPair: () -> Unit
) {

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {

        Text(
            text = "Guardian Parent",
            style = MaterialTheme.typography.headlineMedium
        )

        Spacer(modifier = Modifier.height(16.dp))

        Text(
            text = "မိသားစု ချိတ်ဆက်ရန် လိုအပ်ပါသည်",
            style = MaterialTheme.typography.bodyLarge
        )

        Spacer(modifier = Modifier.height(20.dp))

        Button(onClick = onPair) {
            Text("မိသားစု QR ကုဒ် ဖန်တီးရန်")
        }
    }
}

@Composable
fun UsageDashboardScreen(
    familyId: String,
    dashboard: @Composable (Int?, Boolean) -> Unit
) {

    val repository = remember {
        UsageReportRepository()
    }

    val scope = rememberCoroutineScope()

    var reports by remember {
        mutableStateOf<List<UsageReport>>(emptyList())
    }

    var isLoading by remember {
        mutableStateOf(true)
    }

    var errorMessage by remember {
        mutableStateOf<String?>(null)
    }

    var lastUpdated by remember {
        mutableStateOf<String?>(null)
    }

    suspend fun refreshData() {

        isLoading = true
        errorMessage = null

        try {

            reports = repository.getTodayUsage(familyId)

            lastUpdated = java.text.SimpleDateFormat(
                "HH:mm",
                java.util.Locale.getDefault()
            ).format(java.util.Date())

        } catch (exception: Exception) {

            errorMessage =
                "အက်ပ်သုံးချိန် အစီရင်ခံစာများ ရယူ၍ မရပါ။"

        } finally {

            isLoading = false
        }
    }

    LaunchedEffect(familyId) {

        while (isActive) {

            refreshData()

            delay(
                UsageDashboardConfig
                    .REFRESH_INTERVAL_MILLIS
            )
        }
    }

    val totalMinutes = reports.sumOf {
        it.minutesUsed
    }

    val topFiveApps = reports
        .sortedByDescending { it.minutesUsed }
        .take(5)

    val today = repository.getTodayDate()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {

        dashboard(totalMinutes.takeIf { reports.isNotEmpty() }, isLoading)
        Spacer(modifier = Modifier.height(20.dp))

        Text(
            text = "ယနေ့ အသုံးပြုချိန် · $today",
            style = MaterialTheme.typography.titleMedium
        )

        Spacer(modifier = Modifier.height(12.dp))

        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(
                containerColor =
                    MaterialTheme.colorScheme.primaryContainer
            )
        ) {

            Column(
                modifier = Modifier.padding(20.dp)
            ) {

                Text(
                    text = "မျက်နှာပြင် အသုံးပြုချိန်",
                    style = MaterialTheme.typography.titleMedium
                )

                Spacer(modifier = Modifier.height(8.dp))

                Text(
                    text = if (reports.isEmpty()) "—" else formatUsage(totalMinutes),
                    style = MaterialTheme.typography.headlineLarge,
                    fontWeight = FontWeight.Bold
                )

                Text(
                    text = "${reports.size} ခု၏ အသုံးပြုမှတ်တမ်း"
                )
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End
        ) {

            Button(
                onClick = {
                    scope.launch {
                        refreshData()
                    }
                },
                enabled = !isLoading
            ) {
                Text("ပြန်လည်ရယူရန်")
            }
        }

        when {

            isLoading && reports.isEmpty() -> {

                Box(
                    modifier = Modifier
                        .fillMaxWidth(),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator()
                }
            }

            errorMessage != null -> {

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {

                    Text(
                        text = errorMessage.orEmpty(),
                        color = MaterialTheme.colorScheme.error
                    )

                    Button(
                        onClick = {
                            scope.launch {
                                refreshData()
                            }
                        }
                    ) {
                        Text("ပြန်စမ်းမည်")
                    }
                }
            }

            reports.isEmpty() -> {

                Box(
                    modifier = Modifier
                        .fillMaxWidth(),
                    contentAlignment = Alignment.Center
                ) {
                    Text("ယနေ့ အသုံးပြုမှတ်တမ်း မရှိသေးပါ")
                }
            }

            else -> {

                Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    UsageBarChart(reports)
                    Text(
                        text = "အများဆုံး အသုံးပြုသော အက်ပ် ၅ ခု",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                    topFiveApps.forEachIndexed { index, report ->
                        TopAppItem(rank = index + 1, report = report)
                    }
                    Text(
                        text = lastUpdated?.let { "နောက်ဆုံး ရယူချိန် $it" } ?: "မရယူရသေးပါ",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
fun UsageBarChart(
    reports: List<UsageReport>
) {

    val chartReports = reports
        .sortedByDescending { it.minutesUsed }
        .take(8)
        .asReversed()

    val maximumMinutes = (
        chartReports.maxOfOrNull { it.minutesUsed } ?: 1
    ).coerceAtLeast(1)

    Card(
        modifier = Modifier.fillMaxWidth()
    ) {

        Column(
            modifier = Modifier.padding(16.dp)
        ) {

            Text(
                text = "ယနေ့ အက်ပ်အသုံးပြုချိန်",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )

            Spacer(modifier = Modifier.height(16.dp))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(190.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.Bottom
            ) {

                chartReports.forEach { report ->

                    val barHeight =
                        report.minutesUsed.toFloat() /
                            maximumMinutes.toFloat() * 125f

                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .height(190.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {

                        Text(
                            text = "${report.minutesUsed}",
                            style = MaterialTheme.typography.labelSmall
                        )

                        Spacer(modifier = Modifier.weight(1f))

                        Box(
                            modifier = Modifier
                                .width(24.dp)
                                .height(
                                    barHeight.coerceAtLeast(4f).dp
                                )
                                .clip(
                                    RoundedCornerShape(
                                        topStart = 6.dp,
                                        topEnd = 6.dp
                                    )
                                )
                                .background(
                                    MaterialTheme.colorScheme.primary
                                )
                        )

                        Spacer(modifier = Modifier.height(6.dp))

                        Text(
                            text = shortAppName(report.appPackage),
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            Text(
                text = "အသုံးပြုချိန် (မိနစ်) · ထိပ်ဆုံး အက်ပ် ၈ ခု",
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}

@Composable
fun TopAppItem(
    rank: Int,
    report: UsageReport
) {

    Card(
        modifier = Modifier.fillMaxWidth()
    ) {

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {

            Text(
                text = "#$rank",
                fontWeight = FontWeight.Bold
            )

            Spacer(modifier = Modifier.width(16.dp))

            Column(
                modifier = Modifier.weight(1f)
            ) {

                Text(
                    text = shortAppName(report.appPackage),
                    fontWeight = FontWeight.Medium
                )

                Text(
                    text = report.appPackage,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Text(
                text = formatUsage(report.minutesUsed),
                fontWeight = FontWeight.Bold
            )
        }
    }
}

fun formatUsage(minutes: Int): String {

    val hours = minutes / 60
    val remainingMinutes = minutes % 60

    return if (hours > 0) {
        "${hours} နာရီ ${remainingMinutes} မိနစ်"
    } else {
        "${remainingMinutes} မိနစ်"
    }
}

fun shortAppName(packageName: String): String {

    return packageName
        .substringAfterLast('.')
        .take(10)
        .ifBlank {
            packageName.take(10)
        }
}

@Composable
internal fun LockNowButton(familyId: String, unlock: Boolean = false) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var sending by remember(familyId) { mutableStateOf(false) }
    var commandId by rememberSaveable(familyId) { mutableStateOf<String?>(null) }
    val pending = if (unlock) R.string.unlock_now_pending else R.string.lock_now_pending
    var result by remember(familyId, commandId) { mutableStateOf(pending) }

    DisposableEffect(familyId, commandId) {
        val listener = commandId?.let { id ->
            FirebaseServices.firestore.collection("families").document(familyId)
                .collection("commandResults").document(id)
                .addSnapshotListener { snapshot, error ->
                    result = when {
                        error != null -> R.string.lock_now_status_failed
                        snapshot?.exists() == true -> if (unlock) R.string.unlock_now_done else R.string.lock_now_done
                        else -> pending
                    }
                }
        }
        onDispose { listener?.remove() }
    }

    Row(Modifier.fillMaxWidth().clickable(enabled = !sending) {
            sending = true
            scope.launch {
                try {
                    val parentUid = PairingRepository().ensureAnonymousSignIn()
                    val family = FirebaseServices.firestore.collection("families").document(familyId)
                    if (family.get(Source.SERVER).await().getString("childDeviceId").isNullOrBlank()) {
                        Toast.makeText(context, R.string.lock_now_child_unavailable, Toast.LENGTH_LONG).show()
                        return@launch
                    }
                    val command = family.collection("commands").document()
                    command.set(mapOf(
                        "type" to if (unlock) "unlock_now" else "lock_now",
                        "createdAt" to FieldValue.serverTimestamp(),
                        "status" to "pending",
                        "createdBy" to parentUid
                    )).await()
                    commandId = command.id
                } catch (exception: CancellationException) {
                    throw exception
                } catch (_: Exception) {
                    Toast.makeText(context, if (unlock) R.string.unlock_now_failed else R.string.lock_now_failed, Toast.LENGTH_LONG).show()
                } finally {
                    sending = false
                }
            }
        }.heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(if (unlock) Icons.Default.LockOpen else Icons.Default.Lock, null, tint = guardianColors.primary)
        Text(stringResource(if (unlock) R.string.unlock_now else R.string.lock_now), Modifier.weight(1f))
        Icon(Icons.Default.ChevronRight, null)
    }
    if (commandId != null) {
        Text(stringResource(result))
    }
}
