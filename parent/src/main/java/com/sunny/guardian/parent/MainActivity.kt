package com.sunny.guardian.parent

import android.content.Intent
import android.os.Bundle
import android.widget.Toast

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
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
import com.sunny.guardian.parent.audio.AudioScreen
import com.sunny.guardian.parent.camera.CameraScreen
import com.sunny.guardian.parent.screen.ScreenView
import com.sunny.guardian.parent.social.SocialAlertsScreen
import com.sunny.guardian.parent.sos.SosBanner
import com.sunny.guardian.parent.sos.SosHistory
import com.sunny.guardian.parent.sos.rememberSosAlerts
import com.sunny.guardian.parent.alerts.AlertsScreen
import com.sunny.guardian.parent.notifications.NotificationsScreen
import com.sunny.guardian.parent.blocking.BlockedAppsActivity
import com.sunny.guardian.parent.webfilter.WebFilterScreen
import com.sunny.guardian.parent.communications.CommunicationsScreen
import com.sunny.guardian.parent.gallery.GalleryScreen
import com.sunny.guardian.parent.imagealerts.ImageAlertMessagingService
import com.sunny.guardian.parent.imagealerts.ImageAlertsScreen
import com.sunny.guardian.parent.location.LocationDashboardActivity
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
            MaterialTheme {

                val familyId = currentFamilyId

                if (familyId.isNullOrBlank()) {

                    PairingRequiredScreen(
                        onPair = {
                            openPairing()
                        }
                    )

                } else {

                    var selectedTab by rememberSaveable(familyId) { mutableIntStateOf(0) }
                    LaunchedEffect(openImageAlerts) {
                        if (openImageAlerts > 0) {
                            selectedTab = 11
                            openImageAlerts = 0
                        }
                    }
                    val sosAlerts = rememberSosAlerts(familyId)
                    Column(Modifier.fillMaxSize().systemBarsPadding()) {
                        if (selectedTab != 7) {
                            SosBanner(sosAlerts, onOpenHistory = { selectedTab = 7 })
                        }
                        PrimaryScrollableTabRow(selectedTabIndex = selectedTab, edgePadding = 0.dp) {
                            Tab(
                                selected = selectedTab == 0,
                                onClick = { selectedTab = 0 },
                                text = { Text(stringResource(R.string.gallery_usage_tab)) }
                            )
                            Tab(
                                selected = selectedTab == 1,
                                onClick = { selectedTab = 1 },
                                text = { Text(stringResource(R.string.gallery_tab)) }
                            )
                            Tab(
                                selected = selectedTab == 2,
                                onClick = { selectedTab = 2 },
                                text = { Text(stringResource(R.string.audio_tab)) }
                            )
                            Tab(
                                selected = selectedTab == 3,
                                onClick = { selectedTab = 3 },
                                text = { Text(stringResource(R.string.camera_tab)) }
                            )
                            Tab(
                                selected = selectedTab == 4,
                                onClick = { selectedTab = 4 },
                                text = { Text(stringResource(R.string.screen_tab)) }
                            )
                            Tab(
                                selected = selectedTab == 5,
                                onClick = { selectedTab = 5 },
                                text = { Text(stringResource(R.string.notifications_tab)) }
                            )
                            Tab(
                                selected = selectedTab == 6,
                                onClick = { selectedTab = 6 },
                                text = { Text(stringResource(R.string.alerts_tab)) }
                            )
                            Tab(
                                selected = selectedTab == 7,
                                onClick = { selectedTab = 7 },
                                text = { Text(stringResource(R.string.sos_tab)) }
                            )
                            Tab(
                                selected = selectedTab == 8,
                                onClick = { selectedTab = 8 },
                                text = { Text(stringResource(R.string.web_filter_title)) }
                            )
                            Tab(
                                selected = selectedTab == 9,
                                onClick = { selectedTab = 9 },
                                text = { Text(stringResource(R.string.communications_tab)) }
                            )
                            Tab(
                                selected = selectedTab == 10,
                                onClick = { selectedTab = 10 },
                                text = { Text(stringResource(R.string.social_alerts_title)) }
                            )
                            Tab(
                                selected = selectedTab == 11,
                                onClick = { selectedTab = 11 },
                                text = { Text(stringResource(R.string.image_alerts_title)) }
                            )
                        }
                        key(familyId) {
                            when (selectedTab) {
                                1 -> GalleryScreen(familyId)
                                2 -> AudioScreen(familyId, lifecycle)
                                3 -> CameraScreen(familyId)
                                4 -> ScreenView(familyId)
                                5 -> NotificationsScreen(familyId)
                                6 -> AlertsScreen(familyId)
                                7 -> SosHistory(sosAlerts)
                                8 -> WebFilterScreen(familyId)
                                9 -> CommunicationsScreen(familyId)
                                10 -> SocialAlertsScreen(familyId)
                                11 -> ImageAlertsScreen(familyId)
                                else -> UsageDashboardScreen(familyId, onShowPairingQr = ::openPairing)
                            }
                        }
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
            text = "No family has been configured yet.",
            style = MaterialTheme.typography.bodyLarge
        )

        Spacer(modifier = Modifier.height(20.dp))

        Button(onClick = onPair) {
            Text("Create Family QR Code")
        }
    }
}

