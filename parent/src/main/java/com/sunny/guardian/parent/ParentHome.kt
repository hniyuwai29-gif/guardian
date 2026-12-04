package com.sunny.guardian.parent

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import com.sunny.guardian.parent.alerts.AlertsScreen
import com.sunny.guardian.parent.audio.AudioScreen
import com.sunny.guardian.parent.blocking.BlockedAppsActivity
import com.sunny.guardian.parent.camera.CameraScreen
import com.sunny.guardian.parent.communications.CommunicationsScreen
import com.sunny.guardian.parent.gallery.GalleryScreen
import com.sunny.guardian.parent.imagealerts.ImageAlertsScreen
import com.sunny.guardian.parent.location.LocationHome
import com.sunny.guardian.parent.notifications.DndToggle
import com.sunny.guardian.parent.notifications.NotificationsScreen
import com.sunny.guardian.parent.recordings.RecordingsScreen
import com.sunny.guardian.parent.screen.ScreenAudioScreen
import com.sunny.guardian.parent.screen.ScreenView
import com.sunny.guardian.parent.social.SocialAlertsScreen
import com.sunny.guardian.parent.sos.*
import com.sunny.guardian.parent.webfilter.WebFilterScreen
import com.sunny.guardian.core.firebase.FirebaseServices
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

internal val guardianColors = lightColorScheme(primary = Color(0xff2e5bff), background = Color(0xfff4f6fa),
    surface = Color.White, primaryContainer = Color(0xffe7edff), secondaryContainer = Color(0xffdce6ff))

private enum class Page(val label: String, val icon: ImageVector) {
    Camera("ကင်မရာ", Icons.Default.PhotoCamera), Screen("မျက်နှာပြင်", Icons.Default.ScreenShare),
    Audio("အသံ", Icons.Default.Headphones), Combined("မျက်နှာပြင် + အသံ", Icons.Default.Monitor),
    Recordings("မှတ်တမ်းများ", Icons.Default.FolderSpecial),
    Notices("အသိပေးချက်များ", Icons.Default.Notifications),
    Alerts("သတိပေးချက်များ", Icons.Default.Warning), Sos("SOS မှတ်တမ်း", Icons.Default.HealthAndSafety),
    Social("ဆိုရှယ် သတိပေးချက်များ", Icons.Default.Forum), Images("ပုံသတိပေးချက်များ", Icons.Default.ImageSearch),
    Calls("ဆက်သွယ်မှုများ", Icons.Default.Phone), Gallery("ပုံများ", Icons.Default.Collections),
    Web("ဝဘ် စစ်ထုတ်မှု", Icons.Default.Language), Update("အပ်ဒိတ် စစ်ရန်", Icons.Default.SystemUpdate),
    Week("အပတ်စဉ် အစီရင်ခံစာ", Icons.Default.BarChart), Permissions("လိုအပ်သော ခွင့်ပြုချက်များ", Icons.Default.Security)
}

