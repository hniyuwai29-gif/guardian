package com.sunny.guardian.child.gallery

import android.content.ContentUris
import android.content.Context
import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore.Images.Media
import android.util.Size
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.google.firebase.FirebaseApp
import com.google.firebase.Timestamp
import com.google.firebase.firestore.Source
import com.google.firebase.storage.StorageMetadata
import com.google.firebase.storage.UploadTask
import com.sunny.guardian.core.firebase.FirebaseServices
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.Date

class GalleryUploadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val familyId = inputData.getString(GallerySync.FAMILY_ID)
            ?: return@withContext Result.success()
        val context = applicationContext
        if (!GallerySync.canUpload(context, familyId) ||
            FirebaseApp.getApps(context).isEmpty() || FirebaseServices.auth.currentUser == null
        ) return@withContext Result.success()

        try {
            val photos = FirebaseServices.firestore.collection("families").document(familyId)
                .collection("gallery")
            val storage = FirebaseServices.storage.reference.child("families/$familyId/gallery")

            for (photo in recentPhotos()) {
                if (!GallerySync.canUpload(context, familyId)) break
                val document = photos.document(photo.id)
                if (document.get(Source.SERVER).await().exists()) continue
                val thumbnail = try {
                    thumbnail(photo.uri)
                } catch (_: IOException) {
                    continue // The photo can disappear or become unreadable after the query.
                } ?: continue
                val folder = storage.child(photo.id)
                if (!GallerySync.canUpload(context, familyId)) break
                uploadWhileVisible(familyId, folder.child("thumbnail").putBytes(
                    thumbnail, metadata("image/jpeg", photo)
                ))
                if (!GallerySync.canUpload(context, familyId)) break
                uploadWhileVisible(familyId, folder.child("original").putFile(
                    photo.uri, metadata(photo.mimeType, photo)
                ))
                if (!GallerySync.canUpload(context, familyId)) break
                document.set(mapOf("takenAt" to Timestamp(Date(photo.takenAt)))).await()
            }
            Result.success()
        } catch (_: SharingPaused) {
            Result.success()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: SecurityException) {
            Result.success()
        } catch (_: Exception) {
            Result.retry()
        }
    }

    private suspend fun uploadWhileVisible(familyId: String, upload: UploadTask) = coroutineScope {
        val monitor = launch {
            while (GallerySync.canUpload(applicationContext, familyId)) delay(500)
            upload.cancel()
        }
        try {
            upload.await()
        } catch (exception: Exception) {
            if (!GallerySync.canUpload(applicationContext, familyId)) throw SharingPaused()
            throw exception
        } finally {
            monitor.cancel()
            if (!upload.isComplete) upload.cancel()
        }
    }

    private fun metadata(mimeType: String, photo: Photo): StorageMetadata =
        StorageMetadata.Builder()
            .setContentType(mimeType)
            .setCustomMetadata("takenAtMillis", photo.takenAt.toString())
            .build()

    private fun recentPhotos(): List<Photo> {
        val collection = Media.EXTERNAL_CONTENT_URI
        val columns = arrayOf(Media._ID, Media.DATE_TAKEN, Media.DATE_ADDED, Media.DATE_MODIFIED, Media.MIME_TYPE)
        val query = Bundle().apply {
            putString(ContentResolver.QUERY_ARG_SQL_SORT_ORDER, "${Media.DATE_ADDED} DESC, ${Media._ID} DESC")
            putInt(ContentResolver.QUERY_ARG_LIMIT, 50)
        }
        return buildList {
            applicationContext.contentResolver.query(collection, columns, query, null)?.use { cursor ->
                while (size < 50 && cursor.moveToNext()) {
                    val mimeType = cursor.getString(4)?.takeIf { it.startsWith("image/") } ?: continue
                    val id = cursor.getLong(0)
                    val added = cursor.getLong(2)
                    val takenAt = cursor.getLong(1).takeIf { it > 0 } ?: (added * 1000)
                    val modified = cursor.getLong(3)
                    add(Photo("${id}_${added}_$modified", ContentUris.withAppendedId(collection, id), takenAt, mimeType))
                }
            }
        }
    }

    private fun thumbnail(uri: Uri): ByteArray? {
        val resolver = applicationContext.contentResolver
        val bitmap = if (Build.VERSION.SDK_INT >= 29) {
            resolver.loadThumbnail(uri, Size(256, 256), null)
        } else {
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
            if (options.outWidth <= 0 || options.outHeight <= 0) return null
            options.inSampleSize = Integer.highestOneBit((maxOf(options.outWidth, options.outHeight) / 256).coerceAtLeast(1))
            options.inJustDecodeBounds = false
            resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) } ?: return null
        }

        return try {
            ByteArrayOutputStream().use { output ->
                if (bitmap.compress(Bitmap.CompressFormat.JPEG, 80, output)) output.toByteArray() else null
            }
        } finally {
            bitmap.recycle()
        }
    }

    private data class Photo(val id: String, val uri: Uri, val takenAt: Long, val mimeType: String)
    private class SharingPaused : Exception()
}
