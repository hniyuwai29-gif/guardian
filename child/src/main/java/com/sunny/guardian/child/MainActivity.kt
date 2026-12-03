package com.sunny.guardian.child

import com.sunny.guardian.child.diagnostics.SetupCheckActivity
import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts

import androidx.lifecycle.lifecycleScope

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll

import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton

import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.*

import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp

import androidx.core.content.ContextCompat

import com.google.firebase.FirebaseApp
import com.sunny.guardian.child.polish.ChildSetupActivity
import com.sunny.guardian.child.polish.TransparencyActivity
import kotlinx.coroutines.CancellationException

import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions

import com.sunny.guardian.child.webfilter.WebFilterMonitor
import com.sunny.guardian.core.firebase.PairingRepository
import com.sunny.guardian.child.blocking.AppBlockingGuideActivity
import com.sunny.guardian.child.screen.ScreenCaptureService
import com.sunny.guardian.child.screen.ScreenSharingStatus
import com.sunny.guardian.child.camera.CameraSnapshotService
import com.sunny.guardian.child.audio.AudioCaptureService
import com.sunny.guardian.child.audio.AudioRequestActivity
import com.sunny.guardian.child.apps.InstalledAppsSync
import com.sunny.guardian.child.communications.CommunicationsSync
import com.sunny.guardian.child.communications.FilterSettingsStore
import com.sunny.guardian.child.gallery.GallerySyncPanel
import com.sunny.guardian.child.imagealerts.ImageScan
import com.sunny.guardian.child.locking.LockCommandService
import com.sunny.guardian.child.locking.LockTokenUploadWorker
import com.sunny.guardian.child.alerts.AlertsService
import com.sunny.guardian.child.location.LocationForegroundService
import com.sunny.guardian.child.sos.SosButton
import com.sunny.guardian.child.usage.UsageForegroundService
import com.sunny.guardian.child.usage.UsageStatsCollector
import com.sunny.guardian.child.usage.UsageTrackingScheduler

