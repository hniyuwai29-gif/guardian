package com.sunny.guardian.parent.webfilter

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.google.firebase.firestore.Query
import com.sunny.guardian.core.firebase.DomainHistory
import com.sunny.guardian.core.firebase.FirebaseServices
import com.sunny.guardian.core.firebase.WebFilterSettings
import com.sunny.guardian.parent.R
import java.text.DateFormat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

@Composable
internal fun WebFilterScreen(familyId: String) {
    val scope = rememberCoroutineScope()
    var settings by remember { mutableStateOf<WebFilterSettings?>(null) }
    var input by rememberSaveable { mutableStateOf("") }
    var loadFailed by remember { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableIntStateOf(0) }
    var mode by remember { mutableStateOf("off") }
    var allowed by remember { mutableStateOf(emptySet<String>()) }
    val document = remember(familyId) { WebFilterSettings.document(familyId) }

    DisposableEffect(document, attempt) {
        loadFailed = false
        val listener = document.addSnapshotListener { snapshot, failure ->
            loadFailed = failure != null
            mode = snapshot?.getString("mode") ?: if (snapshot?.getBoolean("enabled") == true) "blacklist" else "off"
            allowed = (snapshot?.get("allowedDomains") as? List<*>)?.filterIsInstance<String>()?.toSet().orEmpty()
            settings = snapshot?.let { WebFilterSettings.from(it) }
        }
        onDispose { listener.remove() }
    }

    fun save(add: String? = null, remove: String? = null, selectedMode: String? = null) {
        saving = true
        error = 0
        val editAllowlist = mode == "whitelist"
        scope.launch {
            try {
                val saved = FirebaseServices.firestore.runTransaction { transaction ->
                    val snapshot = transaction.get(document)
                    val current = WebFilterSettings.from(snapshot)
                    val previous = snapshot.getString("mode") ?: if (current.enabled) "blacklist" else "off"
                    val next = selectedMode ?: previous
                    val allow = (snapshot.get("allowedDomains") as? List<*>)?.filterIsInstance<String>().orEmpty().toMutableSet()
                    val blocked = current.blockedDomains.toMutableSet()
                    val domains = if (editAllowlist) allow else blocked
                    if (add != null && add in domains) return@runTransaction false

                    add?.let(domains::add)
                    remove?.let(domains::remove)
                    transaction.set(document, mapOf(
                        "blockedDomains" to blocked.sorted(), "allowedDomains" to allow.sorted(), "mode" to next,
                        "enabled" to (next == "blacklist")
                    ))
                    true
                }.await()
                if (!saved) error = R.string.web_filter_duplicate
                else if (add != null) input = ""
            } catch (exception: CancellationException) {
                throw exception
            } catch (_: Exception) {
                error = R.string.web_filter_save_error
            } finally {
                saving = false
            }
        }
    }

    val current = settings
    val domains = if (mode == "whitelist") allowed else current?.blockedDomains.orEmpty()
    LazyColumn(
        modifier = Modifier.fillMaxWidth().imePadding().padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Text(stringResource(R.string.web_filter_title), style = MaterialTheme.typography.headlineSmall)
            Text(stringResource(R.string.web_filter_summary))
        }
        if (current == null) {
            item {
                if (loadFailed) {
                    Text(stringResource(R.string.web_filter_load_error))
                    TextButton(onClick = { attempt++ }) { Text(stringResource(R.string.web_filter_retry)) }
                } else {
                    Text(stringResource(R.string.web_filter_loading))
                }
            }
        } else {
            item {
                for ((value, label) in listOf("off" to "ကန့်သတ်မထားပါ", "blacklist" to "ပိတ်မည့်စာရင်း", "whitelist" to "ခွင့်ပြုမည့်စာရင်း")) {
                    androidx.compose.material3.FilterChip(mode == value, { save(selectedMode = value) }, { Text(label) }, enabled = !saving)
                }
                if (mode == "whitelist") Text("ကလေးဖုန်းတွင် Guardian 1.11 နှင့်အထက် VPN ဖွင့်ထားလျှင် စာရင်းပါ ဒိုမိန်းများနှင့် ၎င်းတို့၏ ဒိုမိန်းခွဲများကိုသာ ခွင့်ပြုသည်။")
                OutlinedTextField(
                    value = input,
                    onValueChange = {
                        input = it
                        error = 0
                    },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.web_filter_domain)) },
                    placeholder = { Text("example.com") },
                    singleLine = true,
                    enabled = !saving,
                    isError = error == R.string.web_filter_invalid || error == R.string.web_filter_duplicate
                )
                Button(enabled = !saving, onClick = {
                    val domain = WebFilterSettings.normalizeDomain(input)
                    when {
                        domain == null -> error = R.string.web_filter_invalid
                        domain in domains -> error = R.string.web_filter_duplicate
                        else -> save(add = domain)
                    }
                }) { Text(stringResource(R.string.web_filter_add)) }
                if (error != 0) Text(stringResource(error), color = MaterialTheme.colorScheme.error)
                if (saving) Text(stringResource(R.string.web_filter_saving))
                if (domains.isEmpty()) Text(stringResource(R.string.web_filter_empty))
            }
            items(domains.sorted(), key = { it }) { domain ->
                Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                    Text(domain, Modifier.weight(1f))
                    TextButton(enabled = !saving, onClick = { save(remove = domain) }) {
                        Text(stringResource(R.string.web_filter_remove))
                    }
                }
            }
            item {
                Text("ဝဘ် အသုံးပြုမှတ်တမ်း", style = MaterialTheme.typography.titleMedium)
                DomainHistoryList(familyId)
            }
        }
    }
}

@Composable
private fun DomainHistoryList(familyId: String) {
    var entries by remember { mutableStateOf<List<HistoryEntry>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf(false) }

    DisposableEffect(familyId) {
        val registration = DomainHistory.collection(familyId)
            .orderBy("timestamp", Query.Direction.DESCENDING)
            .limit(50)
            .addSnapshotListener { snapshots, failure ->
                loading = false
                error = failure != null
                if (snapshots != null) {
                    entries = snapshots.documents.mapNotNull { document ->
                        val domain = document.getString("domain") ?: return@mapNotNull null
                        HistoryEntry(
                            id = document.id,
                            domain = domain,
                            blocked = document.getBoolean("blocked") == true,
                            time = document.getTimestamp("timestamp")?.toDate()?.time
                        )
                    }
                }
            }
        onDispose { registration.remove() }
    }

    when {
        loading -> Text("မှတ်တမ်းများ ရယူနေပါသည်…")
        error -> Text("မှတ်တမ်းများ ဖတ်မရပါ။", color = MaterialTheme.colorScheme.error)
        entries.isEmpty() -> Text("ဝဘ်အသုံးပြုမှတ်တမ်း မရှိသေးပါ။")
        else -> entries.forEach { entry ->
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(entry.domain)
                    entry.time?.let {
                        Text(DateFormat.getDateTimeInstance().format(java.util.Date(it)),
                            style = MaterialTheme.typography.bodySmall)
                    }
                }
                Text(
                    if (entry.blocked) "⛔ ပိတ်ဆို့ထားသည်" else "✅ ခွင့်ပြုထားသည်",
                    color = if (entry.blocked) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                )
            }
        }
    }
}

private data class HistoryEntry(val id: String, val domain: String, val blocked: Boolean, val time: Long?)
