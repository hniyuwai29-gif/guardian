package com.sunny.guardian.child.communications

import android.Manifest
import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.ContactsContract.PhoneLookup
import android.telecom.Call
import android.telecom.CallScreeningService
import android.telephony.PhoneNumberUtils
import androidx.annotation.RequiresApi
import com.google.firebase.Timestamp
import com.sunny.guardian.child.FamilyPreferences
import com.sunny.guardian.child.parity.CallFilterPolicy
import com.sunny.guardian.core.firebase.FirebaseServices
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import java.util.Date

internal object CallScreeningRole {

    fun isHeld(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < 29) return false
        val manager = context.getSystemService(RoleManager::class.java) ?: return false
        return manager.isRoleHeld(RoleManager.ROLE_CALL_SCREENING)
    }

    fun isAvailable(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < 29) return false
        val manager = context.getSystemService(RoleManager::class.java) ?: return false
        return manager.isRoleAvailable(RoleManager.ROLE_CALL_SCREENING)
    }

    fun requestIntent(context: Context): Intent? {
        if (!isAvailable(context)) return null
        return context.getSystemService(RoleManager::class.java)
            ?.createRequestRoleIntent(RoleManager.ROLE_CALL_SCREENING)
    }
}

/**
 * Enforces the parent-written settings/callFilter on incoming calls.
 * Blocked calls do not ring, are skipped in the phone call log, and are
 * written to the family's calls collection (direction "blocked") so the
 * parent sees the number and time. The decision reads the local
 * FilterSettingsStore cache, so it never waits on the network.
 */
@RequiresApi(Build.VERSION_CODES.Q)
class GuardianCallScreeningService : CallScreeningService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        FilterSettingsStore.startListening(this)
    }

    override fun onScreenCall(details: Call.Details) {
        val number = details.handle?.schemeSpecificPart
        val block = try {
            val emergency = number != null && try {
                PhoneNumberUtils.isEmergencyNumber(number)
            } catch (_: Exception) {
                false
            }
            val filter = FilterSettingsStore.callFilter(this)
            !emergency &&
                details.callDirection == Call.Details.DIRECTION_INCOMING &&
                CallFilterPolicy.shouldBlock(filter.mode, filter.numbers, number)
        } catch (_: Exception) {
            false
        }

        if (!block) {
            respondToCall(details, CallResponse.Builder().build())
            return
        }
        respondToCall(
            details,
            CallResponse.Builder()
                .setDisallowCall(true)
                .setRejectCall(true)
                .setSkipCallLog(true)
                .setSkipNotification(true)
                .build()
        )
        logBlocked(number.orEmpty(), details.creationTimeMillis)
    }

    private fun logBlocked(number: String, at: Long) {
        val familyId = FamilyPreferences.getFamilyId(this)?.takeIf { it.isNotBlank() } ?: return
        scope.launch {
            try {
                if (FirebaseServices.auth.currentUser == null) return@launch
                val digits = CallFilterPolicy.normalize(number).ifEmpty { "unknown" }
                FirebaseServices.firestore.collection("families").document(familyId)
                    .collection("calls").document("cs_${at}_$digits")
                    .set(
                        mapOf(
                            "address" to number,
                            "displayName" to lookupName(number),
                            "direction" to "blocked",
                            "durationSeconds" to 0,
                            "timestamp" to Timestamp(Date(at))
                        )
                    ).await()
            } catch (_: Exception) {
                // The call stays blocked; only the parent log entry is lost.
            }
        }
    }

    private fun lookupName(number: String): String {
        if (number.isBlank() || !hasPermission(this, Manifest.permission.READ_CONTACTS)) return ""
        val uri = Uri.withAppendedPath(PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number))
        return try {
            contentResolver.query(uri, arrayOf(PhoneLookup.DISPLAY_NAME), null, null, null)
                ?.use { if (it.moveToFirst()) it.getString(0).orEmpty() else "" }.orEmpty()
        } catch (_: Exception) {
            ""
        }
    }
}
