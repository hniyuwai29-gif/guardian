package com.sunny.guardian.child.location

import android.content.Context
import com.sunny.guardian.child.FamilyPreferences

object LocationPreferences {

    private const val PREFS = "guardian_location_prefs"
    private const val KEY_ENABLED = "location_sharing_enabled"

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
        context.getSharedPreferences(
            PREFS,
            Context.MODE_PRIVATE
        ).edit()
            .putBoolean(KEY_ENABLED, enabled)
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
