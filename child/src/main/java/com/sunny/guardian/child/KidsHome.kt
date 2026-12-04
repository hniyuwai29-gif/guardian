package com.sunny.guardian.child

import android.app.NotificationManager
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.google.firebase.firestore.FieldValue
import com.sunny.guardian.child.blocking.isAppBlockingServiceEnabled
import com.sunny.guardian.child.diagnostics.SetupCheckActivity
import com.sunny.guardian.child.locking.DailyAppUsage
import com.sunny.guardian.child.sos.SosButton
import com.sunny.guardian.child.usage.UsageStatsCollector
import com.sunny.guardian.core.firebase.FirebaseServices
import com.sunny.guardian.core.firebase.PairingRepository
import com.sunny.guardian.core.firebase.RuleRepository
import com.sunny.guardian.core.models.Rule
import java.time.ZonedDateTime
import kotlinx.coroutines.*
import kotlinx.coroutines.tasks.await

@Composable
internal fun KidsHome(family: String, settings: () -> Unit) {
    val context = LocalContext.current
    var rule by remember(family) { mutableStateOf<Rule?>(null) }
    var ruleMessage by remember(family) { mutableStateOf("ရယူနေသည်…") }
    LaunchedEffect(family) {
        try {
            RuleRepository().ruleUpdates(family).collect {
                rule = it
                ruleMessage = if (it == null) "စည်းမျဉ်း မရှိသေးပါ" else ""
            }
        } catch (e: CancellationException) { throw e } catch (_: Exception) { ruleMessage = "စည်းမျဉ်းများ ဖတ်မရပါ" }
    }
    var protected by remember { mutableStateOf<Boolean?>(null) }
    var muted by remember { mutableStateOf(false) }
    var usedApps by remember(family) { mutableStateOf(emptySet<String>()) }
    var used by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(family) {
        val pm = context.packageManager
        val home = pm.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),
            PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName
        val usage = DailyAppUsage(context) { pkg ->
            val flags = try { pm.getApplicationInfo(pkg, 0).flags } catch (_: PackageManager.NameNotFoundException) { 0 }
            pkg != home && pkg !in setOf("android", "com.android.systemui", "com.android.settings") &&
                flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0
        }
        while (isActive) {
            val access = UsageStatsCollector(context).hasUsageAccess()
            protected = access && isAppBlockingServiceEnabled(context) &&
                context.getSystemService(NotificationManager::class.java).areNotificationsEnabled()
            muted = com.sunny.guardian.child.notifications.DndController.isMuted(context)
            val measured = if (access) withContext(Dispatchers.IO) {
                try { usage.millisecondsAt(ZonedDateTime.now()) }
                catch (_: SecurityException) { null }
            } else null
            usedApps = measured.orEmpty().keys
            used = measured?.values?.sum()?.div(60000)?.toInt()
            delay(15000)
        }
    }
    Column(Modifier.fillMaxSize().systemBarsPadding().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(when (protected) {
                    true -> "🛡 ကာကွယ်ထားပါတယ်"
                    false -> "ခွင့်ပြုချက် လိုအပ်သည်"
                    null -> "စစ်ဆေးနေသည်…"
                }, style = MaterialTheme.typography.headlineMedium)
                Text("မိသားစုနှင့် ချိတ်ဆက်ထားသည် · " + family.take(12))
                OutlinedButton(onClick = { context.startActivity(Intent(context, SetupCheckActivity::class.java)) }) {
                    Text("ပြင်ဆင်မှု စစ်ဆေးရန်")
                }
            }
        }
        val limit = rule?.dailyLimitMinutes ?: 0
        if (muted) {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("🔕 အသိပေးချက်များ အသံပိတ်ထားသည်", style = MaterialTheme.typography.titleMedium)
                    Text("မိဘက ဤဖုန်း၏ အသိပေးချက်များကို အသံပိတ်ထားပါသည်။ အသိပေးချက်များ ရောက်လာသော်လည်း အသံမမြည်ပါ။")
                }
            }
        }
        val minutes = used
        Text(if (minutes != null && limit > 0) "ယနေ့ ကျန်ချိန် · ${(limit - minutes).coerceAtLeast(0)} မိနစ်"
            else minutes?.let { "ယနေ့ သုံးချိန် · $it မိနစ်" } ?: "ယနေ့ သုံးချိန် မရရှိသေးပါ",
            style = MaterialTheme.typography.headlineSmall)
        SosButton(family)
        KidRequests(family, (rule?.blockedApps.orEmpty() + usedApps).distinct().sorted())
        Text("မိသားစု စည်းမျဉ်းများ", style = MaterialTheme.typography.titleLarge)
        if (ruleMessage.isNotEmpty()) Text(ruleMessage)
        rule?.let {
            Text(if (limit > 0) "တစ်ရက်လျှင် $limit မိနစ်" else "နေ့စဉ် အသုံးပြုချိန် ကန့်သတ်မထားပါ")
            if (it.downtimeSchedule.enabled) Text("အနားယူချိန် · ${it.downtimeSchedule.startTime} – ${it.downtimeSchedule.endTime}")
            Text("ပိတ်ထားသည့် အက်ပ် · ${it.blockedApps.size} ခု")
        }
        OutlinedButton(onClick = settings, modifier = Modifier.fillMaxWidth()) { Text("အသုံးပြုမှုနှင့် မျှဝေမှု ဆက်တင်များ") }
    }
}

