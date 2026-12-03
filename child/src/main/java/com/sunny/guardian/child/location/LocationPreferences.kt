package com.sunny.guardian.child.location

import android.content.Context
import com.google.firebase.firestore.GeoPoint
import com.sunny.guardian.child.FamilyPreferences
import java.util.UUID

object LocationPreferences {

    private const val PREFS = "guardian_location_prefs"
    private const val KEY_ENABLED = "location_sharing_enabled"

    private const val KEY_SESSION = "location_sharing_session"

    fun sharingSession(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_SESSION, "initial") ?: "initial"

    fun isEnabled(context: Context): Boolean {
        return context.getSharedPreferences(
            PREFS,
            Context.MODE_PRIVATE
        ).getBoolean(KEY_ENABLED, false)
    }

    fun setEnabled(
        context: Context,
        enabled: Boolean
    ) {
        val preferences = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val edit = preferences.edit().putBoolean(KEY_ENABLED, enabled)
        if (enabled && !preferences.getBoolean(KEY_ENABLED, false)) {
            edit.putString(KEY_SESSION, UUID.randomUUID().toString())
        }
        edit.apply()
    }

    internal fun saveSosLocation(context: Context, familyId: String, lat: Double, lng: Double) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("sos_location_family", familyId)
            .putString("sos_location_lat", lat.toString())
            .putString("sos_location_lng", lng.toString())
            .apply()
    }

    internal fun latestSosLocation(context: Context, familyId: String): GeoPoint? {
        val preferences = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (preferences.getString("sos_location_family", null) != familyId) return null
        val lat = preferences.getString("sos_location_lat", null)?.toDoubleOrNull() ?: return null
        val lng = preferences.getString("sos_location_lng", null)?.toDoubleOrNull() ?: return null
        return GeoPoint(lat, lng)
    }

    data class LastFix(val lat: Double, val lng: Double, val timeMs: Long, val moving: Boolean)

    fun lastFix(context: Context): LastFix? {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val lat = prefs.getString("last_fix_lat", null)?.toDoubleOrNull() ?: return null
        val lng = prefs.getString("last_fix_lng", null)?.toDoubleOrNull() ?: return null
        val timeMs = prefs.getLong("last_fix_time", 0L)
        if (timeMs <= 0L) return null
        return LastFix(lat, lng, timeMs, prefs.getBoolean("last_fix_moving", false))
    }

    fun saveLastFix(context: Context, lat: Double, lng: Double, timeMs: Long, moving: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("last_fix_lat", lat.toString())
            .putString("last_fix_lng", lng.toString())
            .putLong("last_fix_time", timeMs)
            .putBoolean("last_fix_moving", moving)
            .apply()
    }

    fun getFamilyId(context: Context): String? {
        val familyId = FamilyPreferences.getFamilyId(context)

        return familyId?.takeIf {
            it.isNotBlank() &&
                it != "REPLACE_WITH_FAMILY_ID"
        }
    }
}