@Composable
fun UsageDashboardScreen(
    familyId: String,
    onShowPairingQr: () -> Unit
) {

    val context = LocalContext.current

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
            .padding(20.dp)
    ) {

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {

            Column(
                modifier = Modifier.weight(1f)
            ) {

                Text(
                    text = "Guardian Parent",
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold
                )

                Text(
                    text = "Child usage dashboard",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Button(
                onClick = onShowPairingQr
            ) {
                Text("Pairing QR")
            }

            Button(
                onClick = {
                    context.startActivity(
                        Intent(
                            context,
                            LocationDashboardActivity::class.java
                        )
                    )
                }
            ) {
                Text("Child Location")
            }
        }

        Button(
            onClick = {
                context.startActivity(Intent(context, BlockedAppsActivity::class.java))
            }
        ) {
            Text("ပိတ်ဆို့မည့် အက်ပ်များ")
        }

        LockNowButton(familyId)

        Spacer(modifier = Modifier.height(20.dp))

        Text(
            text = "Today's usage · $today",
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
                    text = "Total screen usage",
                    style = MaterialTheme.typography.titleMedium
                )

                Spacer(modifier = Modifier.height(8.dp))

                Text(
                    text = formatUsage(totalMinutes),
                    style = MaterialTheme.typography.headlineLarge,
                    fontWeight = FontWeight.Bold
                )

                Text(
                    text = "${reports.size} applications reported"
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
                Text("Refresh")
            }
        }

        when {

            isLoading && reports.isEmpty() -> {

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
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
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    Text("No usage reports available for today.")
                }
            }

            else -> {

                androidx.compose.foundation.lazy.LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {

                    item {
                        UsageBarChart(reports)
                    }

                    item {
                        Text(
                            text = "Top 5 Applications",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    items(topFiveApps.size) { index ->
                        TopAppItem(
                            rank = index + 1,
                            report = topFiveApps[index]
                        )
                    }

                    item {
                        Text(
                            text = lastUpdated?.let {
                                "Last updated: $it"
                            } ?: "Not updated yet",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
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
                text = "Today's App Usage",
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
                text = "Usage in minutes · Top 8 applications",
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
        "${hours}h ${remainingMinutes}m"
    } else {
        "${remainingMinutes}m"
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
private fun LockNowButton(familyId: String) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var sending by remember(familyId) { mutableStateOf(false) }
    var commandId by rememberSaveable(familyId) { mutableStateOf<String?>(null) }
    var result by remember(familyId, commandId) { mutableStateOf(R.string.lock_now_pending) }

    DisposableEffect(familyId, commandId) {
        val listener = commandId?.let { id ->
            FirebaseServices.firestore.collection("families").document(familyId)
                .collection("commandResults").document(id)
                .addSnapshotListener { snapshot, error ->
                    result = when {
                        error != null -> R.string.lock_now_status_failed
                        snapshot?.exists() == true -> R.string.lock_now_done
                        else -> R.string.lock_now_pending
                    }
                }
        }
        onDispose { listener?.remove() }
    }

    Button(
        enabled = !sending,
        onClick = {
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
                        "type" to "lock_now",
                        "createdAt" to FieldValue.serverTimestamp(),
                        "status" to "pending",
                        "createdBy" to parentUid
                    )).await()
                    commandId = command.id
                } catch (exception: CancellationException) {
                    throw exception
                } catch (_: Exception) {
                    Toast.makeText(context, R.string.lock_now_failed, Toast.LENGTH_LONG).show()
                } finally {
                    sending = false
                }
            }
        }
    ) {
        Text(stringResource(R.string.lock_now))
    }
    if (commandId != null) {
        Text(stringResource(result))
    }
}
