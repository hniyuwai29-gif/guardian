package com.sunny.guardian.parent.notifications

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.google.firebase.firestore.FirebaseFirestore
import com.sunny.guardian.parent.R
import com.sunny.guardian.parent.commands.sendSessionCommand
import com.sunny.guardian.parent.commands.sessionCommandStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun DndToggle(familyId: String) {
    val scope = rememberCoroutineScope()
    var muted by remember { mutableStateOf<Boolean?>(null) }
    var accessGranted by remember { mutableStateOf<Boolean?>(null) }
    var sending by remember { mutableStateOf(false) }
    var commandId by rememberSaveable(familyId) { mutableStateOf<String?>(null) }
    val commandStatus = sessionCommandStatus(familyId, commandId)
    var sendError by remember { mutableStateOf(false) }

    DisposableEffect(familyId) {
        val registration = FirebaseFirestore.getInstance()
            .collection("families").document(familyId)
            .collection("settings").document("dnd")
            .addSnapshotListener { snapshot, error ->
                if (error == null && snapshot != null && snapshot.exists()) {
                    muted = snapshot.getBoolean("muted") == true
                    accessGranted = snapshot.getBoolean("accessGranted") == true
                } else if (error == null) {
                    muted = null
                    accessGranted = null
                }
            }
        onDispose { registration.remove() }
    }

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("အသိပေးချက်များ အသံပိတ်ရန် (Do Not Disturb)", style = MaterialTheme.typography.titleSmall)
                Text(when {
                    muted == null -> "အခြေအနေ ရယူနေပါသည်…"
                    muted == true -> "ကလေး၏ဖုန်းတွင် အသိပေးချက်များ အသံပိတ်ထားသည်"
                    else -> "အသိပေးချက်များ ပုံမှန်အတိုင်း အသံမြည်နေသည်"
                })
            }
            Switch(
                checked = muted == true,
                enabled = !sending,
                onCheckedChange = { checked ->
                    sending = true
                    sendError = false
                    scope.launch {
                        try {
                            commandId = sendSessionCommand(
                                familyId, "dnd_set", mapOf("muted" to if (checked) "on" else "off")
                            )
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            sendError = true
                        } finally {
                            sending = false
                        }
                    }
                }
            )
        }
        if (accessGranted == false) {
            Text(
                "ကလေး၏ဖုန်းတွင် Do Not Disturb ခွင့်ပြုချက် မပေးထားသေးပါ။ ကလေးဖုန်း၏ တပ်ဆင်စစ်ဆေးမှုတွင် ခွင့်ပြုပေးပါ။",
                color = MaterialTheme.colorScheme.error
            )
        }
        if (sendError) Text("အမိန့် ပို့မရပါ။ နောက်မှ ပြန်ကြိုးစားပါ။", color = MaterialTheme.colorScheme.error)
        else if (commandId != null) Text(stringResource(commandStatus))
    }
}