@Composable
internal fun ParentHome(family: String, lifecycle: Lifecycle, imageIntent: Int, consumed: () -> Unit, pair: () -> Unit) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var page by rememberSaveable { mutableStateOf<Page?>(null) }
    val sos = rememberSosAlerts(family)
    val holder = rememberSaveableStateHolder()
    LaunchedEffect(imageIntent) {
        if (imageIntent > 0) { tab = 0; page = Page.Images; consumed() }
    }
    BackHandler(page != null) { page = null }
    val tabs = listOf("စက်" to Icons.Default.PhoneAndroid, "တည်နေရာ" to Icons.Default.LocationOn,
        "မိသားစု" to Icons.Default.People, "ကျွန်ုပ်" to Icons.Default.Person)
    Scaffold(bottomBar = {
        NavigationBar(containerColor = Color.White) {
            tabs.forEachIndexed { index, (label, icon) ->
                NavigationBarItem(selected = tab == index, onClick = { tab = index; page = null },
                    icon = { Icon(icon, null) }, label = { Text(label) })
            }
        }
    }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            SosBanner(sos) { tab = 0; page = Page.Sos }
            val dest = page
            if (dest != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { page = null }) { Icon(Icons.Default.ArrowBack, "နောက်သို့") }
                    Text(dest.label, style = MaterialTheme.typography.titleLarge)
                }
                key(dest) {
                    when (dest) {
                        Page.Camera -> CameraScreen(family)
                        Page.Screen -> {
                            TextButton(onClick = { page = Page.Combined }) { Text("မျက်နှာပြင်နှင့် အသံ တွဲကြည့်ရန်") }
                            TextButton(onClick = { page = Page.Audio }) { Text("အသံ နားထောင်ရန်") }
                            ScreenView(family)
                        }
                        Page.Combined -> ScreenAudioScreen(family, lifecycle)
                        Page.Recordings -> RecordingsScreen(family)
                        Page.Audio -> AudioScreen(family, lifecycle)
                        Page.Notices -> NotificationsScreen(family)
                        Page.Alerts -> AlertsScreen(family)
                        Page.Sos -> SosHistory(sos)
                        Page.Social -> SocialAlertsScreen(family)
                        Page.Images -> ImageAlertsScreen(family)
                        Page.Calls -> CommunicationsScreen(family)
                        Page.Gallery -> GalleryScreen(family)
                        Page.Web -> WebFilterScreen(family)
                        Page.Week -> WeeklyReport(family)
                        Page.Update -> Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) { UpdateCard(family) }
                        Page.Permissions -> ChildStatusCard(family, details = true)
                    }
                }
            } else holder.SaveableStateProvider(tab) {
                when (tab) {
                    0 -> UsageDashboardScreen(family) { minutes, loading ->
                        DeviceCards(family, minutes, loading, { page = it }, { tab = 1 })
                    }
                    1 -> LocationHome(family)
                    else -> Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        Section(tabs[tab].first) {
                            if (tab == 2) {
                                ChildStatusCard(family)
                                Entry(Page.Week.label, Page.Week.icon) { page = Page.Week }
                                Entry("မိသားစု QR ကုဒ်", Icons.Default.QrCode, pair)
                            } else {
                                for (item in listOf(Page.Update, Page.Web, Page.Week)) Entry(item.label, item.icon) { page = item }
                                Text("Guardian Parent 1.12.0")
                            }
                            Text("မိသားစု · " + family.take(12))
                        }
                        if (tab == 2) UpdateCard(family)
                    }
                }
            }
        }
    }
}

