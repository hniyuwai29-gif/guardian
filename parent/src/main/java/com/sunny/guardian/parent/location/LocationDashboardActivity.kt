package com.sunny.guardian.parent.location

import android.location.Location
import android.os.Bundle

import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding

import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed

import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text

import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable

import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp

import com.sunny.guardian.core.models.LocationPoint
import com.sunny.guardian.core.models.SafeZone
import com.sunny.guardian.parent.FamilyPreferences
import com.sunny.guardian.parent.R

import kotlinx.coroutines.launch

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class LocationDashboardActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val familyId = FamilyPreferences.getFamilyId(this)

        setContent {

            MaterialTheme {

                if (familyId.isNullOrBlank()) {

                    Surface(
                        modifier = Modifier.fillMaxSize()
                    ) {

                        Column(
                            modifier = Modifier.padding(24.dp)
                        ) {

                            Text(
                                text = "Guardian Location",
                                style = MaterialTheme.typography.headlineMedium
                            )

                            Text(
                                text = "Pair the child phone before viewing location."
                            )
                        }
                    }

                } else {

                    var page by rememberSaveable { mutableStateOf(LocationPage.Overview) }
                    val back = { page = LocationPage.Overview }
                    BackHandler(page != LocationPage.Overview, onBack = back)
                    Surface(Modifier.fillMaxSize().systemBarsPadding()) {
                        when (page) {
                            LocationPage.Overview -> LocationDashboardScreen(
                                familyId,
                                onGeofencing = { page = LocationPage.Geofencing },
                                onRouteHistory = { page = LocationPage.RouteHistory }
                            )
                            LocationPage.Geofencing -> GeofencingScreen(familyId, back)
                            LocationPage.RouteHistory -> RouteHistoryScreen(familyId, back)
                        }
                    }
                }
            }
        }
    }
}

private enum class LocationPage { Overview, Geofencing, RouteHistory }

