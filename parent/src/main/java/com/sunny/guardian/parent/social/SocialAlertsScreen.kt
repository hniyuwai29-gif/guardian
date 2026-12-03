package com.sunny.guardian.parent.social

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.unit.dp
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.Query
import com.sunny.guardian.core.firebase.FirebaseServices
import com.sunny.guardian.core.firebase.SocialDetectionSettings
import com.sunny.guardian.parent.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import java.text.DateFormat

@Composable
internal fun SocialAlertsScreen(familyId: String) {
    val scope = rememberCoroutineScope()
    val settings = remember(familyId) { SocialDetectionSettings.document(familyId) }
    var input by rememberSaveable(familyId) { mutableStateOf("") }
    var saving by remember(familyId) { mutableStateOf(false) }
    var saveError by remember(familyId) { mutableIntStateOf(0) }
    var settingsAttempt by remember(familyId) { mutableIntStateOf(0) }
    var alertsAttempt by remember(familyId) { mutableIntStateOf(0) }
    var keywords by remember(familyId, settingsAttempt) { mutableStateOf<List<String>?>(null) }
    var alerts by remember(familyId, alertsAttempt) { mutableStateOf<List<DocumentSnapshot>?>(null) }
    var settingsFailed by remember(familyId, settingsAttempt) { mutableStateOf(false) }
    var alertsFailed by remember(familyId, alertsAttempt) { mutableStateOf(false) }
    val dateFormat = remember { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT) }

    DisposableEffect(settings, settingsAttempt) {
        val listener = settings.addSnapshotListener { snapshot, error ->
            settingsFailed = error != null
            keywords = snapshot?.let(SocialDetectionSettings::keywords)
        }
        onDispose { listener.remove() }
    }

    DisposableEffect(familyId, alertsAttempt) {
        val listener = SocialDetectionSettings.alerts(familyId)
            .orderBy("timestamp", Query.Direction.DESCENDING)
            .addSnapshotListener { snapshot, error ->
                alertsFailed = error != null
                alerts = snapshot?.documents
            }
        onDispose { listener.remove() }
    }

    fun save(keyword: String, add: Boolean) {
        saving = true
        saveError = 0
        scope.launch {
            try {
                saveError = FirebaseServices.firestore.runTransaction { transaction ->
                    val current = SocialDetectionSettings.keywords(transaction.get(settings))
                    val exists = current.any { it.equals(keyword, ignoreCase = true) }
                    val updated = when {
                        !add -> current.filterNot { it.equals(keyword, ignoreCase = true) }
                        exists -> return@runTransaction R.string.social_keyword_duplicate
                        current.size >= SocialDetectionSettings.MAX_KEYWORDS ->
                            return@runTransaction R.string.social_keyword_limit
                        else -> current + keyword
                    }
                    transaction.set(settings, mapOf("keywords" to updated))
                    0
                }.await()
                if (add && saveError == 0) input = ""
            } catch (exception: CancellationException) {
                throw exception
            } catch (_: Exception) {
                saveError = R.string.social_keyword_save_error
            } finally {
                saving = false
            }
        }
    }

    val currentKeywords = keywords
    val context = androidx.compose.ui.platform.LocalContext.current
    val prefs = remember { context.getSharedPreferences("parent_display_filters", 0) }
    var muted by remember(familyId) { mutableStateOf(prefs.getStringSet("social:$familyId", emptySet()).orEmpty().toSet()) }
    val apps = (alerts.orEmpty().mapNotNull { it.getString("appPackage") } + muted).distinct().sorted()
    val currentAlerts = alerts?.filter { it.getString("appPackage") !in muted }
    LazyColumn(
        modifier = Modifier.fillMaxSize().imePadding().padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        items(apps, key = { "app:$it" }) { pkg ->
            androidx.compose.material3.FilterChip(pkg !in muted, {
                muted = if (pkg in muted) muted - pkg else muted + pkg
                prefs.edit().putStringSet("social:$familyId", muted).apply()
            }, { Text("ဤဖုန်းတွင် ပြရန် · $pkg") })
        }
        item {
            Text(stringResource(R.string.social_keywords_title), style = MaterialTheme.typography.headlineSmall)
        }
        when {
            settingsFailed -> item {
                SocialLoadError(R.string.social_keywords_load_error) { settingsAttempt++ }
            }
            currentKeywords == null -> item { Text(stringResource(R.string.social_loading)) }
            else -> {
                item {
                    OutlinedTextField(
                        value = input,
                        onValueChange = {
                            input = it
                            saveError = 0
                        },
                        label = { Text(stringResource(R.string.social_keyword_input)) },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        enabled = !saving
                    )
                    Button(enabled = !saving, onClick = {
                        val keyword = SocialDetectionSettings.keyword(input)
                        if (keyword == null) saveError = R.string.social_keyword_invalid
                        else save(keyword, add = true)
                    }) { Text(stringResource(R.string.social_keyword_add)) }
                    if (saving) Text(stringResource(R.string.social_saving))
                    if (saveError != 0) {
                        Text(stringResource(saveError), color = MaterialTheme.colorScheme.error)
                    }
                    if (currentKeywords.isEmpty()) Text(stringResource(R.string.social_keywords_empty))
                }
                items(currentKeywords) { keyword ->
                    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                        Text(keyword, Modifier.weight(1f))
                        TextButton(enabled = !saving, onClick = { save(keyword, add = false) }) {
                            Text(stringResource(R.string.social_keyword_remove, keyword))
                        }
                    }
                }
            }
        }

        item {
            Text(stringResource(R.string.social_alerts_title), style = MaterialTheme.typography.headlineSmall)
        }
        when {
            alertsFailed -> item { SocialLoadError(R.string.social_alerts_load_error) { alertsAttempt++ } }
            currentAlerts == null -> item { Text(stringResource(R.string.social_loading)) }
            currentAlerts.isEmpty() -> item { Text(stringResource(R.string.social_alerts_empty)) }
            else -> items(currentAlerts, key = { it.id }) { alert ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        val appPackage = alert.getString("appPackage").orEmpty()
                        val appName = alert.getString("appName").orEmpty().ifBlank { appPackage }
                        Text(appName, style = MaterialTheme.typography.titleMedium)
                        if (appPackage != appName) Text(appPackage, style = MaterialTheme.typography.bodySmall)
                        Text(stringResource(R.string.social_alert_keyword, alert.getString("keyword").orEmpty()))
                        alert.getString("snippet")?.takeIf { it.isNotBlank() }?.let { Text(it) }
                        alert.getTimestamp("timestamp")?.let {
                            Text(dateFormat.format(it.toDate()), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SocialLoadError(message: Int, onRetry: () -> Unit) {
    Text(stringResource(message), color = MaterialTheme.colorScheme.error)
    TextButton(onClick = onRetry) { Text(stringResource(R.string.social_retry)) }
}
