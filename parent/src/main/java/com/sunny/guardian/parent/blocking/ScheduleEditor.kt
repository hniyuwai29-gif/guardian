package com.sunny.guardian.parent.blocking

import android.app.TimePickerDialog
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.sunny.guardian.core.firebase.ScheduleRepository
import com.sunny.guardian.core.models.AllowedWindow
import com.sunny.guardian.core.models.AppSchedule
import com.sunny.guardian.core.models.MAX_WINDOWS
import com.sunny.guardian.core.models.SHARED_GAMES
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.util.Locale

private val weekdays = listOf("တနင်္လာ", "အင်္ဂါ", "ဗုဒ္ဓဟူး", "ကြာသပတေး", "သောကြာ", "စနေ", "တနင်္ဂနွေ")

@Composable
internal fun ScheduleEditor(family: String, id: String, initial: AppSchedule, close: () -> Unit) {
    val shared = id == SHARED_GAMES
    var draft by remember(id) { mutableStateOf(initial) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    AlertDialog(
        onDismissRequest = { if (!saving) close() },
        title = { Text(if (shared) "ဂိမ်းအားလုံးအတွက်" else id) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!shared) Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(checked = draft.isGame, onCheckedChange = { draft = draft.copy(isGame = it) }, enabled = !saving)
                    Text(" ဂိမ်းအဖြစ် သတ်မှတ်ရန်")
                }
                Text("နေ့စဉ် သုံးခွင့်ချိန်")
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(enabled = !saving && draft.dailyLimitMinutes > 0, onClick = {
                        draft = draft.copy(dailyLimitMinutes = (draft.dailyLimitMinutes - 5).coerceAtLeast(0))
                    }) { Text("−၅") }
                    Text(if (draft.dailyLimitMinutes == 0) "မကန့်သတ်ပါ" else "${draft.dailyLimitMinutes} မိနစ်")
                    TextButton(enabled = !saving && draft.dailyLimitMinutes < 1440, onClick = {
                        draft = draft.copy(dailyLimitMinutes = (draft.dailyLimitMinutes + 5).coerceAtMost(1440))
                    }) { Text("+၅") }
                }
                Text("သုံးခွင့်ရှိသော အချိန်များ")
                Text("အချိန်ဇယား မရှိလျှင် အချိန်မရွေး သုံးနိုင်သည်။ ညသန်းခေါင်ကျော်လျှင် စတင်သည့်နေ့ကို ရွေးပါ။")
                draft.windows.forEachIndexed { index, window ->
                    fun change(next: AllowedWindow) {
                        draft = draft.copy(windows = draft.windows.toMutableList().apply { set(index, next) })
                    }
                    weekdays.indices.chunked(2).forEach { pair ->
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            pair.forEach { day ->
                                val value = day + 1
                                FilterChip(selected = value in window.days, enabled = !saving, onClick = {
                                    val days = if (value in window.days) window.days - value else window.days + value
                                    change(window.copy(days = days.sorted()))
                                }, label = { Text(weekdays[day]) })
                            }
                        }
                    }
                    TimeButton("စချိန်", window.startMinute, !saving) { change(window.copy(startMinute = it)) }
                    TimeButton("ဆုံးချိန်", window.endMinute, !saving) { change(window.copy(endMinute = it)) }
                    if (window.days.isEmpty() || window.startMinute == window.endMinute) {
                        Text("နေ့ရွေးပြီး မတူသော စချိန်နှင့် ဆုံးချိန် သတ်မှတ်ပါ။")
                    }
                    TextButton(enabled = !saving, onClick = {
                        draft = draft.copy(windows = draft.windows.filterIndexed { i, _ -> i != index })
                    }) { Text("ဤအချိန်ကို ဖယ်ရှားရန်") }
                }
                TextButton(enabled = !saving && draft.windows.size < MAX_WINDOWS, onClick = {
                    draft = draft.copy(windows = draft.windows + AllowedWindow((1..7).toList(), 960, 1080))
                }) { Text("အချိန်ထည့်ရန်") }
                if (error) Text("သိမ်း၍ မရပါ။ ချိတ်ဆက်မှုကို စစ်ပြီး ထပ်ကြိုးစားပါ။")
            }
        },
        confirmButton = {
            Button(enabled = !saving && draft.windows.all { it.days.isNotEmpty() && it.startMinute != it.endMinute },
                onClick = {
                    saving = true
                    scope.launch {
                        try {
                            ScheduleRepository().save(family, id, draft)
                            close()
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            error = true
                        } finally {
                            saving = false
                        }
                    }
                }) { Text("သိမ်းရန်") }
        },
        dismissButton = { TextButton(enabled = !saving, onClick = close) { Text("ပယ်ဖျက်ရန်") } }
    )
}

@Composable
private fun TimeButton(label: String, minute: Int, enabled: Boolean, update: (Int) -> Unit) {
    val context = LocalContext.current
    TextButton(enabled = enabled, onClick = {
        TimePickerDialog(context, { _, h, m -> update(h * 60 + m) }, minute / 60, minute % 60, true).show()
    }) { Text(String.format(Locale.ROOT, "%s %02d:%02d", label, minute / 60, minute % 60)) }
}
