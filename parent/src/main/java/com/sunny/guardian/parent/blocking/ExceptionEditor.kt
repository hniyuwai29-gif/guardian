package com.sunny.guardian.parent.blocking

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.sunny.guardian.core.firebase.FirebaseServices
import com.sunny.guardian.parent.usage.UsageReportRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

@Composable
internal fun ExceptionEditor(family: String, zone: Boolean) {
    val ref = remember(family) { FirebaseServices.firestore.collection("families").document(family) }
    val settings = ref.collection("settings")
    val packages = settings.document("alwaysAllowed").collection("packages")
    val zoneDoc = settings.document("downtimeZone")
    val scheduleDoc = ref.collection("rules").document("current")
    var enabled by remember { mutableStateOf(false) }
    var start by remember { mutableStateOf("22:00") }
    var end by remember { mutableStateOf("07:00") }
    var rows by remember { mutableStateOf(emptyMap<String, String>()) }
    var chosen by remember { mutableStateOf(emptySet<String>()) }
    var input by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf(false) }
    var refresh by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(family, refresh) {
        busy = true
        error = false
        try {
            if (zone) {
                val schedule = scheduleDoc.get().await()
                enabled = schedule.getBoolean("downtimeSchedule.enabled") ?: false
                start = schedule.getString("downtimeSchedule.startTime") ?: "22:00"
                end = schedule.getString("downtimeSchedule.endTime") ?: "07:00"
                chosen = setOf(zoneDoc.get().await().getString("zoneId").orEmpty())
                rows = mapOf("" to "မည်သည့်နေရာမဆို") + ref.collection("safeZones").get().await().documents
                    .filter { it.getBoolean("enabled") == true }.associate { it.id to (it.getString("name") ?: it.id) }
            } else {
                chosen = packages.get().await().documents.map { it.id }.toSet()
                rows = (chosen + UsageReportRepository().getSeenAppPackages(family)).sorted().associateWith { it }
            }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { error = true }
        finally { busy = false }
    }
    fun change(id: String) {
        busy = true
        scope.launch {
            try {
                if (zone) {
                    val batch = FirebaseServices.firestore.batch()
                    batch.set(zoneDoc, mapOf("zoneId" to id))
                    batch.set(scheduleDoc, mapOf("downtimeSchedule" to mapOf("enabled" to enabled,
                        "startTime" to start, "endTime" to end)), com.google.firebase.firestore.SetOptions.merge())
                    batch.commit().await()
                }
                else if (id in chosen) packages.document(id).delete().await()
                else packages.document(id).set(mapOf("allowed" to true)).await()
                refresh++
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { error = true; busy = false }
        }
    }
    LazyColumn(Modifier.systemBarsPadding().padding(16.dp)) {
        item {
            Text(if (zone) "အနားယူချိန် သက်ရောက်မည့် နေရာ" else "အမြဲ ခွင့်ပြုထားသော အက်ပ်များ", style = MaterialTheme.typography.titleLarge)
            if (busy) LinearProgressIndicator()
            if (error) TextButton(onClick = { refresh++ }) { Text("မအောင်မြင်ပါ · ပြန်စမ်းရန်") }
            if (zone && !busy && !error) {
                Text("အနားယူချိန် ဖွင့်ရန်")
                Switch(checked = enabled, onCheckedChange = { enabled = it })
                OutlinedTextField(start, { start = it }, label = { Text("စချိန် (HH:mm)") }, singleLine = true)
                OutlinedTextField(end, { end = it }, label = { Text("ဆုံးချိန် (HH:mm)") }, singleLine = true)
                val format = Regex("(?:[01][0-9]|2[0-3]):[0-5][0-9]")
                val valid = start.matches(format) && end.matches(format) && (!enabled || start != end)
                if (!valid) Text("၂၄ နာရီပုံစံဖြင့် မတူသော စချိန်နှင့် ဆုံးချိန် ထည့်ပါ။")
                Button(enabled = valid && chosen.singleOrNull() in rows.keys, onClick = { change(chosen.single()) }) {
                    Text("အနားယူချိန်နှင့် နေရာ သိမ်းရန်")
                }
            }
            if (!zone) {
                OutlinedTextField(input, { input = it }, label = { Text("အက်ပ် ပက်ကေ့ချ်အမည်") }, singleLine = true)
                Button(enabled = !busy && !error && input !in chosen && input.length <= 255 &&
                    input.matches(Regex("[A-Za-z0-9_]+([.][A-Za-z0-9_]+)+")),
                    onClick = { change(input); input = "" }) { Text("ခွင့်ပြုရန်") }
            }
        }
        items(rows.keys.toList(), key = { it }) { id ->
            TextButton(enabled = !busy && !error, onClick = { if (zone) chosen = setOf(id) else change(id) }) {
                Text((if (id in chosen) "✓ " else "○ ") + rows[id].orEmpty())
            }
        }
    }
}
