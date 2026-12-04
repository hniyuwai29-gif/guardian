package com.sunny.guardian.parent

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.MetadataChanges
import com.sunny.guardian.core.firebase.FirebaseServices
import java.text.DateFormat
import java.util.Locale
import kotlinx.coroutines.delay

private val labels = mapOf(
    "usageAccess" to "အသုံးပြုမှု", "accessibility" to "အသုံးပြုနိုင်မှု",
    "notifications" to "အသိပေးချက်", "location" to "တည်နေရာ",
    "backgroundLocation" to "နောက်ခံတည်နေရာ", "batteryExemption" to "ဘက်ထရီ ကင်းလွတ်ခွင့်",
    "callScreening" to "ခေါ်ဆိုမှု စစ်ဆေးခွင့်", "smsReceive" to "SMS အဝင်စောင့်ကြည့်ခွင့်",
    "dndAccess" to "Do Not Disturb ခွင့်ပြုချက်"
)

@Composable
internal fun ChildStatusCard(family: String, details: Boolean = false, onMissing: (Int?) -> Unit = {}) {
    var attempt by remember(family) { mutableIntStateOf(0) }
    var snapshot by remember(family, attempt) { mutableStateOf<DocumentSnapshot?>(null) }
    var failed by remember(family, attempt) { mutableStateOf(false) }
    DisposableEffect(family, attempt) {
        val listener = try {
            FirebaseServices.firestore.collection("families").document(family).collection("status").document("child")
                .addSnapshotListener(MetadataChanges.INCLUDE) { doc, error ->
                    failed = error != null
                    snapshot = doc
                }
        } catch (_: Exception) {
            failed = true
            null
        }
        onDispose { listener?.remove() }
    }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = System.currentTimeMillis()
            delay(15_000)
        }
    }
    val doc = snapshot
    val seen = doc?.getTimestamp("lastSeenAt")?.toDate()
    val flags = doc?.get("permissions") as? Map<*, *>
    LaunchedEffect(flags) { onMissing(flags?.values?.count { it == false }) }
    Card(Modifier.fillMaxWidth(), shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = guardianColors.primary, contentColor = androidx.compose.ui.graphics.Color.White)) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("မောင်လေး", style = MaterialTheme.typography.headlineMedium)
            when {
                failed -> TextButton(onClick = { attempt++ }) { Text("အခြေအနေ ဖတ်မရပါ · ပြန်စမ်းရန်") }
                doc == null -> Text("ရယူနေသည်…")
                doc.metadata.isFromCache && !doc.exists() -> Text("ဆာဗာမှ အခြေအနေကို စောင့်နေသည်…")
                seen == null -> Text("စက်အခြေအနေ မရရှိသေးပါ")
                else -> {
                    val age = now - seen.time
                    val state = when {
                        age <= 600_000 -> "အွန်လိုင်း"
                        age <= 1_800_000 -> "မကြာသေးမီက"
                        else -> "အော့ဖ်လိုင်း"
                    }
                    val charging = if (doc.getBoolean("isCharging") == true) " · အားသွင်းနေသည်" else ""
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (chip in listOf(state, "ဘက်ထရီ ${doc.getLong("batteryPercent") ?: "—"}%$charging")) {
                            Surface(shape = androidx.compose.foundation.shape.CircleShape) {
                                Text(chip, Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
                            }
                        }
                    }
                    Text("ဗားရှင်း ${doc.getString("appVersionName") ?: "—"} (${doc.getLong("appVersionCode") ?: "—"})")
                    val formatter = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT, Locale.forLanguageTag("my"))
                    Text("နောက်ဆုံး မြင်ရချိန် · ${formatter.format(seen)}")
                    if (doc.metadata.isFromCache) Text("ဖုန်းတွင် သိမ်းထားသည့် နောက်ဆုံး အခြေအနေ")
                    if (details) labels.forEach { (key, label) ->
                        val mark = when (flags?.get(key)) { true -> "✓"; false -> "✗"; else -> "—" }
                        Text("$mark  $label")
                    }

                }
            }
            Text("မျှဝေမှုဖွင့်ပြီး ဝန်ဆောင်မှုများ လည်ပတ်နေစဉ် ၅ မိနစ်ခန့်တိုင်း ပို့သည်။ နောက်ဆုံး မြင်ရချိန်သည် ဆာဗာသို့ နောက်ဆုံး အောင်မြင်စွာ ပို့ခဲ့သည့်အချိန် ဖြစ်သည်။",
                style = MaterialTheme.typography.bodySmall)
        }
    }
}
