package com.sunny.guardian.child

import android.content.Context
import android.content.SharedPreferences

object FamilyPreferences {

    private const val PREFS_NAME = "guardian_family_prefs"
    private const val KEY_FAMILY_ID = "family_id"

    internal fun preferences(context: Context): SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun saveFamilyId(
        context: Context,
        familyId: String
    ) {
        preferences(context).edit()
            .putString(KEY_FAMILY_ID, familyId)
            .apply()
    }

    fun getFamilyId(context: Context): String? {
        return preferences(context).getString(KEY_FAMILY_ID, null)
    }

    fun clearFamilyId(context: Context) {
        preferences(context).edit()
            .remove(KEY_FAMILY_ID)
            .apply()
    }
}
