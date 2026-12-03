package com.sunny.guardian.child.sos

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.GeoPoint
import com.sunny.guardian.child.R
import com.sunny.guardian.child.location.LocationCollector
import com.sunny.guardian.child.location.LocationPreferences
import com.sunny.guardian.core.firebase.FirebaseServices
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull

@Composable
internal fun SosButton(familyId: String) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var sending by remember(familyId) { mutableStateOf(false) }
    var message by remember(familyId) { mutableStateOf<Int?>(null) }

    var countdown by remember(familyId) { mutableStateOf(0) }
    var job by remember(familyId) { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    Column(Modifier.fillMaxWidth()) {
        Button(
            modifier = Modifier.fillMaxWidth().heightIn(min = 72.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.error,
                contentColor = MaterialTheme.colorScheme.onError
            ),
            enabled = !sending,
            onClick = {
                sending = true
                message = null
                job = scope.launch {
                    try {
                        for (second in 5 downTo 1) {
                            countdown = second
                            kotlinx.coroutines.delay(1000)
                        }
                        countdown = 0
                        message = R.string.sos_sending
                        val alert = mutableMapOf<String, Any>(
                            "type" to "sos",
                            "timestamp" to FieldValue.serverTimestamp()
                        )
                        val collector = LocationCollector(context)
                        if (collector.hasLocationPermission()) {
                            val location = LocationPreferences.latestSosLocation(context, familyId)
                                ?: withTimeoutOrNull(1_000L) {
                                    collector.getLastKnownLocation()?.let {
                                        GeoPoint(it.latitude, it.longitude)
                                    }
                                }
                            if (location != null) {
                                alert["lat"] = location.latitude
                                alert["lng"] = location.longitude
                            }
                        }
                        FirebaseServices.firestore.collection("families").document(familyId)
                            .collection("sos").add(alert).await()
                        message = R.string.sos_sent
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        message = R.string.sos_failed
                    } finally {
                        countdown = 0
                        sending = false
                    }
                }
            }
        ) {
            Text(stringResource(R.string.sos_button), style = MaterialTheme.typography.titleLarge)
        }
        if (countdown > 0) {
            Button(onClick = { job?.cancel() }, modifier = Modifier.fillMaxWidth()) { Text("ပယ်ဖျက်ရန် · $countdown စက္ကန့်") }
        }
        message?.let {
            Text(stringResource(it), Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        }
    }
}
