package com.sunny.guardian.parent

import android.content.Context

object FamilyPreferences {

    private const val PREFS_NAME = "guardian_family_prefs"
    private const val KEY_FAMILY_ID = "family_id"

    fun saveFamilyId(
        context: Context,
        familyId: String
    ) {
        context.getSharedPreferences(
            PREFS_NAME,
            Context.MODE_PRIVATE
        ).edit()
            .putString(KEY_FAMILY_ID, familyId)
            .apply()
    }

    fun getFamilyId(context: Context): String? {
        return context.getSharedPreferences(
            PREFS_NAME,
            Context.MODE_PRIVATE
        ).getString(KEY_FAMILY_ID, null)
    }

    fun clearFamilyId(context: Context) {
        context.getSharedPreferences(
            PREFS_NAME,
            Context.MODE_PRIVATE
        ).edit()
            .remove(KEY_FAMILY_ID)
            .apply()
    }
}
