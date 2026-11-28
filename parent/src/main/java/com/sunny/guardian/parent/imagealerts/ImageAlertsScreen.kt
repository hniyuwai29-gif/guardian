package com.sunny.guardian.parent.imagealerts

import android.Manifest
import android.graphics.BitmapFactory
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.firebase.FirebaseApp
import com.google.firebase.firestore.MetadataChanges
import com.google.firebase.firestore.Query
import com.sunny.guardian.core.firebase.FirebaseServices
import com.sunny.guardian.parent.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date
import java.util.Locale

private data class ImageAlert(val id: String, val fileName: String, val reason: String, val takenAt: Date)

@Composable
internal fun ImageAlertsScreen(familyId: String) {
    val context = LocalContext.current
    val configured = FirebaseApp.getApps(context).isNotEmpty()
    var alerts by remember(familyId) { mutableStateOf<List<ImageAlert>?>(null) }
    var failed by remember(familyId) { mutableStateOf(false) }
    var emptyCache by remember(familyId) { mutableStateOf(false) }
    var retry by remember(familyId) { mutableStateOf(0) }
    var pushEnabled by remember { mutableStateOf(ImageAlertMessagingService.canNotify(context)) }
    var notificationPermissionDenied by rememberSaveable { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        notificationPermissionDenied = !granted
        pushEnabled = ImageAlertMessagingService.canNotify(context)
        if (pushEnabled) ImageAlertMessagingService.register(context)
    }

    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                pushEnabled = ImageAlertMessagingService.canNotify(context)
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(emptyCache, retry) {
        if (emptyCache) {
            delay(8_000)
            if (emptyCache && alerts == null) failed = true
        }
    }

    DisposableEffect(familyId, retry, configured) {
        val registration = if (configured) {
            FirebaseServices.firestore.collection("families").document(familyId)
                .collection("imageAlerts").orderBy("createdAt", Query.Direction.DESCENDING)
                .addSnapshotListener(MetadataChanges.INCLUDE) { snapshot, error ->
                    emptyCache = snapshot != null && snapshot.isEmpty && snapshot.metadata.isFromCache
                    failed = error != null || snapshot == null
                    alerts = if (failed || emptyCache) null else snapshot?.documents?.mapNotNull { document ->
                        val takenAt = document.getTimestamp("takenAt")?.toDate() ?: return@mapNotNull null
                        ImageAlert(document.id, document.getString("fileName").orEmpty(),
                            document.getString("reason").orEmpty(), takenAt)
                    }
                }
        } else null
        onDispose { registration?.remove() }
    }

    Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (configured && !pushEnabled) {
            Button(onClick = {
                if (Build.VERSION.SDK_INT >= 33 && !notificationPermissionDenied &&
                    !ImageAlertMessagingService.hasPermission(context)
                ) {
                    permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    ImageAlertMessagingService.openSettings(context)
                }
            }) {
                Text(stringResource(R.string.image_alerts_enable_notifications))
            }
        }
        val current = alerts
        when {
            !configured -> Text(stringResource(R.string.image_alerts_error))
            failed -> {
                Text(stringResource(R.string.image_alerts_error))
                Button(onClick = {
                    failed = false
                    emptyCache = false
                    retry++
                }) {
                    Text(stringResource(R.string.image_alerts_retry))
                }
            }
            current == null -> {
                CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally))
                Text(stringResource(R.string.image_alerts_loading), Modifier.align(Alignment.CenterHorizontally))
            }
            current.isEmpty() -> Text(stringResource(R.string.image_alerts_empty))
            else -> LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(current, key = { it.id }) { alert ->
                    Card(Modifier.fillMaxWidth()) {
                        Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            AlertThumbnail(familyId, alert.id, retry)
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(alert.fileName)
                                val reason = if (alert.reason == "Swimwear") {
                                    stringResource(R.string.image_alerts_swimwear)
                                } else alert.reason
                                Text(stringResource(R.string.image_alerts_reason, reason))
                                val date = DateFormat.getDateTimeInstance(
                                    DateFormat.MEDIUM, DateFormat.SHORT, Locale.forLanguageTag("my")
                                ).format(alert.takenAt)
                                Text(stringResource(R.string.image_alerts_time, date))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AlertThumbnail(familyId: String, alertId: String, retry: Int) {
    var image by remember(familyId, alertId, retry) { mutableStateOf<ImageBitmap?>(null) }
    var failed by remember(familyId, alertId, retry) { mutableStateOf(false) }
    var reload by remember(familyId, alertId) { mutableStateOf(0) }
    LaunchedEffect(familyId, alertId, retry, reload) {
        failed = false
        try {
            val bytes = FirebaseServices.storage.reference
                .child("families/$familyId/imageAlerts/$alertId/thumbnail.jpg").getBytes(128 * 1024).await()
            image = withContext(Dispatchers.Default) {
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
            }
            failed = image == null
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            failed = true
        }
    }

    Box(Modifier.size(104.dp), contentAlignment = Alignment.Center) {
        val bitmap = image
        when {
            bitmap != null -> Image(bitmap, stringResource(R.string.image_alerts_thumbnail),
                Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
            failed -> Button(onClick = { reload++ }) { Text(stringResource(R.string.image_alerts_retry)) }
            else -> CircularProgressIndicator()
        }
    }
}
