package com.sunny.guardian.parent.screen

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.sunny.guardian.parent.R
import com.sunny.guardian.parent.audio.closeSession
import com.sunny.guardian.parent.audio.playSession
import com.sunny.guardian.parent.commands.awaitSessionCommand
import com.sunny.guardian.parent.commands.sendSessionCommand
import com.sunny.guardian.parent.commands.sessionCommandStatus
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private class CombinedSession(var audioJob: Job? = null, var audioSessionId: String? = null)

@Composable
internal fun ScreenAudioScreen(familyId: String, lifecycle: Lifecycle) {
    val scope = rememberCoroutineScope()
    val screenState = rememberScreenSession(familyId)
    val session = remember { CombinedSession() }
    var screenCommandId by remember(familyId) { mutableStateOf<String?>(null) }
    var audioCommandId by remember(familyId) { mutableStateOf<String?>(null) }
    val screenCommandStatus = sessionCommandStatus(familyId, screenCommandId)
    val audioCommandStatus = sessionCommandStatus(familyId, audioCommandId)
    var audioStatus by remember { mutableIntStateOf(R.string.audio_ready) }
    var busy by remember { mutableStateOf(false) }
    var sendError by remember { mutableStateOf(false) }

    val screenOpen = screenState.session != null
    val audioOpen = session.audioSessionId != null
    val anyOpen = screenOpen || audioOpen

    fun stopAll() {
        val screenId = screenState.session?.id
        val audioId = session.audioSessionId
        session.audioJob?.cancel()
        session.audioJob = null
        session.audioSessionId = null
        audioStatus = R.string.audio_ended
        scope.launch {
            withContext(NonCancellable) {
                try {
                    if (screenId != null) {
                        screenCommandId = sendSessionCommand(familyId, "screen_stop", mapOf("sessionId" to screenId))
                    }
                    if (audioId != null) audioCommandId = closeSession(familyId, audioId)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    sendError = true
                }
            }
        }
    }

    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP && (session.audioJob?.isActive == true || session.audioSessionId != null)) {
                stopAll()
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            session.audioJob?.cancel()
        }
    }

    Column(
        Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("မျက်နှာပြင်နှင့် အသံ တိုက်ရိုက်", style = MaterialTheme.typography.headlineSmall)
        Text("ကလေး၏ဖုန်းတွင် မျက်နှာပြင်နှင့် မိုက်ခရိုဖုန်း ခွင့်ပြုချက်များ အတည်ပြုပြီးမှ စတင်ပါမည်။")
        Text(stringResource(when {
            screenState.error || sendError -> R.string.screen_error
            !screenState.serverReady -> R.string.screen_connecting
            screenState.session == null -> R.string.screen_idle
            screenState.session.live -> R.string.screen_live
            else -> R.string.screen_pending
        }))
        Text(stringResource(audioStatus))
        if (screenCommandId != null) Text(stringResource(screenCommandStatus))
        if (audioCommandId != null) Text(stringResource(audioCommandStatus))
        Button(
            enabled = !busy && (screenState.serverReady || anyOpen),
            onClick = {
                if (anyOpen) {
                    stopAll()
                    return@Button
                }
                busy = true
                sendError = false
                audioStatus = R.string.audio_waiting
                scope.launch {
                    try {
                        val screenId = UUID.randomUUID().toString().replace("-", "")
                        val audioId = UUID.randomUUID().toString().replace("-", "")
                        session.audioSessionId = audioId
                        screenCommandId = sendSessionCommand(familyId, "screen_start", mapOf("sessionId" to screenId))
                        audioCommandId = sendSessionCommand(familyId, "audio_start", mapOf("sessionId" to audioId))
                        val commandId = audioCommandId
                        session.audioJob = scope.launch {
                            try {
                                if (commandId != null && awaitSessionCommand(familyId, commandId) == "done") {
                                    playSession(familyId, audioId) { audioStatus = R.string.audio_playing }
                                }
                                audioStatus = R.string.audio_ended
                            } catch (cancelled: CancellationException) {
                                audioStatus = R.string.audio_ended
                                throw cancelled
                            } catch (_: Exception) {
                                audioStatus = R.string.audio_error
                            } finally {
                                if (session.audioSessionId == audioId) session.audioSessionId = null
                            }
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        sendError = true
                        audioStatus = R.string.audio_error
                        session.audioSessionId = null
                    } finally {
                        busy = false
                    }
                }
            }
        ) {
            Text(if (anyOpen) "နှစ်ခုလုံး ရပ်မည်" else "မျက်နှာပြင် + အသံ စတင်ရန် တောင်းဆိုမည်")
        }
        LiveScreenFrame(familyId, screenState.session, screenState.serverReady, Modifier.weight(1f))
    }
}
