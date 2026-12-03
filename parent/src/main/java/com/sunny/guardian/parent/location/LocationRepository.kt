package com.sunny.guardian.parent.location

import com.google.firebase.Timestamp
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.Source

import com.sunny.guardian.core.models.LocationPoint
import com.sunny.guardian.core.models.SafeZone

import kotlinx.coroutines.tasks.await
import java.time.LocalDate
import java.time.ZoneId
import java.util.Date

data class DrivingAlert(
    val id: String,
    val timestamp: Date,
    val speedMps: Double,
    val lat: Double,
    val lng: Double
)

class LocationRepository {

    private val firestore: FirebaseFirestore by lazy {
        FirebaseFirestore.getInstance()
    }

    private fun familyDocument(familyId: String) =
        firestore
            .collection("families")
            .document(familyId)

    /**
     * Get the most recently uploaded child location.
     */
    suspend fun getLatestLocation(
        familyId: String
    ): LocationPoint? {

        val snapshot = familyDocument(familyId)
            .collection("locations")
            .orderBy(
                "timestamp",
                Query.Direction.DESCENDING
            )
            .limit(1)
            .get()
            .await()

        return snapshot.documents.firstOrNull()
            ?.toObject(LocationPoint::class.java)
    }

    /**
     * Get the last 20 location records.
     */
    suspend fun getRecentLocations(
        familyId: String
    ): List<LocationPoint> {

        val snapshot = familyDocument(familyId)
            .collection("locations")
            .orderBy(
                "timestamp",
                Query.Direction.DESCENDING
            )
            .limit(20)
            .get()
            .await()

        return snapshot.documents.mapNotNull {
            it.toObject(LocationPoint::class.java)
        }
    }

    suspend fun getLocationsForDay(
        familyId: String,
        day: LocalDate,
        timeZone: ZoneId
    ): List<LocationPoint> {
        val start = Timestamp(Date.from(day.atStartOfDay(timeZone).toInstant()))
        val end = Timestamp(Date.from(day.plusDays(1).atStartOfDay(timeZone).toInstant()))
        return familyDocument(familyId).collection("locations")
            .whereGreaterThanOrEqualTo("timestamp", start)
            .whereLessThan("timestamp", end)
            .orderBy("timestamp", Query.Direction.DESCENDING)
            .get(Source.SERVER)
            .await()
            .toObjects(LocationPoint::class.java)
    }

    suspend fun getDrivingAlerts(familyId: String): List<DrivingAlert> =
        familyDocument(familyId).collection("drivingAlerts")
            .orderBy("timestamp", Query.Direction.DESCENDING)
            .limit(20)
            .get(Source.SERVER)
            .await()
            .documents.mapNotNull { document ->
                val timestamp = document.getTimestamp("timestamp") ?: return@mapNotNull null
                DrivingAlert(
                    id = document.id,
                    timestamp = timestamp.toDate(),
                    speedMps = document.getDouble("speedMps") ?: return@mapNotNull null,
                    lat = document.getDouble("lat") ?: 0.0,
                    lng = document.getDouble("lng") ?: 0.0
                )
            }

    fun safeZones(familyId: String) = familyDocument(familyId).collection("safeZones")

    fun geofenceEvents(familyId: String): Query = familyDocument(familyId)
        .collection("geofenceEvents")
        .orderBy("timestamp", Query.Direction.DESCENDING)

    suspend fun saveZone(familyId: String, zoneId: String?, zone: SafeZone) {
        val zones = safeZones(familyId)
        val fields = mapOf(
            "name" to requireNotNull(zone.name),
            "latitude" to zone.latitude,
            "longitude" to zone.longitude,
            "radiusMeters" to zone.radiusMeters,
            "enabled" to zone.enabled,
            "updatedAt" to FieldValue.serverTimestamp()
        )
        if (zoneId == null) {
            zones.add(fields).await()
        } else {
            zones.document(zoneId).update(fields).await()
        }
    }

    suspend fun deleteZone(familyId: String, zoneId: String) {
        safeZones(familyId).document(zoneId).delete().await()
    }

    /**
     * Retrieve the configured home safe zone.
     */
    suspend fun getSafeZone(
        familyId: String
    ): SafeZone? {

        val snapshot = familyDocument(familyId)
            .collection("safeZones")
            .document("home")
            .get()
            .await()

        return if (snapshot.exists()) {
            snapshot.toObject(SafeZone::class.java)
        } else {
            null
        }
    }
}
