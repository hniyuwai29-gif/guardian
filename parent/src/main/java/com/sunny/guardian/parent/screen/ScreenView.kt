package com.sunny.guardian.parent.screen

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.google.firebase.firestore.MetadataChanges
import com.sunny.guardian.parent.commands.sendSessionCommand
import com.sunny.guardian.parent.commands.sessionCommandStatus
import com.sunny.guardian.core.firebase.ScreenSessions
import com.sunny.guardian.parent.R
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

private data class ScreenSession(val id: String, val live: Boolean, val latest: Long)

@Composable
internal fun ScreenView(familyId: String) {
    val scope = rememberCoroutineScope()
    var session by remember { mutableStateOf<ScreenSession?>(null) }
    var serverReady by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var commandId by rememberSaveable(familyId) { mutableStateOf<String?>(null) }
    val commandStatus = sessionCommandStatus(familyId, commandId)
    var error by remember { mutableStateOf(false) }

    DisposableEffect(familyId) {
        val registration = ScreenSessions.current(familyId)
            .addSnapshotListener(MetadataChanges.INCLUDE) { snapshot, failure ->
                if (failure != null || snapshot == null) {
                    error = true
                    serverReady = false
                } else {
                    serverReady = !snapshot.metadata.isFromCache
                    if (serverReady) {
                        val id = snapshot.getString("sessionId")
                        val phase = snapshot.getString("phase")
                        session = if (id != null && ScreenSessions.sessionIdPattern.matches(id) &&
                            phase in listOf("requested", "live")
                        ) {
                            ScreenSession(id, phase == "live", snapshot.getLong("latest") ?: -1)
                        } else {
                            null
                        }
                    }
                }
            }
        onDispose { registration.remove() }
    }

    val liveId = session?.takeIf { it.live && serverReady }?.id
    var image by remember(liveId) { mutableStateOf<ImageBitmap?>(null) }
    var frameError by remember(liveId) { mutableStateOf(false) }
    LaunchedEffect(liveId) {
        if (liveId == null) return@LaunchedEffect
        snapshotFlow { session?.takeIf { it.id == liveId }?.latest ?: -1 }.conflate().collect { sequence ->
            if (sequence < 0) return@collect
            try {
                val bytes = ScreenSessions.frame(familyId, liveId, sequence)
                    .getBytes(ScreenSessions.MAX_FRAME_BYTES).await()
                val decoded = withContext(Dispatchers.Default) {
                    checkNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size)).asImageBitmap()
                }
                image = decoded
                frameError = false
            } catch (failure: CancellationException) {
                throw failure
            } catch (_: Exception) {
                frameError = true
            }
        }
    }

    Column(
        Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        val current = session
        Text(stringResource(when {
            error -> R.string.screen_error
            !serverReady -> R.string.screen_connecting
            current == null -> R.string.screen_idle
            !current.live -> R.string.screen_pending
            frameError -> R.string.screen_frame_error
            else -> R.string.screen_live
        }))
        if (commandId != null) Text(stringResource(commandStatus))
        Button(
            enabled = !busy && (serverReady || current != null) &&
                (current != null || commandId == null || commandStatus != R.string.session_command_pending),
            onClick = {
                busy = true
                error = false
                val id = current?.id ?: UUID.randomUUID().toString().replace("-", "")
                val type = if (current == null) "screen_start" else "screen_stop"
                scope.launch {
                    try {
                        commandId = sendSessionCommand(familyId, type, mapOf("sessionId" to id))
                    } catch (failure: CancellationException) {
                        throw failure
                    } catch (_: Exception) {
                        error = true
                    } finally {
                        busy = false
                    }
                }
            }
        ) {
            Text(stringResource(if (current == null) R.string.screen_start else R.string.screen_stop))
        }
        image?.let {
            Image(it, stringResource(R.string.screen_frame), Modifier.fillMaxWidth().weight(1f))
        }
    }
}