@Composable
private fun LocationDashboardScreen(
    familyId: String,
    onGeofencing: () -> Unit,
    onRouteHistory: () -> Unit
) {

    val repository = remember {
        LocationRepository()
    }

    val scope = rememberCoroutineScope()

    var latestLocation by remember {
        mutableStateOf<LocationPoint?>(null)
    }

    var history by remember {
        mutableStateOf<List<LocationPoint>>(emptyList())
    }

    var safeZone by remember {
        mutableStateOf<SafeZone?>(null)
    }

    var loading by remember {
        mutableStateOf(true)
    }

    var errorMessage by remember {
        mutableStateOf<String?>(null)
    }

    /**
     * Load the latest location, history and safe zone.
     */
    fun refresh() {

        scope.launch {

            loading = true
            errorMessage = null

            try {

                latestLocation =
                    repository.getLatestLocation(familyId)

                history =
                    repository.getRecentLocations(familyId)

                safeZone =
                    repository.getSafeZone(familyId)

            } catch (exception: Exception) {

                errorMessage =
                    "တည်နေရာ အချက်အလက် ရယူ၍ မရပါ။"

            } finally {

                loading = false
            }
        }
    }

    LaunchedEffect(familyId) {
        refresh()
    }

    /**
     * Calculate distance from latest location
     * to the configured safe zone center.
     */
    val distanceFromHome = remember(
        latestLocation,
        safeZone
    ) {

        val point = latestLocation
        val zone = safeZone

        if (
            point != null &&
            zone != null &&
            zone.enabled
        ) {

            val result = FloatArray(1)

            Location.distanceBetween(
                point.lat,
                point.lng,
                zone.latitude,
                zone.longitude,
                result
            )

            result[0].toDouble()

        } else {
            null
        }
    }

    val isInsideSafeZone = remember(
        distanceFromHome,
        safeZone
    ) {

        val zone = safeZone
        distanceFromHome != null &&
            zone != null &&
            distanceFromHome <= zone.radiusMeters
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background
    ) {

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(20.dp),

            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {

            item {

                Text(
                    text = "Guardian Parent",
                    style = MaterialTheme.typography.headlineMedium
                )

                Text(
                    text = "Child Location",
                    style = MaterialTheme.typography.titleLarge
                )

                Button(onClick = onGeofencing) {
                    Text(stringResource(R.string.geofencing_title))
                }
                Button(onClick = onRouteHistory) {
                    Text(stringResource(R.string.route_history_title))
                }

                Button(
                    onClick = { refresh() },
                    enabled = !loading
                ) {
                    Text("Refresh Location")
                }
            }

            item {

                if (loading) {

                    CircularProgressIndicator()

                } else if (errorMessage != null) {

                    Text(
                        text = errorMessage.orEmpty(),
                        color = MaterialTheme.colorScheme.error
                    )

                } else if (latestLocation == null) {

                    Text(
                        text = "No location has been uploaded yet."
                    )

                } else {

                    Card(
                        modifier = Modifier.fillMaxWidth()
                    ) {

                        Column(
                            modifier = Modifier.padding(16.dp)
                        ) {

                            Text(
                                text = "Latest reported location",
                                style = MaterialTheme.typography.titleLarge
                            )

                            Spacer(
                                modifier = Modifier.height(12.dp)
                            )

                            Text(
                                text = "Latitude: ${latestLocation!!.lat}"
                            )

                            Text(
                                text = "Longitude: ${latestLocation!!.lng}"
                            )

                            Text(
                                text = "Reported: ${
                                    formatTimestamp(
                                        latestLocation!!.timestamp?.toDate()
                                    )
                                }"
                            )

                            Spacer(
                                modifier = Modifier.height(8.dp)
                            )

                            Text(
                                text = "This is the latest uploaded location, not necessarily the phone's current position.",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                }
            }

            item {

                Card(
                    modifier = Modifier.fillMaxWidth()
                ) {

                    Column(
                        modifier = Modifier.padding(16.dp)
                    ) {

                        Text(
                            text = "Home Safe Zone",
                            style = MaterialTheme.typography.titleLarge
                        )

                        Spacer(
                            modifier = Modifier.height(12.dp)
                        )

                        if (safeZone == null) {

                            Text(
                                text = "No home Safe Zone configured."
                            )

                        } else {

                            Text(
                                text = "Radius: ${safeZone!!.radiusMeters.toInt()} meters"
                            )

                            Text(
                                text = "Home latitude: ${safeZone!!.latitude}"
                            )

                            Text(
                                text = "Home longitude: ${safeZone!!.longitude}"
                            )

                            Spacer(
                                modifier = Modifier.height(12.dp)
                            )

                            when {

                                latestLocation == null -> {

                                    Text(
                                        text = "Waiting for the child's first location."
                                    )
                                }

                                distanceFromHome == null -> {

                                    Text(
                                        text = "လုံခြုံရေး နယ်မြေ အခြေအနေကို မသိရသေးပါ။"
                                    )
                                }

                                isInsideSafeZone -> {

                                    Text(
                                        text = "Inside Safe Zone",
                                        color = MaterialTheme.colorScheme.primary,
                                        style = MaterialTheme.typography.titleMedium
                                    )
                                }

                                else -> {

                                    Text(
                                        text = "Outside Safe Zone",
                                        color = MaterialTheme.colorScheme.error,
                                        style = MaterialTheme.typography.titleMedium
                                    )
                                }
                            }

                            distanceFromHome?.let {

                                Text(
                                    text = "Distance from home: ${
                                        it.toInt()
                                    } meters"
                                )
                            }

                            Text(
                                text = "Status is calculated using the latest uploaded location and may be outdated.",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                }
            }

            item {

                Text(
                    text = "Recent Location History",
                    style = MaterialTheme.typography.titleLarge
                )
            }

            itemsIndexed(history) { index, point ->

                val distanceFromPrevious = if (
                    index < history.lastIndex
                ) {

                    val previous = history[index + 1]

                    val result = FloatArray(1)

                    Location.distanceBetween(
                        point.lat,
                        point.lng,
                        previous.lat,
                        previous.lng,
                        result
                    )

                    result[0].toDouble()

                } else {
                    null
                }

                Card(
                    modifier = Modifier.fillMaxWidth()
                ) {

                    Column(
                        modifier = Modifier.padding(16.dp)
                    ) {

                        Text(
                            text = "Location ${index + 1}",
                            style = MaterialTheme.typography.titleMedium
                        )

                        Text("Latitude: ${point.lat}")
                        Text("Longitude: ${point.lng}")

                        Text(
                            text = formatTimestamp(
                                point.timestamp?.toDate()
                            )
                        )

                        distanceFromPrevious?.let {

                            Text(
                                text = "Distance from previous report: ${it.toInt()} meters"
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun formatTimestamp(date: Date?): String {

    if (date == null) {
        return "Time unavailable"
    }

    return SimpleDateFormat(
        "yyyy-MM-dd HH:mm:ss",
        Locale.getDefault()
    ).format(date)
}