@Composable
private fun KidRequests(family: String, packages: List<String>) {
    val scope = rememberCoroutineScope()
    var uid by remember(family) { mutableStateOf<String?>(null) }
    var status by remember(family) { mutableStateOf<String?>(null) }
    var error by remember(family) { mutableStateOf(false) }
    var sending by remember(family) { mutableStateOf(false) }
    var choose by remember { mutableStateOf(false) }
    val ref = remember(family) { FirebaseServices.firestore.collection("families").document(family).collection("requests") }
    LaunchedEffect(family) {
        try { uid = PairingRepository().ensureAnonymousSignIn() }
        catch (e: CancellationException) { throw e } catch (_: Exception) { error = true }
    }
    DisposableEffect(ref, uid) {
        val sub = uid?.let { id -> ref.whereEqualTo("childDeviceId", id).addSnapshotListener { snapshot, failure ->
            error = failure != null
            status = snapshot?.documents?.maxByOrNull {
                it.getTimestamp("createdAt", com.google.firebase.firestore.DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)?.toDate()?.time ?: 0
            }?.getString("status")
        } }
        onDispose { sub?.remove() }
    }
    fun submit(pkg: String?) {
        val id = uid ?: return
        sending = true
        error = false
        scope.launch {
            try {
                val data = mutableMapOf<String, Any>("childDeviceId" to id, "status" to "pending",
                    "createdAt" to FieldValue.serverTimestamp())
                if (pkg == null) { data["type"] = "extra_time"; data["minutes"] = 15 }
                else { data["type"] = "app_unlock"; data["packageName"] = pkg }
                ref.add(data).await()
            } catch (e: CancellationException) { throw e } catch (_: Exception) { error = true }
            finally { sending = false }
        }
    }
    Button(onClick = { submit(null) }, enabled = uid != null && !sending, modifier = Modifier.fillMaxWidth()) {
        Text("အချိန်ထပ်တောင်းရန် · ၁၅ မိနစ်")
    }
    OutlinedButton(onClick = { choose = !choose }, enabled = uid != null && !sending, modifier = Modifier.fillMaxWidth()) {
        Text("အက်ပ်ဖွင့်ခွင့် တောင်းရန်")
    }
    if (choose) {
        if (packages.isEmpty()) Text("တောင်းဆိုနိုင်သည့် အက်ပ် မရှိသေးပါ")
        packages.forEach { pkg -> TextButton(onClick = { choose = false; submit(pkg) }) { Text(pkg) } }
    }
    when (status) {
        "pending" -> Text("နောက်ဆုံး တောင်းဆိုမှု · စောင့်ဆိုင်းနေသည်")
        "approved" -> Text("နောက်ဆုံး တောင်းဆိုမှု · ခွင့်ပြုပြီး")
        "denied" -> Text("နောက်ဆုံး တောင်းဆိုမှု · ငြင်းပယ်ထားသည်")
    }
    if (error) Text("တောင်းဆိုမှုကို ချိတ်ဆက်၍ မရပါ")
}
