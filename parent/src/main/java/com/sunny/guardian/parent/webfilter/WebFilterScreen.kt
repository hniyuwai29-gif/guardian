package com.sunny.guardian.parent.webfilter

import androidx.compose.foundation.layout.Arrangement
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
import com.sunny.guardian.core.firebase.FirebaseServices
import com.sunny.guardian.core.firebase.WebFilterSettings
import com.sunny.guardian.parent.R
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
    val document = remember(familyId) { WebFilterSettings.document(familyId) }

    DisposableEffect(document, attempt) {
        loadFailed = false
        val listener = document.addSnapshotListener { snapshot, failure ->
            loadFailed = failure != null
            settings = snapshot?.let { WebFilterSettings.from(it) }
        }
        onDispose { listener.remove() }
    }

    fun save(add: String? = null, remove: String? = null, enabled: Boolean? = null) {
        saving = true
        error = 0
        scope.launch {
            try {
                val saved = FirebaseServices.firestore.runTransaction { transaction ->
                    val current = WebFilterSettings.from(transaction.get(document))
                    if (add != null && add in current.blockedDomains) return@runTransaction false

                    val domains = current.blockedDomains.toMutableSet()
                    add?.let(domains::add)
                    remove?.let(domains::remove)
                    transaction.set(document, mapOf(
                        "blockedDomains" to domains.sorted(),
                        "enabled" to (enabled ?: current.enabled)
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
                val title = stringResource(R.string.web_filter_title)
                Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                    Text(stringResource(if (current.enabled) R.string.web_filter_on else R.string.web_filter_off))
                    Switch(
                        checked = current.enabled,
                        onCheckedChange = { save(enabled = it) },
                        enabled = !saving,
                        modifier = Modifier.semantics { contentDescription = title }
                    )
                }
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
                        domain in current.blockedDomains -> error = R.string.web_filter_duplicate
                        else -> save(add = domain)
                    }
                }) { Text(stringResource(R.string.web_filter_add)) }
                if (error != 0) Text(stringResource(error), color = MaterialTheme.colorScheme.error)
                if (saving) Text(stringResource(R.string.web_filter_saving))
                if (current.blockedDomains.isEmpty()) Text(stringResource(R.string.web_filter_empty))
            }
            items(current.blockedDomains.sorted(), key = { it }) { domain ->
                Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                    Text(domain, Modifier.weight(1f))
                    TextButton(enabled = !saving, onClick = { save(remove = domain) }) {
                        Text(stringResource(R.string.web_filter_remove))
                    }
                }
            }
        }
    }
}
