package com.sunny.guardian.parent.recordings

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaPlayer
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
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.Query
import com.sunny.guardian.core.firebase.Recordings
import com.sunny.guardian.core.media.MediaStorage
import java.io.File
import java.text.DateFormat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

private class RecordingPlayer(var mediaPlayer: MediaPlayer? = null, var playingId: String? = null)

@Composable
internal fun RecordingsScreen(familyId: String) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val player = remember { RecordingPlayer() }
    var recordings by remember { mutableStateOf<List<DocumentSnapshot>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var playingId by remember { mutableStateOf<String?>(null) }
    var busyId by remember { mutableStateOf<String?>(null) }
    var selectedScreen by remember { mutableStateOf<DocumentSnapshot?>(null) }

    DisposableEffect(familyId) {
        val registration = Recordings.collection(familyId)
            .orderBy("createdAt", Query.Direction.DESCENDING)
            .limit(100)
            .addSnapshotListener { snapshots, failure ->
                loading = false
                if (failure != null) {
                    error = "မှတ်တမ်းများ ဖတ်မရပါ။ အင်တာနက်ချိတ်ဆက်မှု စစ်ဆေးပါ။"
                } else {
                    error = null
                    recordings = snapshots?.documents.orEmpty()
                }
            }
        onDispose { registration.remove() }
    }
    DisposableEffect(Unit) {
        onDispose {
            player.mediaPlayer?.release()
            player.mediaPlayer = null
            player.playingId = null
        }
    }

    fun stopPlayer() {
        player.mediaPlayer?.release()
        player.mediaPlayer = null
        player.playingId = null
        playingId = null
    }

    fun playAudio(recording: DocumentSnapshot) {
        if (player.playingId == recording.id) {
            stopPlayer()
            return
        }
        stopPlayer()
        busyId = recording.id
        error = null
        scope.launch {
            try {
                val storagePath = checkNotNull(recording.getString("storagePath"))
                val sessionId = checkNotNull(recording.getString("sessionId"))
                val file = File(context.cacheDir, "recording-$sessionId.wav")
                MediaStorage.getFile(storagePath, file)
                val mediaPlayer = withContext(Dispatchers.Main) {
                    MediaPlayer().apply {
                        setDataSource(file.absolutePath)
                        setOnCompletionListener {
                            player.mediaPlayer = null
                            player.playingId = null
                            playingId = null
                            release()
                        }
                        prepare()
                        start()
                    }
                }
                player.mediaPlayer = mediaPlayer
                player.playingId = recording.id
                playingId = recording.id
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                error = "အသံ ဖွင့်မရပါ။ နောက်မှ ပြန်ကြိုးစားပါ။"
            } finally {
                busyId = null
            }
        }
    }

    fun deleteRecording(recording: DocumentSnapshot) {
        busyId = recording.id
        error = null
        scope.launch {
            try {
                val paths = if (recording.getString("type") == "screen") {
                    val sessionId = checkNotNull(recording.getString("sessionId"))
                    val frameCount = (recording.getLong("frameCount") ?: 0).toInt()
                    (0 until frameCount).map { Recordings.screenFrame(familyId, sessionId, it.toLong()) }
                } else {
                    listOf(checkNotNull(recording.getString("storagePath")))
                }
                if (paths.isNotEmpty()) MediaStorage.delete(paths)
                recording.reference.delete().await()
                if (player.playingId == recording.id) stopPlayer()
                if (selectedScreen?.id == recording.id) selectedScreen = null
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                error = "မှတ်တမ်း ဖျက်မရပါ။ နောက်မှ ပြန်ကြိုးစားပါ။"
            } finally {
                busyId = null
            }
        }
    }

    LazyColumn(
        Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Text("မှတ်တမ်းများ", style = MaterialTheme.typography.headlineSmall)
            Text("အသံမှတ်တမ်းများနှင့် မျက်နှာပြင်ပုံများကို ဤနေရာတွင် ကြည့်ရှုနိုင်ပါသည်။")
        }
        error?.let { item { Text(it, color = MaterialTheme.colorScheme.error) } }
        if (loading) item { CircularProgressIndicator() }
        if (!loading && recordings.isEmpty()) item { Text("သိမ်းထားသော မှတ်တမ်း မရှိပါ။") }
        selectedScreen?.let { recording ->
            item(key = "viewer-${recording.id}") {
                ScreenRecordingViewer(familyId, recording)
            }
        }
        items(recordings, key = { it.id }) { recording ->
            val isAudio = recording.getString("type") == "audio"
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(if (isAudio) "🎙 အသံမှတ်တမ်း" else "🖥 မျက်နှာပြင်မှတ်တမ်း", style = MaterialTheme.typography.titleMedium)
                    recording.getTimestamp("createdAt")?.let {
                        Text(DateFormat.getDateTimeInstance().format(it.toDate()))
                    }
                    Text("ကြာချိန် ${formatDuration((recording.getLong("durationSec") ?: 0).toInt())} · ${formatBytes(recording.getLong("sizeBytes") ?: 0)}")
                    if (!isAudio) Text("ပုံ ${(recording.getLong("frameCount") ?: 0).toInt()} ပုံ")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            enabled = busyId == null,
                            onClick = {
                                if (isAudio) playAudio(recording) else selectedScreen = recording
                            }
                        ) {
                            Text(when {
                                busyId == recording.id -> "ခဏစောင့်ပါ…"
                                isAudio && playingId == recording.id -> "⏹ ရပ်မည်"
                                isAudio -> "▶ ဖွင့်မည်"
                                else -> "ပုံများ ကြည့်မည်"
                            })
                        }
                        OutlinedButton(enabled = busyId == null, onClick = { deleteRecording(recording) }) {
                            Text("ဖျက်မည်")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ScreenRecordingViewer(familyId: String, recording: DocumentSnapshot) {
    val frameCount = ((recording.getLong("frameCount") ?: 0).toInt()).coerceAtLeast(1)
    var index by remember(recording.id) { mutableIntStateOf(0) }
    var image by remember(recording.id, index) { mutableStateOf<Bitmap?>(null) }
    var failed by remember(recording.id, index) { mutableStateOf(false) }
    LaunchedEffect(recording.id, index) {
        try {
            val sessionId = checkNotNull(recording.getString("sessionId"))
            val bytes = MediaStorage.getBytes(
                Recordings.screenFrame(familyId, sessionId, index.toLong()), Recordings.SCREEN_FRAME_MAX_BYTES
            )
            image = withContext(Dispatchers.Default) {
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: error("bad frame")
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            failed = true
        }
    }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("ပုံ ${index + 1} / $frameCount", style = MaterialTheme.typography.titleMedium)
            when {
                failed -> Text("ပုံ ဖွင့်မရပါ။")
                image == null -> CircularProgressIndicator()
                else -> Image(
                    checkNotNull(image).asImageBitmap(),
                    contentDescription = "မျက်နှာပြင်မှတ်တမ်း ပုံ ${index + 1}",
                    modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp)
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(enabled = index > 0, onClick = { index-- }) { Text("◀ ယခင်") }
                OutlinedButton(enabled = index < frameCount - 1, onClick = { index++ }) { Text("နောက် ▶") }
            }
        }
    }
}

private fun formatDuration(seconds: Int): String {
    val minutes = seconds / 60
    val rest = seconds % 60
    return if (minutes > 0) "$minutes မိနစ် $rest စက္ကန့်" else "$rest စက္ကန့်"
}

private fun formatBytes(bytes: Long): String = when {
    bytes >= 1024 * 1024 -> String.format("%.1f MB", bytes / (1024.0 * 1024.0))
    bytes >= 1024 -> String.format("%.1f KB", bytes / 1024.0)
    else -> "$bytes B"
}
