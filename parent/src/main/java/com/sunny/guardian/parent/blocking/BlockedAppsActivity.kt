package com.sunny.guardian.parent.blocking

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Card
import com.sunny.guardian.core.firebase.ScheduleRepository
import com.sunny.guardian.core.models.AppSchedule
import com.sunny.guardian.core.models.SHARED_GAMES
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.sunny.guardian.core.firebase.FirebaseServices
import com.sunny.guardian.core.firebase.PairingRepository
import com.sunny.guardian.core.firebase.RuleRepository
import com.sunny.guardian.parent.FamilyPreferences
import com.sunny.guardian.parent.usage.UsageReportRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

private val packageNamePattern = Regex("[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z][a-zA-Z0-9_]*)+")

class BlockedAppsActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val familyId = FamilyPreferences.getFamilyId(this)?.takeIf { it.isNotBlank() }

        setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    if (familyId == null) {
                        Text(
                            "မိသားစုနှင့် အရင်ချိတ်ဆက်ပါ။",
                            modifier = Modifier.systemBarsPadding().padding(24.dp)
                        )
                    } else {
                        when (intent.getStringExtra("editor")) {
                            "allowed" -> ExceptionEditor(familyId, zone = false)
                            "zone" -> ExceptionEditor(familyId, zone = true)
                            else -> BlockedAppsScreen(familyId)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BlockedAppsScreen(familyId: String) {
    val scope = rememberCoroutineScope()
    val usageRepository = remember { UsageReportRepository() }
    var savedApps by remember { mutableStateOf<Set<String>?>(null) }
    var draftApps by rememberSaveable(familyId) { mutableStateOf<ArrayList<String>?>(null) }
    val selectedApps = draftApps?.toSet().orEmpty()
    var reportedApps by remember { mutableStateOf<Set<String>>(emptySet()) }
    var installedApps by remember { mutableStateOf<Map<String, String>?>(null) }
    var installedFailed by remember { mutableStateOf(false) }
    var pendingApps by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var pendingBusy by remember { mutableStateOf<Set<String>>(emptySet()) }
    var today by remember { mutableStateOf(emptyMap<String, Int>()) }
    var schedules by remember { mutableStateOf<Map<String, AppSchedule>?>(null) }
    var schedulesFailed by remember { mutableStateOf(false) }
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    var input by rememberSaveable(familyId) { mutableStateOf("") }
    var invalidInput by remember { mutableStateOf(false) }
    var loadFailed by remember { mutableStateOf(false) }
    var reportsFailed by remember { mutableStateOf(false) }
    var loadAttempt by remember { mutableStateOf(0) }
    var saving by remember { mutableStateOf(false) }
    var saveMessage by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(familyId, loadAttempt) {
        loadFailed = false
        try {
            PairingRepository().ensureAnonymousSignIn()
            val apps = RuleRepository().getBlockedApps(familyId)
            savedApps = apps.toSet()
            if (draftApps == null) draftApps = ArrayList(apps)
        } catch (exception: CancellationException) {
            throw exception
        } catch (_: Exception) {
            loadFailed = true
        }
    }

    LaunchedEffect(familyId, savedApps != null, loadAttempt) {
        if (savedApps == null) return@LaunchedEffect
        reportsFailed = false
        try {
            reportedApps = usageRepository.getSeenAppPackages(familyId)
            today = usageRepository.getTodayUsage(familyId).associate { it.appPackage to it.minutesUsed }
        } catch (exception: CancellationException) {
            throw exception
        } catch (_: Exception) {
            reportsFailed = true
        }
    }

    LaunchedEffect(familyId, savedApps != null, loadAttempt) {
        if (savedApps == null) return@LaunchedEffect
        installedFailed = false
        try {
            val family = FirebaseServices.firestore.collection("families").document(familyId)
            installedApps = family.collection("installedApps").get().await().documents
                .associate { it.id to (it.getString("label") ?: it.id) }
            pendingApps = family.collection("pendingApps").get().await().documents
                .associate { it.id to (it.getString("label") ?: it.id) }
        } catch (exception: CancellationException) {
            throw exception
        } catch (_: Exception) {
            installedFailed = true
        }
    }

    LaunchedEffect(familyId, savedApps != null, loadAttempt) {
        if (savedApps == null) return@LaunchedEffect
        schedulesFailed = false
        try {
            ScheduleRepository().updates(familyId).collect { schedules = it }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            schedulesFailed = true
        }
    }
    editing?.let { id ->
        schedules?.let { rules ->
            ScheduleEditor(familyId, id, rules[id] ?: AppSchedule()) { editing = null }
        }
    }
    val canSchedule = schedules != null && !schedulesFailed
    val canEdit = savedApps != null && !saving
    Column(
        modifier = Modifier.fillMaxSize().systemBarsPadding().imePadding().padding(horizontal = 20.dp)
    ) {
        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Text("ပိတ်ဆို့မည့် အက်ပ်များ", style = MaterialTheme.typography.headlineSmall)
                Text("ပိတ်ဆို့လိုသော ဂိမ်းနှင့် အခြားအက်ပ်များကို ရွေးပါ။")
            }
            if (savedApps == null) {
                item {
                    if (loadFailed) {
                        Text("ပိတ်ဆို့ထားသော အက်ပ်စာရင်းကို ဖတ်၍ မရပါ။")
                        TextButton(onClick = { loadAttempt++ }) { Text("ထပ်ကြိုးစားမည်") }
                    } else {
                        Text("ပိတ်ဆို့ထားသော အက်ပ်စာရင်းကို ဖတ်နေသည်…")
                    }
                }
            } else {
                item {
                    Card(modifier = Modifier.fillMaxWidth()) {
                        TextButton(enabled = canSchedule, onClick = { editing = SHARED_GAMES }) {
                            Text("ဂိမ်းများ • စုပေါင်းကစားချိန်နှင့် အချိန်ဇယား")
                        }
                    }
                    if (schedulesFailed) {
                        Text("အချိန်ဇယားများ ဖတ်၍ မရပါ။")
                        TextButton(onClick = { loadAttempt++ }) { Text("ထပ်ကြိုးစားမည်") }
                    }
                    OutlinedTextField(
                        value = input,
                        onValueChange = {
                            input = it
                            invalidInput = false
                        },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("အက်ပ် ပက်ကေ့ချ်အမည်") },
                        placeholder = { Text("com.example.game") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
                        isError = invalidInput,
                        enabled = canEdit,
                        singleLine = true
                    )
                    TextButton(enabled = canSchedule && packageNamePattern.matches(input.trim()),
                        onClick = { editing = input.trim() }) { Text("ဤအက်ပ်၏ အချိန်ဇယား ပြင်ရန်") }
                    if (invalidInput) Text("မှန်ကန်သော ပက်ကေ့ချ်အမည် ထည့်ပါ။")
                    TextButton(
                        enabled = canEdit && input.isNotBlank(),
                        onClick = {
                            val app = input.trim()
                            invalidInput = !packageNamePattern.matches(app)
                            if (!invalidInput) {
                                draftApps = ArrayList(selectedApps + app)
                                input = ""
                                saveMessage = null
                            }
                        }
                    ) {
                        Text("စာရင်းထဲ ထည့်မည်")
                    }
                }
                if (reportsFailed) {
                    item {
                        Text("အသုံးပြုမှု မှတ်တမ်းများကို ဖတ်၍ မရပါ။")
                        TextButton(onClick = { loadAttempt++ }) { Text("ထပ်ကြိုးစားမည်") }
                    }
                }
                if (installedFailed) {
                    item {
                        Text("ထည့်သွင်းထားသော အက်ပ်စာရင်းကို ဖတ်၍ မရပါ။")
                        TextButton(onClick = { loadAttempt++ }) { Text("ထပ်ကြိုးစားမည်") }
                    }
                } else if (installedApps != null) {
                    item {
                        Text("ကလေးဖုန်းတွင် ထည့်သွင်းထားသော အက်ပ် ${installedApps!!.size} ခု")
                    }
                }
                if (pendingApps.isNotEmpty()) {
                    item {
                        Text("အက်ပ်အသစ်များ — ခွင့်ပြုရန် စောင့်နေသည်", style = MaterialTheme.typography.titleMedium)
                        Text("ခွင့်မပြုမချင်း ဤအက်ပ်များကို သုံးခွင့်မရပါ။")
                    }
                    items(pendingApps.keys.sorted(), key = { "pending:$it" }) { app ->
                        Card(modifier = Modifier.fillMaxWidth()) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(pendingApps[app].orEmpty(), style = MaterialTheme.typography.titleMedium)
                                Text(app, style = MaterialTheme.typography.bodySmall)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    TextButton(enabled = app !in pendingBusy, onClick = {
                                        pendingBusy = pendingBusy + app
                                        scope.launch {
                                            try {
                                                FirebaseServices.firestore.collection("families").document(familyId)
                                                    .collection("pendingApps").document(app).delete().await()
                                                pendingApps = pendingApps - app
                                                saveMessage = "ခွင့်ပြုပြီးပါပြီ။"
                                            } catch (exception: CancellationException) {
                                                throw exception
                                            } catch (_: Exception) {
                                                saveMessage = "ခွင့်ပြု၍ မရပါ။ ထပ်ကြိုးစားပါ။"
                                            } finally {
                                                pendingBusy = pendingBusy - app
                                            }
                                        }
                                    }) { Text("ခွင့်ပြုရန်") }
                                    TextButton(enabled = app !in pendingBusy, onClick = {
                                        pendingBusy = pendingBusy + app
                                        scope.launch {
                                            try {
                                                val blocked = (savedApps.orEmpty() + app).sorted()
                                                RuleRepository().updateBlockedApps(familyId, blocked)
                                                savedApps = blocked.toSet()
                                                draftApps = ArrayList(selectedApps + app)
                                                FirebaseServices.firestore.collection("families").document(familyId)
                                                    .collection("pendingApps").document(app).delete().await()
                                                pendingApps = pendingApps - app
                                                saveMessage = "ပိတ်ဆို့ထားပြီးပါပြီ။"
                                            } catch (exception: CancellationException) {
                                                throw exception
                                            } catch (_: Exception) {
                                                saveMessage = "ပိတ်ဆို့၍ မရပါ။ ထပ်ကြိုးစားပါ။"
                                            } finally {
                                                pendingBusy = pendingBusy - app
                                            }
                                        }
                                    }) { Text("ပိတ်ထားရန်") }
                                }
                            }
                        }
                    }
                }

                val labels = installedApps.orEmpty()
                val apps = (labels.keys + reportedApps + today.keys + savedApps.orEmpty() + selectedApps + (schedules.orEmpty().keys - SHARED_GAMES))
                    .sortedWith(compareBy({ (labels[it] ?: it).lowercase() }, { it }))
                items(apps, key = { it }) { app ->
                    val checked = app in selectedApps
                    Row(
                        modifier = Modifier.fillMaxWidth().toggleable(
                            value = checked,
                            enabled = canEdit,
                            role = Role.Checkbox,
                            onValueChange = { shouldBlock ->
                                draftApps = ArrayList(if (shouldBlock) selectedApps + app else selectedApps - app)
                                saveMessage = null
                            }
                        ).padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Checkbox(checked = checked, onCheckedChange = null, enabled = canEdit)
                        Column {
                            Text(labels[app] ?: app)
                            if (labels[app] != null && labels[app] != app) {
                                Text(app, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                    val limit = schedules?.get(app)?.dailyLimitMinutes ?: 0
                    val limitText = if (limit == 0) "မကန့်သတ်ပါ" else "$limit မိနစ်"
                    val used = today[app]?.let { "ယနေ့ $it မိနစ် • " }.orEmpty()
                    TextButton(enabled = canSchedule, onClick = { editing = app }) {
                        Text("${used}နေ့စဉ် $limitText • ပြင်ရန်")
                    }
                }
            }
        }

        saveMessage?.let { Text(it) }
        Button(
            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
            enabled = canEdit && selectedApps != savedApps,
            onClick = {
                saving = true
                saveMessage = null
                scope.launch {
                    try {
                        RuleRepository().updateBlockedApps(familyId, selectedApps.sorted())
                        savedApps = selectedApps
                        saveMessage = "ပိတ်ဆို့မည့် အက်ပ်စာရင်းကို သိမ်းပြီးပါပြီ။"
                    } catch (exception: CancellationException) {
                        throw exception
                    } catch (_: Exception) {
                        saveMessage = "စာရင်းကို သိမ်း၍ မရပါ။ ထပ်ကြိုးစားပါ။"
                    } finally {
                        saving = false
                    }
                }
            }
        ) {
            Text(if (saving) "သိမ်းနေသည်…" else "စာရင်းသိမ်းမည်")
        }
    }
}
