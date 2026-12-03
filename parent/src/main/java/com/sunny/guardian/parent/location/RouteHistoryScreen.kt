package com.sunny.guardian.parent.location

import android.app.DatePickerDialog
import android.content.ActivityNotFoundException
import android.content.DialogInterface
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.sunny.guardian.core.models.LocationPoint
import com.sunny.guardian.parent.R
import kotlinx.coroutines.CancellationException
import java.text.DateFormat
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

@Composable
internal fun RouteHistoryScreen(familyId: String, onBack: () -> Unit) {
    val context = LocalContext.current
    val repository = remember { LocationRepository() }
    val timeZone = ZoneId.systemDefault()
    var epochDay by rememberSaveable(familyId) { mutableLongStateOf(LocalDate.now(timeZone).toEpochDay()) }
    val day = LocalDate.ofEpochDay(epochDay)
    var attempt by remember { mutableIntStateOf(0) }
    var points by remember(familyId, day, timeZone, attempt) { mutableStateOf<List<LocationPoint>?>(null) }
    var failed by remember(familyId, day, timeZone, attempt) { mutableStateOf(false) }
    val dayFormat = remember {
        DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(Locale.forLanguageTag("my"))
    }
    val timeFormat = remember(timeZone) { locationTimeFormat(DateFormat.SHORT) }

    LaunchedEffect(familyId, day, timeZone, attempt) {
        try {
            points = repository.getLocationsForDay(familyId, day, timeZone)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            failed = true
        }
    }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item {
            TextButton(onClick = onBack) { Text(stringResource(R.string.location_back)) }
            Text(stringResource(R.string.route_history_title), style = MaterialTheme.typography.headlineSmall)
            Button(onClick = {
                DatePickerDialog(context, { _, year, month, date ->
                    val selected = LocalDate.of(year, month + 1, date).toEpochDay()
                    if (selected == epochDay) attempt++
                    epochDay = selected
                }, day.year, day.monthValue - 1, day.dayOfMonth).apply {
                    show()
                    getButton(DialogInterface.BUTTON_POSITIVE).setText(R.string.route_history_apply_day)
                    getButton(DialogInterface.BUTTON_NEGATIVE).setText(R.string.zone_cancel)
                }
            }) {
                Text(stringResource(R.string.route_history_pick_day, dayFormat.format(day)))
            }
        }
        val entries = points
        if (!entries.isNullOrEmpty()) {
            item {
                // The day query returns points in descending timestamp order.
                val first = entries.last().timestamp
                val last = entries.first().timestamp
                Text(stringResource(R.string.route_history_count, entries.size))
                if (first != null && last != null) {
                    Text(stringResource(R.string.route_history_range,
                        timeFormat.format(first.toDate()), timeFormat.format(last.toDate())))
                }
            }
        }
        when {
            failed -> item { LocationLoadError(R.string.route_history_error) { attempt++ } }
            entries == null -> item {
                CircularProgressIndicator()
                Text(stringResource(R.string.route_history_loading))
            }
            entries.isEmpty() -> item { Text(stringResource(R.string.route_history_empty)) }
            else -> items(entries) { point ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        point.timestamp?.let {
                            Text(timeFormat.format(it.toDate()), style = MaterialTheme.typography.titleMedium)
                        }
                        Text(stringResource(R.string.zone_coordinates, point.lat.toString(), point.lng.toString()))
                        point.accuracyMeters?.let { accuracy ->
                            Text(stringResource(R.string.route_history_accuracy, accuracy.toInt().toString()))
                        }
                        TextButton(onClick = {
                            val mapsIntent = Intent(
                                Intent.ACTION_VIEW,
                                Uri.parse("https://www.google.com/maps?q=${point.lat},${point.lng}")
                            )
                            try {
                                context.startActivity(mapsIntent)
                            } catch (_: ActivityNotFoundException) {
                                try {
                                    context.startActivity(
                                        Intent(Intent.ACTION_VIEW, Uri.parse("geo:${point.lat},${point.lng}"))
                                    )
                                } catch (_: ActivityNotFoundException) {
                                    // No maps app available; coordinates stay visible above.
                                }
                            }
                        }) {
                            Text(stringResource(R.string.route_history_open_maps))
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun LocationLoadError(message: Int, onRetry: () -> Unit) {
    Text(stringResource(message), color = MaterialTheme.colorScheme.error)
    TextButton(onClick = onRetry) { Text(stringResource(R.string.alerts_retry)) }
}

internal fun locationTimeFormat(dateStyle: Int): DateFormat =
    DateFormat.getDateTimeInstance(dateStyle, DateFormat.SHORT, Locale.forLanguageTag("my"))
