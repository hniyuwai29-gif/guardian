package com.sunny.guardian.core.media

import android.content.Context
import android.net.Uri
import com.sunny.guardian.core.BuildConfig
import io.github.jan.supabase.auth.Auth
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.auth.status.SessionStatus
import io.github.jan.supabase.createSupabaseClient
import io.github.jan.supabase.postgrest.Postgrest
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.storage.Storage
import io.github.jan.supabase.storage.UploadData
import io.github.jan.supabase.storage.storage
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.expectSuccess
import io.ktor.http.ContentType
import io.ktor.utils.io.ByteChannel
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.jvm.javaio.toByteReadChannel
import io.ktor.utils.io.readAvailable
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

object MediaStorage {
    private val client by lazy {
        check(BuildConfig.SUPABASE_URL.isNotBlank() && BuildConfig.SUPABASE_ANON_KEY.isNotBlank()) {
            "Supabase URL and publishable key are missing from local.properties"
        }
        createSupabaseClient(BuildConfig.SUPABASE_URL, BuildConfig.SUPABASE_ANON_KEY) {
            httpEngine = OkHttp.create()
            requestTimeout = 60.seconds
            install(Auth) {
                // Child workers and foreground services also transfer media with no Activity open.
                enableLifecycleCallbacks = false
            }
            install(Postgrest)
            install(Storage)
        }
    }
    private val bucket get() = client.storage.from("guardian-files")
    private val membershipLock = Mutex()
    private val registered = mutableSetOf<Pair<String, String>>()

    suspend fun ensureMembership(familyId: String): Unit = membershipLock.withLock {
        val auth = client.auth
        auth.awaitInitialization()
        if (auth.sessionStatus.value is SessionStatus.NotAuthenticated) auth.signInAnonymously()
        if (auth.sessionStatus.value is SessionStatus.RefreshFailure) {
            throw IOException("Supabase session refresh is pending")
        }
        val uid = checkNotNull(auth.currentUserOrNull()).id
        if ((uid to familyId) !in registered) {
            client.from("family_members").upsert(buildJsonObject {
                put("family_id", familyId)
                put("user_id", uid)
            }) {
                onConflict = "family_id,user_id"
                ignoreDuplicates = true
            }
            registered.add(uid to familyId)
        }
    }

    suspend fun upload(
        path: String,
        bytes: ByteArray,
        mimeType: String,
        takenAt: Long? = null,
        overwrite: Boolean = false
    ) {
        ensureMembership(familyId(path))
        upload(path, UploadData(ByteReadChannel(bytes), bytes.size.toLong()), mimeType, takenAt, overwrite)
    }

    suspend fun upload(
        context: Context,
        path: String,
        uri: Uri,
        mimeType: String,
        takenAt: Long? = null
    ) = withContext(Dispatchers.IO) {
        // Open the descriptor after auth so a delayed sign-in does not keep the source open.
        ensureMembership(familyId(path))
        val resolver = context.contentResolver
        val descriptor = resolver.openAssetFileDescriptor(uri, "r")
            ?: throw IOException("Media source is unavailable")
        descriptor.use {
            check(it.length >= 0) { "Media source size is unavailable" }
            it.createInputStream().use { input ->
                val channel = input.toByteReadChannel(context = coroutineContext)
                try {
                    upload(path, UploadData(channel, it.length), mimeType, takenAt, overwrite = true)
                } finally {
                    channel.cancel(null)
                }
            }
        }
    }

    private suspend fun upload(
        path: String,
        data: UploadData,
        mimeType: String,
        takenAt: Long?,
        overwrite: Boolean
    ) {
        bucket.upload(path, data) {
            contentType = ContentType.parse(mimeType)
            upsert = overwrite
            if (takenAt != null) userMetadata { put("takenAtMillis", takenAt.toString()) }
        }
    }

    suspend fun getBytes(path: String, maxBytes: Long): ByteArray {
        val output = ByteArrayOutputStream()
        download(path, output, maxBytes)
        return output.toByteArray()
    }

    suspend fun getFile(path: String, file: File) = withContext(Dispatchers.IO) {
        file.outputStream().use { download(path, it, Long.MAX_VALUE) }
    }

    private suspend fun download(path: String, output: OutputStream, maxBytes: Long) = coroutineScope {
        ensureMembership(familyId(path))
        val channel = ByteChannel()
        launch {
            try {
                bucket.downloadAuthenticated(path, channel) {
                    httpOverride { expectSuccess = true }
                }
            } finally {
                channel.cancel(null)
            }
        }
        val buffer = ByteArray(8192)
        var remaining = maxBytes
        while (true) {
            val count = channel.readAvailable(buffer, 0, buffer.size)
            if (count == -1) break
            if (count > remaining) throw IOException("Media exceeds the download size limit")
            output.write(buffer, 0, count)
            remaining -= count
        }
    }

    suspend fun delete(paths: List<String>) {
        if (paths.isEmpty()) return
        ensureMembership(familyId(paths.first()))
        bucket.delete(paths)
    }

    suspend fun deleteScreenFrames(paths: List<String>) = delete(paths)

    private fun familyId(path: String): String = path.split('/', limit = 3)[1]
}
