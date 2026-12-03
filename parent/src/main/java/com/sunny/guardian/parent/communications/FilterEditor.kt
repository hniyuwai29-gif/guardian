package com.sunny.guardian.parent.communications

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import com.sunny.guardian.core.firebase.FirebaseServices
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.launch

@Composable
internal fun FilterEditor(family: String, sms: Boolean, dismiss: () -> Unit) {
    val doc = remember(family, sms) { FirebaseServices.firestore.collection("families").document(family)
        .collection("settings").document(if (sms) "smsKeywords" else "callFilter") }
    val key = if (sms) "keywords" else "numbers"
    var original by remember(doc) { mutableStateOf<Map<String, Any>?>(null) }
    var mode by rememberSaveable { mutableStateOf("off") }
    var lines by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    LaunchedEffect(doc) {
        try {
            val data = doc.get().await().data.orEmpty()
            original = data
            mode = data["mode"] as? String ?: "off"
            lines = (data[key] as? List<*>)?.filterIsInstance<String>()?.joinToString("\n").orEmpty()
        } catch (e: CancellationException) { throw e } catch (_: Exception) { error = "ဆက်တင်များ ဖတ်မရပါ" }
    }
    AlertDialog(onDismissRequest = { if (!busy) dismiss() },
        title = { Text(if (sms) "စာတို စကားလုံးများ" else "ဖုန်းနံပါတ် စစ်ထုတ်မှု") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(if (sms) "ကလေးဖုန်းသည် အဝင် SMS များတွင် ဤစကားလုံးများကို ရှာပြီး ကိုက်ညီပါက သတိပေးချက် ပို့ပါမည်။"
                    else "ကလေးဖုန်းသည် ဤစာရင်းအတိုင်း အဝင်ခေါ်ဆိုမှုများကို စစ်ထုတ်ပါမည်။ ကလေးဖုန်းတွင် ခေါ်ဆိုမှု စစ်ဆေးခွင့် ဖွင့်ထားရန် လိုအပ်သည်။")
                if (!sms) for ((value, label) in listOf("off" to "ပိတ်ထားရန်", "blacklist" to "ပိတ်မည့်စာရင်း", "whitelist" to "ခွင့်ပြုမည့်စာရင်း")) {
                    FilterChip(mode == value, { mode = value }, { Text(label) }, enabled = original != null && !busy)
                }
                OutlinedTextField(value = lines, onValueChange = { lines = it }, enabled = original != null && !busy,
                    label = { Text(if (sms) "တစ်ကြောင်းလျှင် စကားလုံးတစ်လုံး" else "တစ်ကြောင်းလျှင် နံပါတ်တစ်ခု") })
                if (!sms && mode == "whitelist" && lines.lines().none { it.isNotBlank() }) {
                    Text("ခွင့်ပြုမည့်စာရင်း ဗလာဖြစ်နေပါက မည်သည့်ခေါ်ဆိုမှုကိုမျှ မပိတ်ပါ။ နံပါတ်များ ထည့်ပါ။")
                }
                if (error.isNotBlank()) Text(error)
            }
        },
        confirmButton = { TextButton(enabled = original != null && !busy, onClick = {
            val entries = lines.lines().map(String::trim).filter(String::isNotEmpty).distinct()
            if (entries.size > 100 || entries.any { it.length > 80 || (!sms && !it.matches(Regex("[+0-9 ()-]{1,32}"))) }) {
                error = "စာရင်း ပြန်စစ်ပါ · အများဆုံး ၁၀၀ ခု"
            } else {
                busy = true
                scope.launch {
                    try {
                        val data = mutableMapOf<String, Any>(key to entries)
                        if (!sms) data["mode"] = mode
                        FirebaseServices.firestore.runTransaction { tx ->
                            check(tx.get(doc).data.orEmpty() == original)
                            tx.set(doc, data)
                        }.await()
                        dismiss()
                    } catch (e: CancellationException) { throw e } catch (_: Exception) {
                        error = "မသိမ်းနိုင်ပါ · ပြန်ဖွင့်ပြီး စမ်းပါ"
                    } finally { busy = false }
                }
            }
        }) { Text("သိမ်းရန်") } },
        dismissButton = { TextButton(onClick = dismiss, enabled = !busy) { Text("ပယ်ဖျက်ရန်") } })
}
