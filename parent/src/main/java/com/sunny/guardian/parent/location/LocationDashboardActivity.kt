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
                                text = "တည်နေရာ",
                                style = MaterialTheme.typography.headlineMedium
                            )

                            Text(
                                text = "တည်နေရာကြည့်ရန် ကလေးဖုန်းကို ချိတ်ဆက်ပါ။"
                            )
                        }
                    }

                } else {

                    LocationHome(familyId)
                }
            }
        }
    }
}

@Composable
internal fun LocationHome(familyId: String) {
    var page by rememberSaveable { mutableStateOf(LocationPage.Overview) }
    val back = { page = LocationPage.Overview }
    BackHandler(page != LocationPage.Overview, onBack = back)
    Surface(Modifier.fillMaxSize()) {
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

    var drivingAlerts by remember {
        mutableStateOf<List<DrivingAlert>?>(null)
    }

    var drivingFailed by remember {
        mutableStateOf(false)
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

                try {
                    drivingAlerts = repository.getDrivingAlerts(familyId)
                    drivingFailed = false
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    drivingFailed = true
                }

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
                    text = "မိသားစု တည်နေရာ",
                    style = MaterialTheme.typography.headlineMedium
                )

                Text(
                    text = "ကလေးဖုန်း တည်နေရာ",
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
                    Text("တည်နေရာ ပြန်လည်ရယူရန်")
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
                        text = "တည်နေရာ မှတ်တမ်း မရရှိသေးပါ"
                    )

                } else {

                    Card(
                        modifier = Modifier.fillMaxWidth()
                    ) {

                        Column(
                            modifier = Modifier.padding(16.dp)
                        ) {

                            Text(
                                text = "နောက်ဆုံးရရှိသော တည်နေရာ",
                                style = MaterialTheme.typography.titleLarge
                            )

                            Spacer(
                                modifier = Modifier.height(12.dp)
                            )

                            Text(
                                text = "လတ္တီကျု · ${latestLocation!!.lat}"
                            )

                            Text(
                                text = "လောင်ဂျီကျု · ${latestLocation!!.lng}"
                            )

                            Text(
                                text = "ပို့ခဲ့သည့်အချိန် · ${
                                    formatTimestamp(
                                        latestLocation!!.timestamp?.toDate()
                                    )
                                }"
                            )

                            latestLocation!!.speedMps?.let { speed ->
                                Text(
                                    text = "အမြန်နှုန်း · ${(speed * 3.6).toInt()} km/h"
                                )
                            }

                            Spacer(
                                modifier = Modifier.height(8.dp)
                            )

                            Text(
                                text = "ဖုန်းက နောက်ဆုံး မျှဝေခဲ့သည့် တည်နေရာ ဖြစ်သည်။",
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
                            text = "အိမ် လုံခြုံရေးနယ်မြေ",
                            style = MaterialTheme.typography.titleLarge
                        )

                        Spacer(
                            modifier = Modifier.height(12.dp)
                        )

                        if (safeZone == null) {

                            Text(
                                text = "အိမ် လုံခြုံရေးနယ်မြေ မသတ်မှတ်ရသေးပါ"
                            )

                        } else {

                            Text(
                                text = "အချင်းဝက် · ${safeZone!!.radiusMeters.toInt()} မီတာ"
                            )

                            Text(
                                text = "အိမ် လတ္တီကျု · ${safeZone!!.latitude}"
                            )

                            Text(
                                text = "အိမ် လောင်ဂျီကျု · ${safeZone!!.longitude}"
                            )

                            Spacer(
                                modifier = Modifier.height(12.dp)
                            )

                            when {

                                latestLocation == null -> {

                                    Text(
                                        text = "ကလေးဖုန်း၏ ပထမဆုံး တည်နေရာကို စောင့်နေသည်"
                                    )
                                }

                                distanceFromHome == null -> {

                                    Text(
                                        text = "လုံခြုံရေး နယ်မြေ အခြေအနေကို မသိရသေးပါ။"
                                    )
                                }

                                isInsideSafeZone -> {

                                    Text(
                                        text = "လုံခြုံရေးနယ်မြေ အတွင်း",
                                        color = MaterialTheme.colorScheme.primary,
                                        style = MaterialTheme.typography.titleMedium
                                    )
                                }

                                else -> {

                                    Text(
                                        text = "လုံခြုံရေးနယ်မြေ အပြင်",
                                        color = MaterialTheme.colorScheme.error,
                                        style = MaterialTheme.typography.titleMedium
                                    )
                                }
                            }

                            distanceFromHome?.let {

                                Text(
                                    text = "အိမ်မှ အကွာအဝေး · ${
                                        it.toInt()
                                    } မီတာ"
                                )
                            }

                            Text(
                                text = "နောက်ဆုံး မျှဝေထားသည့် တည်နေရာအရ ဖော်ပြထားသည်။",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                }
            }

            item {

                Text(
                    text = "ယာဉ်မောင်းနှင်မှု သတိပေးချက်များ",
                    style = MaterialTheme.typography.titleLarge
                )

                Text(
                    text = "အမြန်နှုန်း ၂၉ km/h ခန့်ထက် မြင့်မားစွာ ဆက်တိုက် ရွေ့လျားနေသည်ကို တွေ့ပါက သတိပေးချက် ပေါ်ပါမည် (မိနစ် ၃၀ လျှင် အများဆုံး တစ်ကြိမ်)။",
                    style = MaterialTheme.typography.bodySmall
                )

                when {
                    drivingFailed -> Text(
                        text = "ယာဉ်မောင်းနှင်မှု သတိပေးချက်များ ရယူ၍ မရပါ။",
                        color = MaterialTheme.colorScheme.error
                    )
                    drivingAlerts == null -> Text("ရယူနေသည်…")
                    drivingAlerts!!.isEmpty() -> Text("ယာဉ်မောင်းနှင်မှု သတိပေးချက် မရှိသေးပါ။")
                }
            }

            itemsIndexed(drivingAlerts.orEmpty()) { _, alert ->

                Card(
                    modifier = Modifier.fillMaxWidth()
                ) {

                    Column(
                        modifier = Modifier.padding(16.dp)
                    ) {

                        Text(
                            text = "အမြန်နှုန်း · ${(alert.speedMps * 3.6).toInt()} km/h",
                            style = MaterialTheme.typography.titleMedium
                        )

                        Text(formatTimestamp(alert.timestamp))
                        Text("လတ္တီကျု · ${alert.lat}")
                        Text("လောင်ဂျီကျု · ${alert.lng}")
                    }
                }
            }

            item {

                Text(
                    text = "မကြာသေးမီက တည်နေရာများ",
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
                            text = "တည်နေရာ ${index + 1}",
                            style = MaterialTheme.typography.titleMedium
                        )

                        Text("လတ္တီကျု · ${point.lat}")
                        Text("လောင်ဂျီကျု · ${point.lng}")

                        Text(
                            text = formatTimestamp(
                                point.timestamp?.toDate()
                            )
                        )

                        point.speedMps?.let { speed ->
                            Text("အမြန်နှုန်း · ${(speed * 3.6).toInt()} km/h")
                        }

                        distanceFromPrevious?.let {

                            Text(
                                text = "ယခင် တည်နေရာမှ အကွာအဝေး · ${it.toInt()} မီတာ"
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
        return "အချိန် မရရှိပါ"
    }

    return SimpleDateFormat(
        "yyyy-MM-dd HH:mm:ss",
        Locale.getDefault()
    ).format(date)
}
