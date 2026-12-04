package com.sunny.guardian.parent.camera

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.MetadataChanges
import com.google.firebase.firestore.Query
import com.sunny.guardian.core.firebase.CameraLiveSessions
import com.sunny.guardian.core.firebase.CameraSnapshots
import com.sunny.guardian.parent.commands.sendSessionCommand
import com.sunny.guardian.parent.commands.sessionCommandStatus
import com.sunny.guardian.core.firebase.PairingRepository
import com.sunny.guardian.parent.R
import com.sunny.guardian.core.media.MediaStorage
import java.io.ByteArrayInputStream
import java.text.DateFormat
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val HISTORY_PAGE_SIZE = 20

private data class LiveCameraState(
    val sessionId: String,
    val live: Boolean,
    val latest: Long,
    val facing: String,
    val frameTier: String,
    val torchRequested: Boolean,
    val torchState: String
)

@Composable
internal fun CameraScreen(familyId: String) {
    val scope = rememberCoroutineScope()
    var signedIn by remember { mutableStateOf(false) }
    var history by remember { mutableStateOf<List<DocumentSnapshot>>(emptyList()) }
    var historyLoading by remember { mutableStateOf(true) }
    var historyError by remember { mutableStateOf(false) }
    var limit by remember { mutableIntStateOf(HISTORY_PAGE_SIZE) }
    var retry by remember { mutableIntStateOf(0) }
    var sending by remember { mutableStateOf(false) }
    var pending by rememberSaveable(familyId) { mutableStateOf<String?>(null) }
    var requestStatus by remember { mutableIntStateOf(0) }

    LaunchedEffect(retry) {
        try {
            PairingRepository().ensureAnonymousSignIn()
            signedIn = true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            historyLoading = false
            historyError = true
        }
    }

    DisposableEffect(signedIn, limit, retry) {
        val listener = if (signedIn) {
            CameraSnapshots.history(familyId)
                .orderBy("takenAt", Query.Direction.DESCENDING)
                .limit(limit.toLong() + 1)
                .addSnapshotListener { snapshots, error ->
                    historyLoading = false
                    historyError = error != null
                    if (snapshots != null) history = snapshots.documents
                }
        } else null
        onDispose { listener?.remove() }
    }

    val commandStatus = sessionCommandStatus(familyId, pending)

    fun request(facing: String) {
        sending = true
        requestStatus = 0
        scope.launch {
            try {
                pending = sendSessionCommand(familyId, "camera_snapshot", mapOf("facing" to facing))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                requestStatus = R.string.camera_request_failed
            } finally {
                sending = false
            }
        }
    }

    LazyColumn(
        Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            LiveCameraSection(familyId, signedIn)
        }
        item {
            Text(stringResource(R.string.camera_snapshot_title), style = MaterialTheme.typography.titleMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val enabled = signedIn && !sending &&
                    (pending == null || commandStatus != R.string.session_command_pending)
                Button(onClick = { request("front") }, enabled = enabled, modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.camera_front))
                }
                Button(onClick = { request("back") }, enabled = enabled, modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.camera_back))
                }
            }
            if (sending) CircularProgressIndicator()
            if (requestStatus != 0) Text(stringResource(requestStatus))
            else if (pending != null) Text(stringResource(commandStatus))
        }
        when {
            historyError -> item {
                Text(stringResource(R.string.camera_history_error))
                TextButton(onClick = {
                    historyLoading = true
                    historyError = false
                    retry++
                }) { Text(stringResource(R.string.camera_retry)) }
            }
            historyLoading -> item { CircularProgressIndicator() }
            history.isEmpty() -> item { Text(stringResource(R.string.camera_empty)) }
        }
        history.firstOrNull()?.let { latest ->
            item(key = latest.id) {
                Text(stringResource(R.string.camera_latest), style = MaterialTheme.typography.titleMedium)
                SnapshotPhoto(familyId, latest)
            }
        }
        if (history.size > 1) {
            item { Text(stringResource(R.string.camera_history), style = MaterialTheme.typography.titleMedium) }
            items(history.take(limit).drop(1), key = { it.id }) { SnapshotPhoto(familyId, it) }
        }
        if (history.size > limit) {
            item {
                TextButton(onClick = { limit += HISTORY_PAGE_SIZE }) {
                    Text(stringResource(R.string.camera_more))
                }
            }
        }
    }
}

