package com.sunny.guardian.parent

import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.SetOptions
import com.sunny.guardian.core.firebase.FirebaseServices
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

/**
 * Step 33: release publishing + update visibility for the parent.
 *
 * The parent publishes the latest release to
 * families/{familyId}/config/appUpdate. The child app reads it during its
 * update checks; this card also flags when the child (per its heartbeat
 * version) or this parent app itself is behind the published release.
 */
@Composable
internal fun UpdateCard(family: String) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var latestCode by remember(family) { mutableStateOf<Long?>(null) }
    var latestName by remember(family) { mutableStateOf("") }
    var childUrl by remember(family) { mutableStateOf("") }
    var parentUrl by remember(family) { mutableStateOf("") }
    var notes by remember(family) { mutableStateOf("") }
    var status by remember(family) { mutableStateOf<String?>(null) }
    var loaded by remember(family) { mutableStateOf(false) }

    DisposableEffect(family) {
        val listener = try {
            FirebaseServices.firestore.collection("families").document(family)
                .collection("config").document("appUpdate")
                .addSnapshotListener { doc, error ->
                    if (error == null && doc != null && doc.exists()) {
                        latestCode = doc.getLong("latestVersionCode")
                        if (!loaded) {
                            latestName = doc.getString("latestVersionName") ?: ""
                            childUrl = doc.getString("childDownloadUrl") ?: ""
                            parentUrl = doc.getString("parentDownloadUrl") ?: ""
                            notes = doc.getString("notes") ?: ""
                            loaded = true
                        }
                    }
                }
        } catch (_: Exception) {
            null
        }
        onDispose { listener?.remove() }
    }

    var childVersionCode by remember(family) { mutableStateOf<Long?>(null) }
    DisposableEffect(family) {
        val listener = try {
            FirebaseServices.firestore.collection("families").document(family)
                .collection("status").document("child")
                .addSnapshotListener { doc, error ->
                    if (error == null && doc != null && doc.exists()) {
                        childVersionCode = doc.getLong("appVersionCode")
                    }
                }
        } catch (_: Exception) {
            null
        }
        onDispose { listener?.remove() }
    }
    val ownCode = remember {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()
    }
    val latest = latestCode
    val childCode = childVersionCode

    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("App Update", style = MaterialTheme.typography.titleMedium)
            if (latest != null && childCode != null && latest > childCode) {
                Text(
                    "ကလေးဖုန်းတွင် update ရရှိနိုင်သည် — v$latestName ($latest)",
                    color = MaterialTheme.colorScheme.error
                )
            }
            if (latest != null && latest > ownCode) {
                Text("ဤ parent app အတွက်လည်း update ရရှိနိုင်သည် — v$latestName ($latest)")
                if (parentUrl.startsWith("https://")) {
                    Button(onClick = {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(parentUrl)))
                    }) { Text("Parent update ဒေါင်းလုဒ် လုပ်ရန်") }
                }
            }
            Text("အသစ် ထုတ်ပြန်ရန် (Sunny က link အသစ်ပေးသည့်အခါ ဖြည့်ပါ)", style = MaterialTheme.typography.bodySmall)
            OutlinedTextField(
                value = latestName, onValueChange = { latestName = it },
                label = { Text("ဗားရှင်း အမည် (ဥပမာ 1.8.0)") }, singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            var codeText by remember(family, latestCode) { mutableStateOf(latestCode?.toString() ?: "") }
            OutlinedTextField(
                value = codeText, onValueChange = { codeText = it.filter { ch -> ch.isDigit() } },
                label = { Text("Version code (ဂဏန်း)") }, singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = childUrl, onValueChange = { childUrl = it },
                label = { Text("Child APK link (https)") }, singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = parentUrl, onValueChange = { parentUrl = it },
                label = { Text("Parent APK link (https)") }, singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = notes, onValueChange = { notes = it },
                label = { Text("မှတ်ချက် (ရွေးချယ်နိုင်)") },
                modifier = Modifier.fillMaxWidth()
            )
            Button(onClick = {
                val code = codeText.toLongOrNull()
                if (code == null || code < 1 || latestName.isBlank() ||
                    !childUrl.startsWith("https://") || !parentUrl.startsWith("https://")
                ) {
                    status = "ဗားရှင်း၊ code နှင့် https link နှစ်ခု လိုအပ်သည်။"
                    return@Button
                }
                scope.launch {
                    try {
                        FirebaseServices.firestore.collection("families").document(family)
                            .collection("config").document("appUpdate")
                            .set(
                                mapOf(
                                    "latestVersionCode" to code,
                                    "latestVersionName" to latestName.trim(),
                                    "childDownloadUrl" to childUrl.trim(),
                                    "parentDownloadUrl" to parentUrl.trim(),
                                    "notes" to notes.trim(),
                                    "updatedAt" to FieldValue.serverTimestamp()
                                ),
                                SetOptions.merge()
                            ).await()
                        status = "ထုတ်ပြန်ပြီးပြီ — ကလေးဖုန်းက နောက် heartbeat တွင် စစ်မည်။"
                    } catch (_: Exception) {
                        status = "ထုတ်ပြန်၍ မရပါ · ပြန်စမ်းပါ"
                    }
                }
            }) { Text("Update ထုတ်ပြန်ရန်") }
            status?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        }
    }
}
