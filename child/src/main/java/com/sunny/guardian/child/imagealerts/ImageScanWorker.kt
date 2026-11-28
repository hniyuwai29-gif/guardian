package com.sunny.guardian.child.imagealerts

import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.provider.MediaStore.Images.Media
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.google.firebase.FirebaseApp
import com.google.firebase.Timestamp
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Source
import com.google.firebase.storage.StorageMetadata
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.label.ImageLabeler
import com.google.mlkit.vision.label.ImageLabeling
import com.google.mlkit.vision.label.defaults.ImageLabelerOptions
import com.sunny.guardian.child.FamilyPreferences
import com.sunny.guardian.core.firebase.FirebaseServices
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.Date

class ImageScanWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val context = applicationContext
        val familyId = inputData.getString(ImageScan.FAMILY_ID) ?: return@withContext Result.success()
        if (!ImageScan.eligible(context, familyId) || FirebaseApp.getApps(context).isEmpty() ||
            FirebaseServices.auth.currentUser == null
        ) return@withContext Result.success()
        val start = FamilyPreferences.imageScanStart(context, familyId) ?: return@withContext Result.success()

        try {
            ImageScan.show(context)
            // Allow the notification service to publish the indicator before touching the gallery.
            repeat(5) { if (!ImageScan.visible(context, familyId)) delay(100) }
            if (!ImageScan.visible(context, familyId)) return@withContext Result.success()
            coroutineScope {
                val scan = async { scanRecentPhotos(familyId, start) }
                val visibility = launch {
                    while (ImageScan.visible(context, familyId)) delay(200)
                    scan.cancel(ScanPaused())
                }
                try {
                    if (scan.await()) Result.retry() else Result.success()
                } finally {
                    visibility.cancel()
                }
            }
        } catch (_: ScanPaused) {
            Result.success()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: SecurityException) {
            Result.success()
        } catch (_: Exception) {
            Result.retry()
        } finally {
            ImageScan.hide(context)
        }
    }

    private suspend fun scanRecentPhotos(familyId: String, start: Long): Boolean {
        val checkpoint = applicationContext.getSharedPreferences("image_scan_progress", Context.MODE_PRIVATE)
        val key = "${familyId}_$start"
        val oldest = maxOf(start, System.currentTimeMillis() / 1000 - 7 * 24 * 60 * 60)
        val lastAdded = checkpoint.getLong("${key}_added", 0).takeIf { it > oldest } ?: oldest
        val lastId = if (lastAdded > oldest) checkpoint.getLong("${key}_id", 0) else Long.MAX_VALUE
        ensureVisible(familyId)
        val photos = recentPhotos(lastAdded, lastId)
        if (photos.isEmpty()) return false
        val labeler = ImageLabeling.getClient(
            ImageLabelerOptions.Builder().setConfidenceThreshold(0.80f).build()
        )
        try {
            for (photo in photos) {
                ensureVisible(familyId)
                scanPhoto(familyId, photo, labeler)
                check(checkpoint.edit().putLong("${key}_added", photo.added)
                    .putLong("${key}_id", photo.id).commit())
            }
        } finally {
            labeler.close()
        }
        return photos.size == BATCH_SIZE
    }

    private fun recentPhotos(lastAdded: Long, lastId: Long): List<Photo> {
        val collection = Media.EXTERNAL_CONTENT_URI
        val columns = arrayOf(Media._ID, Media.DATE_ADDED, Media.DATE_TAKEN, Media.DISPLAY_NAME)
        val selection = "(${Media.DATE_ADDED} > ? OR (${Media.DATE_ADDED} = ? AND ${Media._ID} > ?))"
        val arguments = arrayOf(lastAdded.toString(), lastAdded.toString(), lastId.toString())
        val order = "${Media.DATE_ADDED} ASC, ${Media._ID} ASC"
        return buildList {
            val cursor = applicationContext.contentResolver.query(collection, columns, selection, arguments, order)
                ?: throw IOException("MediaStore query unavailable")
            cursor.use {
                while (size < BATCH_SIZE && it.moveToNext()) {
                    val id = it.getLong(0)
                    val added = it.getLong(1)
                    val takenAt = it.getLong(2).takeIf { value -> value > 0 } ?: added * 1000
                    val name = it.getString(3)?.takeIf { value -> value.isNotBlank() } ?: id.toString()
                    add(Photo(id, added, takenAt, name.take(240), ContentUris.withAppendedId(collection, id)))
                }
            }
        }
    }

    private suspend fun scanPhoto(familyId: String, photo: Photo, labeler: ImageLabeler) {
        val alertId = "${photo.added}_${photo.id}"
        val path = "families/$familyId/imageAlerts/$alertId"
        val document = FirebaseServices.firestore.document(path)
        // Recover an acknowledged write after process death before the local checkpoint.
        // A cache miss is normal for a photo that has never produced an alert.
        val cached = try {
            document.get(Source.CACHE).await()
        } catch (_: FirebaseFirestoreException) {
            null
        }
        if (cached?.exists() == true && !cached.metadata.hasPendingWrites()) return

        val bitmap = try {
            decode(photo.uri)
        } catch (_: IOException) {
            return // Media can disappear or become unreadable after the query.
        } ?: return
        val labeling = try {
            ensureVisible(familyId)
            labeler.process(InputImage.fromBitmap(bitmap, 0))
        } catch (exception: Exception) {
            bitmap.recycle()
            throw exception
        }
        val jpeg = try {
            // This general-purpose model has no explicit-content label. Swimwear is only
            // a review signal. It flags benign images and misses explicit images.
            if (labeling.await().none { it.text == "Swimwear" }) return
            ensureVisible(familyId)
            thumbnail(bitmap)
        } finally {
            if (labeling.isComplete) bitmap.recycle()
            else labeling.addOnCompleteListener { bitmap.recycle() }
        }

        ensureVisible(familyId)
        val upload = FirebaseServices.storage.reference.child("$path/thumbnail.jpg").putBytes(
            jpeg, StorageMetadata.Builder().setContentType("image/jpeg").build()
        )
        try {
            upload.await()
        } finally {
            if (!upload.isComplete) upload.cancel()
        }
        ensureVisible(familyId)
        document.set(mapOf(
            "fileName" to photo.fileName,
            "takenAt" to Timestamp(Date(photo.takenAt)),
            "reason" to "Swimwear",
            "createdAt" to FieldValue.serverTimestamp()
        )).await()
    }

    private fun ensureVisible(familyId: String) {
        if (!ImageScan.visible(applicationContext, familyId)) throw ScanPaused()
    }

    private fun decode(uri: Uri): Bitmap? {
        val resolver = applicationContext.contentResolver
        if (Build.VERSION.SDK_INT >= 28) {
            return ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, uri)) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val scale = minOf(1f, 640f / maxOf(info.size.width, info.size.height))
                decoder.setTargetSize(
                    (info.size.width * scale).toInt().coerceAtLeast(1),
                    (info.size.height * scale).toInt().coerceAtLeast(1)
                )
            }
        }
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
        if (options.outWidth <= 0 || options.outHeight <= 0) return null
        options.inSampleSize = Integer.highestOneBit((maxOf(options.outWidth, options.outHeight) / 512).coerceAtLeast(1))
        options.inJustDecodeBounds = false
        return resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
    }

    private fun thumbnail(bitmap: Bitmap): ByteArray {
        val scale = minOf(1f, 192f / maxOf(bitmap.width, bitmap.height))
        val scaled = Bitmap.createScaledBitmap(
            bitmap, (bitmap.width * scale).toInt().coerceAtLeast(1),
            (bitmap.height * scale).toInt().coerceAtLeast(1), true
        )
        return try {
            ByteArrayOutputStream().use { output ->
                check(scaled.compress(Bitmap.CompressFormat.JPEG, 75, output))
                output.toByteArray()
            }
        } finally {
            if (scaled !== bitmap) scaled.recycle()
        }
    }

    private data class Photo(val id: Long, val added: Long, val takenAt: Long, val fileName: String, val uri: Uri)
    private class ScanPaused : CancellationException()

    private companion object {
        const val BATCH_SIZE = 40
    }
}
