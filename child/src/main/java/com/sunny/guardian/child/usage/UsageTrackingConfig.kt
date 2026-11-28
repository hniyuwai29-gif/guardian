package com.sunny.guardian.child.usage

import android.content.Context

import com.sunny.guardian.child.FamilyPreferences

object UsageTrackingConfig {

    const val FAMILY_ID_PLACEHOLDER =
        "REPLACE_WITH_FAMILY_ID"

    const val WORK_NAME =
        "guardian_usage_upload"

    const val UPLOAD_INTERVAL_MINUTES = 15L

    const val NOTIFICATION_CHANNEL_ID =
        "guardian_usage_tracking"

    const val NOTIFICATION_ID = 3001

    const val ACTION_STOP =
        "com.sunny.guardian.child.action.STOP_USAGE_SERVICE"

    const val WORK_INPUT_FAMILY_ID =
        "family_id"

    fun getFamilyId(context: Context): String? {
        return FamilyPreferences.getFamilyId(context)
    }
}
