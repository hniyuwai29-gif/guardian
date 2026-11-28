package com.sunny.guardian.core.models

import com.google.firebase.Timestamp
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.PropertyName

/**
 * A parent-configured safe zone. The legacy "home" document may omit its name.
 *
 * Firestore:
 * families/{familyId}/safeZones/{zoneId}
 */
@IgnoreExtraProperties
data class SafeZone(

    @get:PropertyName("latitude")
    @set:PropertyName("latitude")
    var latitude: Double = 0.0,

    @get:PropertyName("longitude")
    @set:PropertyName("longitude")
    var longitude: Double = 0.0,

    @get:PropertyName("radiusMeters")
    @set:PropertyName("radiusMeters")
    var radiusMeters: Double = 200.0,

    @get:PropertyName("enabled")
    @set:PropertyName("enabled")
    var enabled: Boolean = true,

    @get:PropertyName("updatedAt")
    @set:PropertyName("updatedAt")
    var updatedAt: Timestamp? = null,

    var name: String? = null
)
