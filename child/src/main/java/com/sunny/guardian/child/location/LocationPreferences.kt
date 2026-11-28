package com.sunny.guardian.child.location

import android.content.Context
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

    fun getFamilyId(context: Context): String? {
        val familyId = FamilyPreferences.getFamilyId(context)

        return familyId?.takeIf {
            it.isNotBlank() &&
                it != "REPLACE_WITH_FAMILY_ID"
        }
    }
}
