package com.sunny.guardian.child.diagnostics

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.os.StatFs
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import com.sunny.guardian.child.R
import com.sunny.guardian.child.boot.OemGuidance
import com.sunny.guardian.child.polish.PolishScreen

private data class Check(val title: String, val pass: Boolean?, val hint: String, val settings: Intent)

class SetupCheckActivity : ComponentActivity() {
    private var rows by mutableStateOf<List<Check>>(emptyList())
    private var pendingUpdate by mutableStateOf<UpdateChecker.PendingUpdate?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            PolishScreen(R.string.install_check_title, onBack = { finish() }) {
                Text("Guardian • ထည့်သွင်းပြီးနောက် စစ်ဆေးချက်။ ယခင် APK ထည့်သွင်းမှု အမှားကို ဤအက်ပ်က ပြန်ဖတ်၍ မရပါ။")
                Text(getString(R.string.boot_diagnostics_help))
                Button(onClick = { startActivity(Intent(this, DiagnosticsActivity::class.java)) }) {
                    Text("စက်တွင်း ဖြစ်ရပ်မှတ်တမ်း")
                }
                pendingUpdate?.let { update ->
                    Text("အသစ် ရရှိနိုင်သည် — v${update.versionName} (${update.versionCode})")
                    if (update.notes.isNotBlank()) Text(update.notes)
                    Button(onClick = {
                        try {
                            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(update.downloadUrl)))
                        } catch (_: ActivityNotFoundException) {
                            Toast.makeText(this, "ဘရောက်ဇာ မတွေ့ပါ။", Toast.LENGTH_LONG).show()
                        }
                    }) { Text("အသစ် ဒေါင်းလုဒ် လုပ်ရန်") }
                }
                if (com.sunny.guardian.child.FamilyPreferences.getFamilyId(this) != null) {
                    Text("မိဘထံ စက်အခြေအနေ အလိုအလျောက် မျှဝေနေသည် — နောက်ဆုံး ဆက်သွယ်ချိန်၊ ဘက်ထရီ၊ အက်ပ်ဗားရှင်းနှင့် ခွင့်ပြုချက်များ (၅ မိနစ်ခန့်တစ်ခါ)။")
                    Button(onClick = {
                        Heartbeat.pulse(this)
                        Toast.makeText(this, "အခြေအနေ ပို့လိုက်ပြီ။", Toast.LENGTH_SHORT).show()
                    }) { Text("အခြေအနေ အခုပို့ရန်") }
                }
                rows.forEach { row ->
                    val status = when (row.pass) {
                        true -> "ပြည့်မီ"
                        false -> "မပြည့်မီ"
                        null -> "စနစ်တွင် စစ်ဆေးရန်"
                    }
                    Text("${row.title} — $status")
                    Text(row.hint)
                    if (row.pass != true) Button(onClick = { openSettings(row.settings) }) {
                        Text("ဆက်တင်များ ကြည့်ရန်")
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        pendingUpdate = UpdateChecker.pending(this)
        val details = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))
        val bytes = StatFs(filesDir.path).availableBytes
        val minSdk = applicationInfo.minSdkVersion
        rows = buildList {
            add(Check("သိုလှောင်ရန် နေရာလွတ်", bytes >= 500_000_000L,
                "${bytes / 1_000_000} MB လွတ်သည်။ အနည်းဆုံး 500 MB လိုအပ်သည်။", Intent(Settings.ACTION_INTERNAL_STORAGE_SETTINGS)))
            add(Check("Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})", Build.VERSION.SDK_INT >= minSdk,
                "ဤ APK အတွက် အနည်းဆုံး API $minSdk လိုအပ်သည်။", Intent(Settings.ACTION_DEVICE_INFO_SETTINGS)))
            add(Check("ပြင်ပမှ APK ထည့်သွင်းခွင့်", null,
                "ဤခွင့်ပြုချက်သည် APK ကို ဖွင့်သည့် ဘရောက်ဇာ သို့မဟုတ် ဖိုင်မန်နေဂျာနှင့် သက်ဆိုင်သည်။ ထိုအက်ပ်၏ အခြေအနေကို စနစ်စာရင်းတွင် စစ်ဆေးပါ။",
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES)))
            add(Check("ဘက်ထရီ ချွေတာမှုမှ ကင်းလွတ်ခွင့်", batteryExempt(this@SetupCheckActivity),
                "ခွင့်ပြုထားပါက ဖုန်း restart ပြီးနောက်တွင်လည်း နောက်ခံတွင် ဆက်လက် အလုပ်လုပ်နိုင်မည်။ မခွင့်ပြုထားပါက စနစ်က app ကို ရပ်ပစ်နိုင်သည်။",
                Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.fromParts("package", packageName, null))))
            add(Check("ထုတ်လုပ်သူ၏ နောက်ခံ ခွင့်ပြုချက် — ${OemGuidance.manufacturerLabel()}", null,
                OemGuidance.steps(),
                OemGuidance.autostartIntent(this@SetupCheckActivity)))
            add(Check("Do Not Disturb ခွင့်ပြုချက်",
                com.sunny.guardian.child.notifications.DndController.accessGranted(this@SetupCheckActivity),
                "မိဘက အသိပေးချက်များ အသံပိတ်နိုင်ရန် ဤခွင့်ပြုချက်ကို ပေးပါ။ ခွင့်ပြုထားပါက မိဘသည် ဖုန်းကို အသံတိတ်မုဒ်သို့ ပြောင်းနိုင်သည်။",
                Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)))
            permissions(this@SetupCheckActivity).forEach { (name, granted) ->
                val label = packageManager.getPermissionInfo(name, 0).loadLabel(packageManager)
                add(Check(label.toString(), granted,
                    "${name.substringAfterLast('.')} • သက်ဆိုင်ရာ လုပ်ဆောင်ချက်အတွက် သုံးသည်။ စက်ပိုင်ရှင်က ဆက်တင်များတွင် ပြင်ဆင်နိုင်သည်။ APK ထည့်သွင်းရန် မလိုပါ။", details))
            }
        }
    }

    private fun openSettings(intent: Intent) {
        try {
            startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            openAppDetails()
        } catch (_: SecurityException) {
            openAppDetails()
        }
    }

    private fun openAppDetails() {
        try {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, R.string.setup_settings_error, Toast.LENGTH_LONG).show()
        } catch (_: SecurityException) {
            Toast.makeText(this, R.string.setup_settings_error, Toast.LENGTH_LONG).show()
        }
    }
}

class DiagnosticsActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val events by DeviceDiagnostics.events.collectAsState()
            PolishScreen(R.string.local_diagnostics_title, onBack = { finish() }) {
                Text("ဤဖုန်းတွင်သာ သိမ်းထားသော နောက်ဆုံး ဖြစ်ရပ် ၁၀၀ အထိ • UTC အချိန်")
                Button(enabled = events.isNotEmpty(), onClick = {
                    getSystemService(ClipboardManager::class.java).setPrimaryClip(
                        ClipData.newPlainText("Guardian diagnostics", events.joinToString("\n")))
                }) { Text("စစ်ဆေးမှုမှတ်တမ်း ကူးယူပါ") }
                if (events.isEmpty()) Text("မှတ်တမ်း မရှိသေးပါ")
                events.forEach { Text(it) }
            }
        }
    }
}