@Composable
private fun DeviceCards(family: String, minutes: Int?, loading: Boolean, open: (Page) -> Unit, location: () -> Unit) {
    val context = LocalContext.current
    val apps = { context.startActivity(Intent(context, BlockedAppsActivity::class.java)) }
    var missing by remember { mutableStateOf<Int?>(null) }
    ChildStatusCard(family, onMissing = { missing = it })
    Section("ယနေ့ မှတ်တမ်း") {
        Text(minutes?.let(::formatUsage) ?: if (loading) "ရယူနေသည်…" else "အသုံးပြုမှတ်တမ်း မရရှိသေးပါ",
            style = MaterialTheme.typography.headlineMedium)
        TodayEvents(family)
        Entry(Page.Week.label, Page.Week.icon) { open(Page.Week) }
        MobileDataToday(family)
    }
    Section("အမြန် လုပ်ဆောင်ချက်များ") {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(Page.Camera, Page.Screen, Page.Audio).forEachIndexed { i, item ->
                val tint = listOf(Color(0xff275bd0), Color(0xff16826a), Color(0xffa45622))[i]
                Surface(onClick = { open(item) }, modifier = Modifier.weight(1f), shape = RoundedCornerShape(14.dp),
                    color = tint.copy(alpha = .1f)) {
                    Column(Modifier.padding(vertical = 14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(item.icon, null, Modifier.size(32.dp), tint = tint)
                        Text(item.label, style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
        }
        Entry(Page.Combined.label, Page.Combined.icon) { open(Page.Combined) }
    }
    Section("စက် သတိပေးချက်များ", missing) {
        listOf(Page.Notices, Page.Alerts, Page.Sos, Page.Social, Page.Images, Page.Calls, Page.Gallery).forEach {
            Entry(it.label, it.icon) { open(it) }
        }
    }
    Section("တောင်းဆိုမှုများ") { Requests(family) }
    Section("မျက်နှာပြင်အသုံးပြုချိန်နှင့် အက်ပ်များ") {
        LockNowButton(family)
        LockNowButton(family, unlock = true)
        Entry("အနားယူချိန်နှင့် ကန့်သတ်ချက်များ", Icons.Default.Timer, apps)
        Entry("အနားယူချိန် သက်ရောက်မည့် နေရာ", Icons.Default.LocationOn) {
            context.startActivity(Intent(context, BlockedAppsActivity::class.java).putExtra("editor", "zone"))
        }
        Entry("အမြဲ ခွင့်ပြုထားသော အက်ပ်များ", Icons.Default.CheckCircle) {
            context.startActivity(Intent(context, BlockedAppsActivity::class.java).putExtra("editor", "allowed"))
        }
        Entry(Page.Recordings.label, Page.Recordings.icon) { open(Page.Recordings) }
        DndToggle(family)
        Entry("အက်ပ် စီမံခန့်ခွဲမှု", Icons.Default.Apps, apps)
        Entry("ထည့်သွင်းထားသော အက်ပ်များ", Icons.Default.List, apps)
        AutoBlockToggle(family)
    }
    Section("လုံခြုံစွာ ဝဘ်အသုံးပြုရန်") {
        Entry("ဝဘ်ဆိုက် ကန့်သတ်ချက်များ", Page.Web.icon) { open(Page.Web) }
        Entry("ဝဘ် အသုံးပြုမှတ်တမ်း", Icons.Default.History) { open(Page.Web) }
    }
    Section("တည်နေရာနှင့် လုံခြုံရေး") {
        Entry("ယာဉ်မောင်းနှင်မှု", Icons.Default.DirectionsCar, location)
        Entry("အရေးပေါ် ဆက်တင်များ", Page.Sos.icon) { open(Page.Sos) }
    }
    Section("စက်နှင့် အကူအညီ") {
        Entry(Page.Permissions.label, Page.Permissions.icon) { open(Page.Permissions) }
        Entry(Page.Update.label, Page.Update.icon) { open(Page.Update) }
    }
}

@Composable
internal fun Section(title: String, badge: Int? = null, content: @Composable ColumnScope.() -> Unit) {
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), color = Color.White) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Spacer(Modifier.size(4.dp, 18.dp).background(guardianColors.primary, RoundedCornerShape(2.dp)))
                Text(title, style = MaterialTheme.typography.titleMedium)
                badge?.let { Badge { Text(it.toString()) } }
            }
            content()
        }
    }
}

@Composable
private fun Entry(title: String, icon: ImageVector, click: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = click).heightIn(min = 52.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(icon, null, tint = guardianColors.primary)
        Text(title, Modifier.weight(1f))
        Icon(Icons.Default.ChevronRight, null, tint = Color.Gray)
    }
}

@Composable
private fun AutoBlockToggle(family: String) {
    var enabled by remember(family) { mutableStateOf<Boolean?>(null) }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    DisposableEffect(family) {
        val registration = FirebaseServices.firestore.collection("families").document(family)
            .collection("settings").document("autoBlockNewApps")
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    failed = true
                } else {
                    failed = false
                    enabled = snapshot?.getBoolean("enabled") ?: false
                }
            }
        onDispose { registration.remove() }
    }
    ListItem(
        headlineContent = { Text("အက်ပ်အသစ်များ အလိုအလျောက် ပိတ်ရန်") },
        supportingContent = {
            Text(
                when {
                    failed -> "ဆက်တင် ဖတ်မရပါ"
                    enabled == null -> "ရယူနေသည်…"
                    else -> "ဖွင့်ထားပါက အက်ပ်အသစ်များကို ခွင့်မပြုမချင်း ပိတ်ထားမည်"
                }
            )
        },
        trailingContent = {
            Switch(
                checked = enabled == true,
                enabled = enabled != null && !busy,
                onCheckedChange = { wanted ->
                    busy = true
                    scope.launch {
                        try {
                            FirebaseServices.firestore.collection("families").document(family)
                                .collection("settings").document("autoBlockNewApps")
                                .set(mapOf("enabled" to wanted)).await()
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            failed = true
                        } finally {
                            busy = false
                        }
                    }
                }
            )
        }
    )
}
