package com.sunny.guardian.core.models

import com.google.firebase.Timestamp
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.PropertyName

/**
 * Family information.
 *
 * Firestore:
 * families/{familyId}
 */
@IgnoreExtraProperties
data class Family(
    @get:PropertyName("familyId")
    @set:PropertyName("familyId")
    var familyId: String = "",

    @get:PropertyName("parentUid")
    @set:PropertyName("parentUid")
    var parentUid: String = "",

    @get:PropertyName("childDeviceId")
    @set:PropertyName("childDeviceId")
    var childDeviceId: String = ""
)

/**
 * Child device information.
 */
@IgnoreExtraProperties
data class ChildDevice(

    @get:PropertyName("name")
    @set:PropertyName("name")
    var name: String = "",

    @get:PropertyName("battery")
    @set:PropertyName("battery")
    var battery: Int = 0,

    @get:PropertyName("lastSeen")
    @set:PropertyName("lastSeen")
    var lastSeen: Timestamp? = null
)

/**
 * Application usage report.
 */
@IgnoreExtraProperties
data class UsageReport(
    @get:PropertyName("date")
    @set:PropertyName("date")
    var date: String = "",

    @get:PropertyName("appPackage")
    @set:PropertyName("appPackage")
    var appPackage: String = "",

    @get:PropertyName("minutesUsed")
    @set:PropertyName("minutesUsed")
    var minutesUsed: Int = 0,

    // Daily mobile-data bytes for this app. Null when the child could
    // not measure it (older child build or usage access missing), so
    // the parent can show an honest unavailable state instead of 0.
    @get:PropertyName("mobileBytes")
    @set:PropertyName("mobileBytes")
    var mobileBytes: Long? = null
)

/**
 * Geographical location data model.
 *
 * No location tracking is implemented.
 */
@IgnoreExtraProperties
data class LocationPoint(
    @get:PropertyName("lat")
    @set:PropertyName("lat")
    var lat: Double = 0.0,

    @get:PropertyName("lng")
    @set:PropertyName("lng")
    var lng: Double = 0.0,

    @get:PropertyName("timestamp")
    @set:PropertyName("timestamp")
    var timestamp: Timestamp? = null,

    @get:PropertyName("accuracyMeters")
    @set:PropertyName("accuracyMeters")
    var accuracyMeters: Double? = null,

    // Ground speed in metres per second when the fix carried one.
    @get:PropertyName("speedMps")
    @set:PropertyName("speedMps")
    var speedMps: Double? = null
)

/**
 * Downtime schedule configuration.
 *
 * Times use 24-hour HH:mm format.
 */
@IgnoreExtraProperties
data class DowntimeSchedule(
    @get:PropertyName("enabled")
    @set:PropertyName("enabled")
    var enabled: Boolean = false,

    @get:PropertyName("startTime")
    @set:PropertyName("startTime")
    var startTime: String = "22:00",

    @get:PropertyName("endTime")
    @set:PropertyName("endTime")
    var endTime: String = "07:00"
)

/**
 * Parental control rule configuration.
 *
 * Firestore:
 * families/{familyId}/rules/current
 *
 * This model stores configuration only.
 * It does not enforce any restrictions.
 */
@IgnoreExtraProperties
data class Rule(
    @get:PropertyName("blockedApps")
    @set:PropertyName("blockedApps")
    var blockedApps: List<String> = emptyList(),

    @get:PropertyName("dailyLimitMinutes")
    @set:PropertyName("dailyLimitMinutes")
    var dailyLimitMinutes: Int = 0,

    @get:PropertyName("downtimeSchedule")
    @set:PropertyName("downtimeSchedule")
    var downtimeSchedule: DowntimeSchedule = DowntimeSchedule()
)
