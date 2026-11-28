package com.sunny.guardian.parent.location

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.QuerySnapshot
import com.sunny.guardian.core.models.SafeZone
import com.sunny.guardian.parent.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.text.DateFormat

@Composable
internal fun GeofencingScreen(familyId: String, onBack: () -> Unit) {
    val repository = remember { LocationRepository() }
    val zones = observeLocations(familyId) { repository.safeZones(familyId) }
    val alerts = observeLocations(familyId) { repository.geofenceEvents(familyId) }
    var showEditor by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<ZoneEntry?>(null) }
    var deleting by remember { mutableStateOf<ZoneEntry?>(null) }
    var deletingBusy by remember { mutableStateOf(false) }
    var deleteFailed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val timestampFormat = remember { locationTimeFormat(DateFormat.MEDIUM) }
    val entries = remember(zones.snapshot) {
        zones.snapshot?.documents?.mapNotNull { document ->
            document.toObject(SafeZone::class.java)?.let { ZoneEntry(document.id, it) }
        }
    }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item {
            TextButton(onClick = onBack) { Text(stringResource(R.string.location_back)) }
            Text(stringResource(R.string.geofencing_title), style = MaterialTheme.typography.headlineSmall)
            TextButton(onClick = {
                editing = null
                showEditor = true
            }) { Text(stringResource(R.string.zone_add)) }
        }
        when {
            zones.failed -> item { LocationLoadError(R.string.zone_load_error, zones.retry) }
            entries == null -> item { CircularProgressIndicator() }
            entries.isEmpty() -> item { Text(stringResource(R.string.zone_empty)) }
            else -> items(entries, key = { "zone:${it.id}" }) { entry ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp)) {
                        Text(entry.name(), style = MaterialTheme.typography.titleMedium)
                        Text(stringResource(
                            R.string.zone_coordinates,
                            entry.zone.latitude.toString(),
                            entry.zone.longitude.toString()
                        ))
                        Text(stringResource(R.string.zone_radius_display, entry.zone.radiusMeters.toString()))
                        Row {
                            TextButton(onClick = {
                                editing = entry
                                showEditor = true
                            }) { Text(stringResource(R.string.zone_edit)) }
                            TextButton(onClick = {
                                deleteFailed = false
                                deleting = entry
                            }) { Text(stringResource(R.string.zone_delete)) }
                        }
                    }
                }
            }
        }

        item {
            Text(stringResource(R.string.geofence_alerts), style = MaterialTheme.typography.titleLarge)
            Text(stringResource(R.string.geofence_sampling), style = MaterialTheme.typography.bodySmall)
        }
        val events = alerts.snapshot?.documents
        when {
            alerts.failed -> item { LocationLoadError(R.string.geofence_alerts_error, alerts.retry) }
            events == null -> item { CircularProgressIndicator() }
            events.isEmpty() -> item { Text(stringResource(R.string.geofence_alerts_empty)) }
            else -> items(events, key = { "event:${it.id}" }) { event ->
                val name = event.getString("zoneName")
                val timestamp = event.getTimestamp("timestamp")
                val message = when (event.getString("transition")) {
                    "entered" -> R.string.geofence_entered
                    "exited" -> R.string.geofence_exited
                    else -> null
                }
                if (name != null && timestamp != null && message != null) {
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp)) {
                            Text(stringResource(message, name), style = MaterialTheme.typography.titleMedium)
                            Text(timestampFormat.format(timestamp.toDate()))
                        }
                    }
                }
            }
        }
    }

    if (showEditor) {
        ZoneEditor(familyId, repository, editing, onClose = { showEditor = false })
    }
    deleting?.let { entry ->
        AlertDialog(
            onDismissRequest = { if (!deletingBusy) deleting = null },
            title = { Text(stringResource(R.string.zone_delete)) },
            text = {
                Column {
                    Text(stringResource(R.string.zone_delete_confirmation, entry.name()))
                    if (deleteFailed) {
                        Text(stringResource(R.string.zone_delete_error), color = MaterialTheme.colorScheme.error)
                    }
                }
            },
            confirmButton = {
                TextButton(enabled = !deletingBusy, onClick = {
                    deletingBusy = true
                    deleteFailed = false
                    scope.launch {
                        try {
                            repository.deleteZone(familyId, entry.id)
                            deleting = null
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            deleteFailed = true
                        } finally {
                            deletingBusy = false
                        }
                    }
                }) { Text(stringResource(R.string.zone_delete)) }
            },
            dismissButton = {
                TextButton(enabled = !deletingBusy, onClick = { deleting = null }) {
                    Text(stringResource(R.string.zone_cancel))
                }
            }
        )
    }
}

