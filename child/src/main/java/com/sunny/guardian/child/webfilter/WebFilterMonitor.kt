package com.sunny.guardian.child.webfilter

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.net.VpnService
import android.util.Log
import androidx.annotation.MainThread
import androidx.core.content.ContextCompat
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.ListenerRegistration
import com.sunny.guardian.child.FamilyPreferences
import com.sunny.guardian.core.firebase.FirebaseServices
import com.sunny.guardian.core.firebase.WebFilterSettings

// Keep the listener for the process lifetime, including while the VPN runs in the background.
internal object WebFilterMonitor {
    @Volatile
    var settings: WebFilterSettings? = null
        private set

    private var application: Context? = null
    private var pairing: Pair<String, String>? = null
    private var listener: ListenerRegistration? = null
    private val preferencesListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        refreshPairing()
    }
    private val authListener = FirebaseAuth.AuthStateListener { refreshPairing() }
    private val notificationReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (!WebFilterVpnService.notificationsAvailable(context)) applySettings(context)
        }
    }

    @MainThread
    fun refresh(context: Context) {
        if (application == null) {
            val auth = try {
                FirebaseServices.auth
            } catch (_: IllegalStateException) {
                return // Build without runtime Firebase configuration.
            }
            val app = context.applicationContext
            application = app
            FamilyPreferences.preferences(app).registerOnSharedPreferenceChangeListener(preferencesListener)
            auth.addAuthStateListener(authListener)
            ContextCompat.registerReceiver(app, notificationReceiver, IntentFilter().apply {
                addAction(NotificationManager.ACTION_APP_BLOCK_STATE_CHANGED)
                addAction(NotificationManager.ACTION_NOTIFICATION_CHANNEL_BLOCK_STATE_CHANGED)
            }, ContextCompat.RECEIVER_NOT_EXPORTED)
        }
        refreshPairing()
        applySettings(context)
    }

    private fun refreshPairing() {
        val app = application ?: return
        val familyId = FamilyPreferences.getFamilyId(app)?.takeIf { it.isNotBlank() }
        val uid = FirebaseServices.auth.currentUser?.uid
        val nextPairing = if (familyId != null && uid != null) familyId to uid else null
        if (pairing == nextPairing && (nextPairing == null || listener != null)) return

        pairing = nextPairing
        listener?.remove()
        listener = null
        settings = null
        applySettings(app)
        if (nextPairing == null) return

        listener = WebFilterSettings.document(nextPairing.first).addSnapshotListener { snapshot, error ->
            if (pairing != nextPairing) return@addSnapshotListener
            if (error != null) {
                listener?.remove()
                listener = null
                Log.w(TAG, "Could not read family web filter settings", error)
            }
            val previous = settings
            settings = snapshot?.let { WebFilterSettings.from(it) }
            // The VPN reads list changes directly, without resetting its tunnel.
            if ((previous?.enabled == true) != (settings?.enabled == true)) applySettings(app)
        }
    }

    private fun applySettings(context: Context) {
        val intent = Intent(context, WebFilterVpnService::class.java)
        if (settings?.enabled != true || VpnService.prepare(context) != null ||
            !WebFilterVpnService.notificationsAvailable(context)
        ) {
            context.stopService(intent)
            return
        }
        try {
            ContextCompat.startForegroundService(context, intent)
        } catch (error: IllegalStateException) {
            // Android can deny background starts. Opening Guardian retries with a visible activity.
            Log.w(TAG, "Could not start DNS VPN from the background", error)
        } catch (error: SecurityException) {
            Log.w(TAG, "Android denied DNS VPN start", error)
        }
    }

    private const val TAG = "GuardianWebFilter"
}
