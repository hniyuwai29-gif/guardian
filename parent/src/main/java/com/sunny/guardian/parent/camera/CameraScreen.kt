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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.Query
import com.sunny.guardian.core.firebase.CameraSnapshots
import com.sunny.guardian.core.firebase.FirebaseServices
import com.sunny.guardian.core.firebase.PairingRepository
import com.sunny.guardian.parent.R
import java.io.ByteArrayInputStream
import java.text.DateFormat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

private const val HISTORY_PAGE_SIZE = 20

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
    var pending by remember { mutableStateOf<String?>(null) }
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

    DisposableEffect(pending) {
        val photoId = pending
        val listener = photoId?.let {
            CameraSnapshots.request(familyId, it).addSnapshotListener { snapshot, error ->
                if (pending == photoId) {
                    val status = when {
                        error != null -> R.string.camera_request_failed
                        snapshot?.getString("status") == "complete" -> R.string.camera_received
                        snapshot?.getString("status") == "failed" -> R.string.camera_capture_failed
                        else -> 0
                    }
                    if (status != 0) {
                        requestStatus = status
                        pending = null
                    }
                }
            }
        }
        onDispose { listener?.remove() }
    }

    LaunchedEffect(pending) {
        if (pending != null) {
            delay(120_000)
            requestStatus = R.string.camera_expired
            pending = null
        }
    }

    fun request(facing: String) {
        sending = true
        requestStatus = 0
        scope.launch {
            try {
                val result = FirebaseServices.functions.getHttpsCallable("requestCameraSnapshot")
                    .call(mapOf("familyId" to familyId, "facing" to facing)).await()
                val photoId = (result.data as? Map<*, *>)?.get("photoId") as? String
                check(photoId != null && CameraSnapshots.photoIdPattern.matches(photoId))
                pending = photoId
                requestStatus = R.string.camera_pending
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
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val enabled = signedIn && !sending && pending == null
                Button(onClick = { request("front") }, enabled = enabled, modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.camera_front))
                }
                Button(onClick = { request("back") }, enabled = enabled, modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.camera_back))
                }
            }
            if (sending) CircularProgressIndicator()
            if (requestStatus != 0) Text(stringResource(requestStatus))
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
private fun SnapshotPhoto(familyId: String, photo: DocumentSnapshot) {
    var image by remember(photo.id) { mutableStateOf<Bitmap?>(null) }
    var failed by remember(photo.id) { mutableStateOf(false) }
    var retry by remember(photo.id) { mutableIntStateOf(0) }
    LaunchedEffect(photo.id, retry) {
        try {
            val bytes = CameraSnapshots.image(familyId, photo.id).getBytes(CameraSnapshots.MAX_BYTES).await()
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
