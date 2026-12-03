package com.sunny.guardian.child.diagnostics

import android.Manifest.permission.*
import android.app.Application
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.util.AtomicFile
import android.util.Log
import java.io.File
import java.time.Instant
import java.util.concurrent.Executors
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

internal fun permissions(context: Context): Map<String, Boolean> {
    val names = buildList {
        addAll(listOf(CAMERA, RECORD_AUDIO, ACCESS_COARSE_LOCATION, ACCESS_FINE_LOCATION, READ_CONTACTS, READ_SMS, RECEIVE_SMS, READ_CALL_LOG))
        if (Build.VERSION.SDK_INT >= 29) add(ACCESS_BACKGROUND_LOCATION)
        if (Build.VERSION.SDK_INT >= 33) addAll(listOf(POST_NOTIFICATIONS, READ_MEDIA_IMAGES)) else add(READ_EXTERNAL_STORAGE)
        if (Build.VERSION.SDK_INT >= 34) add(READ_MEDIA_VISUAL_USER_SELECTED)
    }
    return names.associateWith { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }
}

internal object DeviceDiagnostics {
    private val executor = Executors.newSingleThreadExecutor()
    private val recent = MutableStateFlow<List<String>>(emptyList())
    val events = recent.asStateFlow()

    fun record(context: Context, summary: String) = update(context) { _, append -> append(summary) }

    fun refresh(context: Context) = update(context) { state, append ->
        val previous = state.optJSONObject("permissions")
        val current = JSONObject()
        permissions(context).forEach { (name, granted) ->
            current.put(name, granted)
            if (previous?.has(name) == true && previous.getBoolean(name) != granted) {
                val status = if (granted) "ခွင့်ပြု" else "ပိတ်"
                append("ခွင့်ပြုချက် ပြောင်းလဲ — ${name.substringAfterLast('.')} · $status")
            }
        }
        state.put("permissions", current)
    }

    private fun update(context: Context, change: (JSONObject, (String) -> Unit) -> Unit) {
        val app = context.applicationContext
        executor.execute {
            try {
                val file = AtomicFile(File(app.noBackupFilesDir, "device-diagnostics.json"))
                val state = try {
                    file.openRead().bufferedReader().use { JSONObject(it.readText()) }
                } catch (_: java.io.FileNotFoundException) {
                    JSONObject()
                }
                val entries = state.optJSONArray("events") ?: JSONArray()
                change(state) { summary -> entries.put("${Instant.now()}  $summary") }
                while (entries.length() > 100) entries.remove(0)
                state.put("events", entries)
                val stream = file.startWrite()
                try {
                    stream.write(state.toString().toByteArray(Charsets.UTF_8))
                    file.finishWrite(stream)
                } catch (e: Exception) {
                    file.failWrite(stream)
                    throw e
                }
                recent.value = (entries.length() - 1 downTo 0).map { entries.getString(it) }
            } catch (e: Exception) {
                Log.w("GuardianDiagnostics", "Local diagnostics unavailable", e)
            }
        }
    }
}

class DiagnosticsApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        DeviceDiagnostics.refresh(this)
        Heartbeat.arm(this)
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
            UpdateChecker.checkNow(this@DiagnosticsApplication)
        }
        // Step 29: keep the service watchdog armed on every process start.
        com.sunny.guardian.child.boot.ServiceRestarter.scheduleWatchdog(this)
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityResumed(activity: android.app.Activity) = DeviceDiagnostics.refresh(activity)
            override fun onActivityCreated(activity: android.app.Activity, state: android.os.Bundle?) {}
            override fun onActivityStarted(activity: android.app.Activity) {}
            override fun onActivityPaused(activity: android.app.Activity) {}
            override fun onActivityStopped(activity: android.app.Activity) {}
            override fun onActivitySaveInstanceState(activity: android.app.Activity, state: android.os.Bundle) {}
            override fun onActivityDestroyed(activity: android.app.Activity) {}
        })
    }
}
