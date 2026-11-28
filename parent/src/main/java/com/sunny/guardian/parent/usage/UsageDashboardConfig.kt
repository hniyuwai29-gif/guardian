package com.sunny.guardian.parent.usage

import android.content.Context

import com.sunny.guardian.parent.FamilyPreferences

object UsageDashboardConfig {

    const val FAMILY_ID_PLACEHOLDER =
        "REPLACE_WITH_FAMILY_ID"

    const val REFRESH_INTERVAL_MILLIS =
        60L * 60L * 1000L

    fun getFamilyId(context: Context): String {
        return FamilyPreferences.getFamilyId(context)
            ?: FAMILY_ID_PLACEHOLDER
    }
}