@Composable
private fun LiveCameraSection(familyId: String, signedIn: Boolean) {
    val scope = rememberCoroutineScope()
    var live by remember { mutableStateOf<LiveCameraState?>(null) }
    var serverReady by remember { mutableStateOf(false) }
    var facing by rememberSaveable { mutableStateOf("back") }
    var tier by rememberSaveable { mutableStateOf("medium") }
    var busy by remember { mutableStateOf(false) }
    var liveCommandId by rememberSaveable(familyId) { mutableStateOf<String?>(null) }
    var torchCommandId by rememberSaveable(familyId) { mutableStateOf<String?>(null) }
    val liveCommandStatus = sessionCommandStatus(familyId, liveCommandId)
    val torchCommandStatus = sessionCommandStatus(familyId, torchCommandId)
    var sendError by remember { mutableStateOf(false) }

    DisposableEffect(signedIn, familyId) {
        val registration = if (signedIn) {
            CameraLiveSessions.current(familyId)
                .addSnapshotListener(MetadataChanges.INCLUDE) { snapshot, error ->
                    if (error != null || snapshot == null) {
                        serverReady = false
                        return@addSnapshotListener
                    }
                    serverReady = !snapshot.metadata.isFromCache
                    if (!serverReady) return@addSnapshotListener
                    val id = snapshot.getString("sessionId")
                    val phase = snapshot.getString("phase")
                    live = if (id != null && CameraLiveSessions.sessionIdPattern.matches(id) &&
                        phase in listOf("requested", "live")
                    ) {
                        LiveCameraState(
                            sessionId = id,
                            live = phase == "live",
                            latest = snapshot.getLong("latest") ?: -1,
                            facing = snapshot.getString("facing") ?: "back",
                            frameTier = snapshot.getString("frameTier") ?: "medium",
                            torchRequested = snapshot.getBoolean("torchRequested") == true,
                            torchState = snapshot.getString("torchState") ?: "off"
                        )
                    } else {
                        null
                    }
                }
        } else null
        onDispose { registration?.remove() }
    }

    val current = live
    val liveId = current?.takeIf { it.live && serverReady }?.sessionId
    var frame by remember(liveId) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(liveId, current?.latest) {
        val sequence = current?.latest ?: -1
        if (liveId == null || sequence < 0) return@LaunchedEffect
        try {
            val bytes = MediaStorage.getBytes(
                CameraLiveSessions.frame(familyId, liveId, sequence), CameraLiveSessions.MAX_FRAME_BYTES
            )
            frame = withContext(Dispatchers.Default) { decodeSnapshot(bytes) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Keep the previous frame; the next sequence retries.
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.camera_live_title), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(when {
            sendError -> R.string.camera_live_error
            !signedIn || !serverReady -> R.string.screen_connecting
            current == null -> R.string.camera_live_idle
            !current.live -> R.string.camera_live_waiting
            else -> R.string.camera_live_active
        }))
        if (liveCommandId != null) Text(stringResource(liveCommandStatus))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(facing == "front", { facing = "front" }, { Text(stringResource(R.string.camera_front)) }, enabled = current == null)
            FilterChip(facing == "back", { facing = "back" }, { Text(stringResource(R.string.camera_back)) }, enabled = current == null)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(tier == "low", { tier = "low" }, { Text(stringResource(R.string.camera_tier_low)) }, enabled = current == null)
            FilterChip(tier == "medium", { tier = "medium" }, { Text(stringResource(R.string.camera_tier_medium)) }, enabled = current == null)
            FilterChip(tier == "high", { tier = "high" }, { Text(stringResource(R.string.camera_tier_high)) }, enabled = current == null)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                enabled = signedIn && !busy && (serverReady || current != null),
                onClick = {
                    busy = true
                    sendError = false
                    scope.launch {
                        try {
                            liveCommandId = if (current == null) {
                                sendSessionCommand(familyId, "camera_live_start", mapOf(
                                    "sessionId" to UUID.randomUUID().toString().replace("-", ""),
                                    "facing" to facing,
                                    "frameTier" to tier
                                ))
                            } else {
                                sendSessionCommand(familyId, "camera_live_stop", mapOf("sessionId" to current.sessionId))
                            }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            sendError = true
                        } finally {
                            busy = false
                        }
                    }
                }
            ) {
                Text(stringResource(if (current == null) R.string.camera_live_start else R.string.camera_live_stop))
            }
            val torchOn = current?.torchState == "on" || current?.torchRequested == true
            Button(
                enabled = current?.live == true && current.facing == "back" && !busy,
                onClick = {
                    val sessionId = current?.sessionId ?: return@Button
                    busy = true
                    scope.launch {
                        try {
                            torchCommandId = sendSessionCommand(familyId, "camera_torch", mapOf(
                                "sessionId" to sessionId,
                                "torch" to if (torchOn) "off" else "on"
                            ))
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            sendError = true
                        } finally {
                            busy = false
                        }
                    }
                }
            ) {
                Text(stringResource(if (torchOn) R.string.camera_torch_off else R.string.camera_torch_on))
            }
        }
        if (current != null && current.facing == "back") {
            Text(stringResource(when (current.torchState) {
                "on" -> R.string.camera_torch_state_on
                "unavailable" -> R.string.camera_torch_unavailable
                else -> R.string.camera_torch_state_off
            }))
            if (torchCommandId != null) Text(stringResource(torchCommandStatus))
        }
        frame?.let {
            Image(
                it.asImageBitmap(),
                contentDescription = stringResource(R.string.camera_live_frame),
                modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp)
            )
        }
    }
}

