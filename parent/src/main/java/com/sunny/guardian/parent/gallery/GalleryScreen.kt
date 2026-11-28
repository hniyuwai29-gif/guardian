package com.sunny.guardian.parent.gallery

import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.os.Build
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.google.firebase.FirebaseApp
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.Source
import com.sunny.guardian.core.firebase.FirebaseServices
import com.sunny.guardian.parent.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.io.File
import java.text.DateFormat
import java.util.Date
import java.util.Locale

private data class GalleryPhoto(val id: String, val takenAt: Date)

@Composable
internal fun GalleryScreen(familyId: String) {
    val context = LocalContext.current
    var photos by remember(familyId) { mutableStateOf<List<GalleryPhoto>?>(null) }
    var failed by remember(familyId) { mutableStateOf(false) }
    var reload by remember(familyId) { mutableStateOf(0) }
    var selected by remember(familyId) { mutableStateOf<GalleryPhoto?>(null) }

    val configured = FirebaseApp.getApps(context).isNotEmpty()
    LaunchedEffect(familyId, reload, configured) {
        if (!configured) return@LaunchedEffect
        failed = false
        try {
            photos = FirebaseServices.firestore.collection("families").document(familyId)
                .collection("gallery").orderBy("takenAt", Query.Direction.DESCENDING)
                .limit(50).get(Source.SERVER).await().documents.mapNotNull { document ->
                    document.getTimestamp("takenAt")?.let { GalleryPhoto(document.id, it.toDate()) }
                }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            photos = null
            failed = true
        }
    }

    Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val currentPhotos = photos
        if (!configured) {
            Text(stringResource(R.string.gallery_unavailable))
            return
        }
        Button(onClick = {
            photos = null
            reload++
        }) {
            Text(stringResource(R.string.gallery_refresh))
        }
        when {
            failed -> Text(stringResource(R.string.gallery_error))
            currentPhotos == null -> CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally))
            currentPhotos.isEmpty() -> Text(stringResource(R.string.gallery_empty))
            else -> LazyVerticalGrid(
                columns = GridCells.Adaptive(112.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(currentPhotos, key = { it.id }) { photo ->
                    val date = formatDate(photo.takenAt)
                    Column(Modifier.clickable(onClickLabel = stringResource(R.string.gallery_open)) { selected = photo }) {
                        StoredPhoto(familyId, photo.id, false, date, Modifier.fillMaxWidth().aspectRatio(1f))
                        Text(date, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
    }

    selected?.let { photo ->
        Dialog(onDismissRequest = { selected = null }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Surface(Modifier.fillMaxSize()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { selected = null }) {
                        Text(stringResource(R.string.gallery_close))
                    }
                    val date = formatDate(photo.takenAt)
                    Text(date)
                    StoredPhoto(familyId, photo.id, true, date, Modifier.fillMaxWidth().weight(1f))
                }
            }
        }
    }
}

private fun formatDate(date: Date): String =
    DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, Locale.forLanguageTag("my")).format(date)

@Composable
private fun StoredPhoto(
    familyId: String,
    photoId: String,
    original: Boolean,
    description: String,
    modifier: Modifier
) {
    val context = LocalContext.current
    var image by remember(familyId, photoId, original) { mutableStateOf<ImageBitmap?>(null) }
    var failed by remember(familyId, photoId, original) { mutableStateOf(false) }
    LaunchedEffect(familyId, photoId, original) {
        try {
            image = withContext(Dispatchers.IO) {
                val file = File.createTempFile("gallery-", ".image", context.cacheDir)
                try {
                    val format = if (original) "original" else "thumbnail"
                    val download = FirebaseServices.storage.reference
                        .child("families/$familyId/gallery/$photoId/$format").getFile(file)
                    try {
                        download.await()
                    } finally {
                        if (!download.isComplete) download.cancel()
                    }
                    decodePhoto(file, if (original) 2048 else 256)?.asImageBitmap()
                } finally {
                    file.delete()
                }
            }
            failed = image == null
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            failed = true
        }
    }
    Box(modifier, contentAlignment = Alignment.Center) {
        val bitmap = image
        when {
            bitmap != null -> Image(
                bitmap, description, Modifier.fillMaxSize(),
                contentScale = if (original) ContentScale.Fit else ContentScale.Crop
            )
            failed -> Text(stringResource(R.string.gallery_image_error))
            else -> CircularProgressIndicator()
        }
    }
}

private fun decodePhoto(file: File, maxDimension: Int): android.graphics.Bitmap? {
    if (Build.VERSION.SDK_INT >= 28) {
        return ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
            val longest = maxOf(info.size.width, info.size.height)
            if (longest > maxDimension) {
                val scale = maxDimension.toFloat() / longest
                decoder.setTargetSize(
                    (info.size.width * scale).toInt().coerceAtLeast(1),
                    (info.size.height * scale).toInt().coerceAtLeast(1)
                )
            }
        }
    }
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, options)
    options.inSampleSize = Integer.highestOneBit((maxOf(options.outWidth, options.outHeight) / maxDimension).coerceAtLeast(1))
    options.inJustDecodeBounds = false
    return BitmapFactory.decodeFile(file.path, options)
}
