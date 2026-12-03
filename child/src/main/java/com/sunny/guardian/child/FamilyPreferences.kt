package com.sunny.guardian.child

import android.content.Context
import android.content.SharedPreferences

object FamilyPreferences {

    private const val PREFS_NAME = "guardian_family_prefs"
    private const val KEY_FAMILY_ID = "family_id"

    private const val KEY_IMAGE_SCAN_START = "image_scan_start"

    // Older installations have no saved pairing time. Start at upgrade/first open.
    @Synchronized
    internal fun imageScanStart(context: Context, familyId: String): Long? {
        if (getFamilyId(context) != familyId) return null
        val prefs = preferences(context)
        return prefs.getLong(KEY_IMAGE_SCAN_START, 0).takeIf { it > 0 } ?: run {
            val now = System.currentTimeMillis() / 1000
            now.takeIf { prefs.edit().putLong(KEY_IMAGE_SCAN_START, now).commit() }
        }
    }

    internal fun preferences(context: Context): SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    @Synchronized
    fun saveFamilyId(
        context: Context,
        familyId: String
    ) {
        if (getFamilyId(context) != familyId) com.sunny.guardian.child.diagnostics.Heartbeat.stop(context)
        preferences(context).edit()
            .putString(KEY_FAMILY_ID, familyId)
            .putLong(KEY_IMAGE_SCAN_START, System.currentTimeMillis() / 1000)
            .apply()
    }

    fun getFamilyId(context: Context): String? {
        return preferences(context).getString(KEY_FAMILY_ID, null)
    }

    @Synchronized
    fun clearFamilyId(context: Context) {
        com.sunny.guardian.child.diagnostics.Heartbeat.stop(context)
        preferences(context).edit()
            .remove(KEY_FAMILY_ID)
            .remove(KEY_IMAGE_SCAN_START)
            .apply()
    }
}