@Composable
private fun ZoneEditor(
    familyId: String,
    repository: LocationRepository,
    entry: ZoneEntry?,
    onClose: () -> Unit
) {
    val initialName = entry?.name().orEmpty()
    var name by rememberSaveable { mutableStateOf(initialName) }
    var latitude by rememberSaveable { mutableStateOf(entry?.zone?.latitude?.toString().orEmpty()) }
    var longitude by rememberSaveable { mutableStateOf(entry?.zone?.longitude?.toString().orEmpty()) }
    var radius by rememberSaveable { mutableStateOf(entry?.zone?.radiusMeters?.toString() ?: "200") }
    var issue by remember { mutableStateOf<Int?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    AlertDialog(
        onDismissRequest = { if (!busy) onClose() },
        title = { Text(stringResource(if (entry == null) R.string.zone_add else R.string.zone_edit)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(enabled = !busy, onClick = {
                    busy = true
                    issue = null
                    scope.launch {
                        try {
                            val point = repository.getLatestLocation(familyId)
                            if (point == null) {
                                issue = R.string.zone_latest_empty
                            } else {
                                latitude = point.lat.toString()
                                longitude = point.lng.toString()
                            }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            issue = R.string.zone_latest_error
                        } finally {
                            busy = false
                        }
                    }
                }) { Text(stringResource(R.string.zone_use_latest)) }
                ZoneField(name, { name = it }, R.string.zone_name, !busy)
                ZoneField(latitude, { latitude = it }, R.string.zone_latitude, !busy)
                ZoneField(longitude, { longitude = it }, R.string.zone_longitude, !busy)
                ZoneField(radius, { radius = it }, R.string.zone_radius, !busy)
                issue?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.error) }
                if (busy) CircularProgressIndicator()
            }
        },
        confirmButton = {
            TextButton(enabled = !busy, onClick = {
                val label = name.trim()
                val lat = latitude.trim().toDoubleOrNull()
                val lng = longitude.trim().toDoubleOrNull()
                val meters = radius.trim().toDoubleOrNull()
                if (label.length !in 1..80 || lat == null || lat !in -90.0..90.0 ||
                    lng == null || lng !in -180.0..180.0 || meters == null || meters !in 50.0..10000.0
                ) {
                    issue = R.string.zone_invalid
                } else {
                    busy = true
                    issue = null
                    scope.launch {
                        try {
                            repository.saveZone(
                                familyId,
                                entry?.id,
                                SafeZone(
                                    latitude = lat,
                                    longitude = lng,
                                    radiusMeters = meters,
                                    enabled = entry?.zone?.enabled ?: true,
                                    name = label
                                )
                            )
                            onClose()
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            issue = R.string.zone_save_error
                        } finally {
                            busy = false
                        }
                    }
                }
            }) { Text(stringResource(R.string.zone_save)) }
        },
        dismissButton = {
            TextButton(enabled = !busy, onClick = onClose) { Text(stringResource(R.string.zone_cancel)) }
        }
    )
}

@Composable
private fun ZoneField(value: String, onChange: (String) -> Unit, label: Int, enabled: Boolean) {
    OutlinedTextField(
        value, onChange,
        modifier = Modifier.fillMaxWidth(),
        enabled = enabled,
        label = { Text(stringResource(label)) },
        singleLine = true
    )
}

private data class ZoneEntry(val id: String, val zone: SafeZone) {
    @Composable
    fun name(): String = zone.name ?: stringResource(R.string.zone_home)
}

private data class LocationObservation(val snapshot: QuerySnapshot?, val failed: Boolean, val retry: () -> Unit)

@Composable
private fun observeLocations(familyId: String, query: () -> Query): LocationObservation {
    var attempt by remember(familyId) { mutableIntStateOf(0) }
    var snapshot by remember(familyId, attempt) { mutableStateOf<QuerySnapshot?>(null) }
    var failed by remember(familyId, attempt) { mutableStateOf(false) }

    DisposableEffect(familyId, attempt) {
        val listener = try {
            query().addSnapshotListener { result, error ->
                snapshot = result
                failed = error != null
            }
        } catch (_: IllegalStateException) {
            failed = true
            null
        }
        onDispose { listener?.remove() }
    }

    return LocationObservation(snapshot, failed) { attempt++ }
}