@Composable
private fun SnapshotPhoto(familyId: String, photo: DocumentSnapshot) {
    var image by remember(photo.id) { mutableStateOf<Bitmap?>(null) }
    var failed by remember(photo.id) { mutableStateOf(false) }
    var retry by remember(photo.id) { mutableIntStateOf(0) }
    LaunchedEffect(photo.id, retry) {
        try {
            val bytes = MediaStorage.getBytes(CameraSnapshots.image(familyId, photo.id), CameraSnapshots.MAX_BYTES)
            image = withContext(Dispatchers.Default) { decodeSnapshot(bytes) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            failed = true
        }
    }

    val facing = if (photo.getString("facing") == "front") R.string.camera_front else R.string.camera_back
    Column {
        val description = stringResource(facing)
        Text(description)
        photo.getTimestamp("takenAt")?.let {
            Text(DateFormat.getDateTimeInstance().format(it.toDate()))
        }
        val bitmap = image
        when {
            bitmap != null -> Image(
                bitmap.asImageBitmap(),
                contentDescription = description,
                modifier = Modifier.fillMaxWidth().heightIn(max = 300.dp)
            )
            failed -> {
                Text(stringResource(R.string.camera_image_error))
                TextButton(onClick = {
                    failed = false
                    retry++
                }) { Text(stringResource(R.string.camera_retry)) }
            }
            else -> CircularProgressIndicator()
        }
    }
}

private fun decodeSnapshot(bytes: ByteArray): Bitmap {
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    var sampleSize = 1
    while (maxOf(options.outWidth, options.outHeight) / sampleSize > 1600) sampleSize *= 2
    val bitmap = requireNotNull(BitmapFactory.decodeByteArray(
        bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sampleSize }
    ))
    val exif = ExifInterface(ByteArrayInputStream(bytes))
    val matrix = Matrix().apply {
        when (exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> setScale(-1f, 1f)
            ExifInterface.ORIENTATION_ROTATE_180 -> setRotate(180f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> setScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                setRotate(90f)
                postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_90 -> setRotate(90f)
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                setRotate(270f)
                postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_270 -> setRotate(270f)
            else -> Unit
        }
    }
    return if (matrix.isIdentity) bitmap else Bitmap.createBitmap(
        bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true
    )
}