import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private var pairedFamilyId by mutableStateOf<String?>(null)

    private var pendingFamilyId by mutableStateOf<String?>(null)

    private var pairingInProgress by mutableStateOf(false)

    private var pairingError by mutableStateOf<String?>(null)

    private var usageAccessGranted by mutableStateOf(false)

    private val scanLauncher =
        registerForActivityResult(ScanContract()) { result ->

            val contents = result.contents

            if (contents == null) {
                return@registerForActivityResult
            }

            try {

                pendingFamilyId = parsePairingQr(contents)
                pairingError = null

            } catch (_: IllegalArgumentException) {
                pendingFamilyId = null
                pairingError = getString(R.string.error_invalid_qr)
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        pairedFamilyId = FamilyPreferences.getFamilyId(this)
        LockTokenUploadWorker.enqueue(this)

        refreshUsagePermission()

        setContent {

            MaterialTheme {

                val familyId = pairedFamilyId

                if (familyId.isNullOrBlank()) {

                    ChildPairingScreen(
                        pendingFamilyId = pendingFamilyId,
                        pairingInProgress = pairingInProgress,
                        errorMessage = pairingError,

                        onScan = {
                            startQrScanner()
                        },

                        onConfirmPairing = {
                            confirmPairing()
                        },

                        onCancelInvitation = {
                            pendingFamilyId = null
                            pairingError = null
                        }
                    )

                } else {

                    Column(Modifier.fillMaxSize()) {
                        val screenSharing by ScreenCaptureService.sharing.collectAsState()
                        if (screenSharing) {
                            Column(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 24.dp)) {
                                ScreenSharingStatus { ScreenCaptureService.stop(this@MainActivity) }
                            }
                        }
                        val cameraStatus by CameraSnapshotService.status.collectAsState()
                        if (cameraStatus == R.string.camera_active) {
                            Column(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 24.dp)) {
                                Text(stringResource(cameraStatus))
                                Button(onClick = { CameraSnapshotService.stop(this@MainActivity) }) {
                                    Text(stringResource(R.string.camera_stop))
                                }
                            }
                        }
                        val audioSharing by AudioCaptureService.sharing.collectAsState()
                        if (audioSharing) {
                            Column(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 24.dp)) {
                                Text(stringResource(R.string.audio_on))
                                Button(onClick = {
                                    startActivity(Intent(this@MainActivity, AudioRequestActivity::class.java))
                                }) {
                                    Text(stringResource(R.string.audio_channel))
                                }
                            }
                        }
                        var guide by androidx.compose.runtime.saveable.rememberSaveable(familyId) { mutableStateOf(false) }
                        androidx.activity.compose.BackHandler(guide) { guide = false }
                        if (!guide) KidsHome(familyId) { guide = true } else UsageGuideScreen(
                            familyId = familyId,
                            usageAccessGranted = usageAccessGranted,

                            onOpenUsageSettings = {
                                openUsageSettings()
                            },

                            onStartTracking = {
                                startTracking()
                            },

                            onStopTracking = {
                                stopTracking()
                            }
                        )
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()

        refreshUsagePermission()

        // Reload local pairing state.
        pairedFamilyId = FamilyPreferences.getFamilyId(this)
        ImageScan.schedule(this)
        CommunicationsSync.schedule(this)
        InstalledAppsSync.schedule(this)
        FilterSettingsStore.startListening(this)
        AlertsService.startIfEligible(this)
        LockCommandService.startIfEligible(this)
        LocationForegroundService.startIfEligible(this)
        WebFilterMonitor.refresh(this)
    }

    /**
     * Launch the ZXing QR scanner.
     */
    private fun startQrScanner() {

        val options = ScanOptions()
            .setDesiredBarcodeFormats(
                ScanOptions.QR_CODE
            )
            .setPrompt(
                "မိဘဖုန်းရှိ QR ကုဒ်ကို ဖတ်ပါ"
            )
            .setBeepEnabled(false)
            .setOrientationLocked(false)

        scanLauncher.launch(options)
    }

    /**
     * Validate QR payload.
     */
    private fun parsePairingQr(
        contents: String
    ): String {

        val uri = Uri.parse(contents)

        require(uri.scheme == "guardian") {
            "This is not a Guardian QR code"
        }

        require(uri.host == "pair") {
            "Invalid pairing QR code"
        }

        require(uri.getQueryParameter("version") == "1") {
            "Unsupported QR code version"
        }

        val familyId =
            uri.getQueryParameter("familyId")
                ?: throw IllegalArgumentException(
                    "Family ID is missing"
                )

        require(
            familyId.matches(Regex("^[A-Za-z0-9_-]{43}$"))
        ) {
            "Invalid family ID"
        }

        return familyId
    }

    /**
     * Explicitly confirm and claim the scanned family.
     */
    private fun confirmPairing() {

        val familyId = pendingFamilyId ?: return

        lifecycleScope.launch {

            pairingInProgress = true
            pairingError = null

            try {

                if (FirebaseApp.getApps(this@MainActivity).isEmpty()) {
                    pairingError = getString(R.string.error_firebase_unavailable)
                    return@launch
                }
                val repository = PairingRepository()

                // Authenticate the child anonymously.
                repository.ensureAnonymousSignIn()

                // Claim the family in Firestore.
                repository.claimFamily(familyId)

                // Save the real family ID locally.
                FamilyPreferences.saveFamilyId(
                    this@MainActivity,
                    familyId
                )

                LockTokenUploadWorker.enqueue(this@MainActivity)
                pairedFamilyId = familyId
                ImageScan.schedule(this@MainActivity)
                CommunicationsSync.schedule(this@MainActivity)
                InstalledAppsSync.schedule(this@MainActivity)
                FilterSettingsStore.startListening(this@MainActivity)
                AlertsService.startIfEligible(this@MainActivity)
                LockCommandService.startIfEligible(this@MainActivity)
                pendingFamilyId = null

                Toast.makeText(
                    this@MainActivity,
                    "မိသားစုနှင့် ချိတ်ဆက်ပြီးပါပြီ",
                    Toast.LENGTH_LONG
                ).show()

            } catch (exception: CancellationException) {
                throw exception
            } catch (_: Exception) {
                pairingError = getString(R.string.error_pairing)

            } finally {

                pairingInProgress = false
            }
        }
    }

    private fun refreshUsagePermission() {

        usageAccessGranted =
            UsageStatsCollector(this).hasUsageAccess()
    }

    private fun openUsageSettings() {

        try {

            startActivity(
                Intent(
                    Settings.ACTION_USAGE_ACCESS_SETTINGS
                )
            )

        } catch (exception: Exception) {

            Toast.makeText(
                this,
                R.string.setup_settings_error,
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun startTracking() {

        refreshUsagePermission()

        if (!usageAccessGranted) {

            openUsageSettings()

            Toast.makeText(
                this,
                R.string.error_usage_required,
                Toast.LENGTH_LONG
            ).show()

            return
        }

        if (FamilyPreferences.getFamilyId(this) == null) {

            Toast.makeText(
                this,
                R.string.error_pairing_required,
                Toast.LENGTH_LONG
            ).show()

            return
        }

        try {
            UsageForegroundService.start(this)
        } catch (_: IllegalStateException) {
            Toast.makeText(this, R.string.error_start_usage, Toast.LENGTH_LONG).show()
            return
        } catch (_: SecurityException) {
            Toast.makeText(this, R.string.error_start_usage, Toast.LENGTH_LONG).show()
            return
        }

        UsageTrackingScheduler.schedule(this)

        com.sunny.guardian.child.boot.ServiceRestarter.setUsageTrackingWanted(this, true)

        Toast.makeText(
            this,
            "အသုံးပြုချိန် မှတ်တမ်းတင်နေသည်",
            Toast.LENGTH_SHORT
        ).show()
    }

    private fun stopTracking() {

        com.sunny.guardian.child.boot.ServiceRestarter.setUsageTrackingWanted(this, false)

        UsageTrackingScheduler.cancel(this)

        UsageForegroundService.stop(this)

        Toast.makeText(
            this,
            "အသုံးပြုချိန် မှတ်တမ်းတင်မှု ရပ်ထားသည်",
            Toast.LENGTH_SHORT
        ).show()
    }
}

/**
 * Child family pairing screen.
 */
@Composable
fun ChildPairingScreen(
    pendingFamilyId: String?,
    pairingInProgress: Boolean,
    errorMessage: String?,
    onScan: () -> Unit,
    onConfirmPairing: () -> Unit,
    onCancelInvitation: () -> Unit
) {

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background
    ) {

        Column(
            modifier = Modifier
                .fillMaxSize()
                .systemBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(24.dp),

            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {

            Text(
                text = "ကလေးဖုန်း",
                style = MaterialTheme.typography.headlineMedium
            )

            ChildHelpLinks()

            Spacer(modifier = Modifier.height(20.dp))

            Card(
                modifier = Modifier.fillMaxWidth()
            ) {

                Column(
                    modifier = Modifier.padding(20.dp)
                ) {

                    Text(
                        text = "မိသားစုနှင့် ချိတ်ဆက်ရန်",
                        style = MaterialTheme.typography.titleLarge
                    )

                    Spacer(modifier = Modifier.height(12.dp))

                    Text(
                        text = "မိဘဖုန်းရှိ QR ကုဒ်ကို ဖတ်ပါ",
                        style = MaterialTheme.typography.titleMedium
                    )

                    Spacer(modifier = Modifier.height(12.dp))

                    Text(
                        text = """
                            မိဘဖုန်းမှ မိသားစု QR ကုဒ်ကို ဖွင့်ခိုင်းပါ။
                            ဤဖုန်း၏ ကင်မရာဖြင့် ကုဒ်ဖတ်ပြီး မိသားစုအချက်အလက်ကို
                            စစ်ဆေးကာ ချိတ်ဆက်နိုင်ပါသည်။
                        """.trimIndent(),
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }

            Spacer(modifier = Modifier.height(20.dp))

            if (pendingFamilyId == null) {

                Button(
                    onClick = onScan,
                    enabled = !pairingInProgress,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("မိဘ၏ QR ကုဒ် ဖတ်ရန်")
                }

            } else {

                Card(
                    modifier = Modifier.fillMaxWidth()
                ) {

                    Column(
                        modifier = Modifier.padding(16.dp)
                    ) {

                        Text(
                            text = "မိသားစု ဖိတ်ကြားချက် ရရှိသည်",
                            style = MaterialTheme.typography.titleMedium
                        )

                        Spacer(modifier = Modifier.height(8.dp))

                        Text(
                            text = "မိသားစု အမှတ် · ${pendingFamilyId.take(12)}...",
                            style = MaterialTheme.typography.bodySmall
                        )

                        Spacer(modifier = Modifier.height(12.dp))

                        Text(
                            text = "ဤမိသားစုနှင့် ချိတ်ဆက်ရန် အတည်ပြုပါ။",
                            style = MaterialTheme.typography.bodyMedium
                        )

                        Spacer(modifier = Modifier.height(16.dp))

                        Button(
                            onClick = onConfirmPairing,
                            enabled = !pairingInProgress,
                            modifier = Modifier.fillMaxWidth()
                        ) {

                            if (pairingInProgress) {
                                CircularProgressIndicator()
                            } else {
                                Text("အတည်ပြုပြီး ချိတ်ဆက်ရန်")
                            }
                        }

                        Button(
                            onClick = onCancelInvitation,
                            enabled = !pairingInProgress,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("ပယ်ဖျက်ရန်")
                        }
                    }
                }
            }

            if (errorMessage != null) {

                Spacer(modifier = Modifier.height(12.dp))

                Text(
                    text = errorMessage,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        }
    }
}

/**
 * Existing Step 3 Usage Access guide.
 */
@Composable
private fun UsageGuideScreen(
    familyId: String,
    usageAccessGranted: Boolean,
    onOpenUsageSettings: () -> Unit,
    onStartTracking: () -> Unit,
    onStopTracking: () -> Unit
) {

    var consentAcknowledged by remember {
        mutableStateOf(false)
    }

    val context =
        LocalContext.current

    val notificationPermissionLauncher =
        rememberLauncherForActivityResult(
            contract = ActivityResultContracts.RequestPermission()
        ) { granted ->

            if (granted) {
                onStartTracking()
            } else {
                Toast.makeText(
                    context,
                    R.string.error_notifications_required,
                    Toast.LENGTH_LONG
                ).show()
            }
        }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background
    ) {

        Column(
            modifier = Modifier
                .fillMaxSize()
                .systemBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(24.dp),

            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {

            Text(
                text = "ကလေးဖုန်း",
                style = MaterialTheme.typography.headlineMedium
            )

            Spacer(modifier = Modifier.height(12.dp))
            Text("အသုံးပြုမှု ဆက်တင်များ")

            ChildHelpLinks()

            Spacer(modifier = Modifier.height(12.dp))

            Button(
                onClick = {
                    context.startActivity(Intent(context, AppBlockingGuideActivity::class.java))
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(stringResource(R.string.app_blocking_title))
            }

            Spacer(modifier = Modifier.height(8.dp))

            GallerySyncPanel()
            Spacer(modifier = Modifier.height(16.dp))

            Text(
                text = "အသုံးပြုချိန် ဆက်တင်များ",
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
                        text = "ဤခွင့်ပြုချက်ကို ဘာအတွက် အသုံးပြုသလဲ",
                        style = MaterialTheme.typography.titleMedium
                    )

                    Spacer(modifier = Modifier.height(8.dp))

                    Text(
                        text = """
                            ယနေ့ ဖွင့်သုံးခဲ့သော အက်ပ်အမည်၊ ရက်စွဲနှင့် အသုံးပြုချိန်ကို
                            မိနစ်ဖြင့် မှတ်တမ်းတင်သည်။ ကွန်ရက်နှင့် ဖုန်းအခြေအနေအရ
                            မိသားစုထံ ၁၅ မိနစ်ခန့်တိုင်း ပို့သည်။ မှတ်တမ်းတင်နေစဉ်
                            အသိပေးချက် ပေါ်နေမည်။ ဤခွင့်ပြုချက်ဖြင့် စာတို၊ စကားဝှက်၊
                            ဓာတ်ပုံနှင့် ရိုက်သွင်းသည့် စာလုံးများကို ဖတ်၍ မရပါ။
                        """.trimIndent(),
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }

            Spacer(modifier = Modifier.height(20.dp))

            Text(
                text = if (usageAccessGranted) {
                    "အသုံးပြုချိန် · ခွင့်ပြုထားသည်"
                } else {
                    "အသုံးပြုချိန် · ခွင့်မပြုရသေးပါ"
                }
            )

            Spacer(modifier = Modifier.height(12.dp))

            Button(
                onClick = onOpenUsageSettings,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("အသုံးပြုချိန် ခွင့်ပြုချက်များ ဖွင့်ရန်")
            }

            Spacer(modifier = Modifier.height(12.dp))

            Row(
                verticalAlignment = Alignment.CenterVertically
            ) {

                Checkbox(
                    checked = consentAcknowledged,
                    onCheckedChange = {
                        consentAcknowledged = it
                    }
                )

                Text(
                    text = "ဤအသုံးပြုချိန် မှတ်တမ်းများ စုဆောင်းမျှဝေမှုကို နားလည်ပြီး သဘောတူပါသည်။"
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            Button(
                onClick = {

                    if (
                        Build.VERSION.SDK_INT >= 33 &&
                        ContextCompat.checkSelfPermission(
                            context,
                            Manifest.permission.POST_NOTIFICATIONS
                        ) != PackageManager.PERMISSION_GRANTED
                    ) {

                        notificationPermissionLauncher.launch(
                            Manifest.permission.POST_NOTIFICATIONS
                        )

                    } else {

                        onStartTracking()
                    }
                },

                enabled = usageAccessGranted &&
                    consentAcknowledged,

                modifier = Modifier.fillMaxWidth()
            ) {
                Text("အသုံးပြုချိန် မှတ်တမ်းတင်ရန်")
            }

            Spacer(modifier = Modifier.height(8.dp))

            Button(
                onClick = onStopTracking,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("မှတ်တမ်းတင်မှု ရပ်ရန်")
            }

            Spacer(modifier = Modifier.height(8.dp))

            Button(
                onClick = {
                    context.startActivity(
                        Intent(
                            context,
                            com.sunny.guardian.child.location.LocationSharingActivity::class.java
                        )
                    )
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("တည်နေရာ မျှဝေမှု ဆက်တင်များ")
            }
        }
    }
}

@Composable
private fun ChildHelpLinks() {
    val context = LocalContext.current
    OutlinedButton(
        onClick = { context.startActivity(Intent(context, SetupCheckActivity::class.java)) },
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(stringResource(R.string.install_check_title))
    }
    OutlinedButton(
        onClick = { context.startActivity(Intent(context, ChildSetupActivity::class.java)) },
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(stringResource(R.string.setup_title))
    }
    TextButton(
        onClick = { context.startActivity(Intent(context, TransparencyActivity::class.java)) },
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(stringResource(R.string.transparency_title))
    }
}
