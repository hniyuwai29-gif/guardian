package com.sunny.guardian.parent.location

import com.google.firebase.Timestamp
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Query

import com.sunny.guardian.core.models.LocationPoint
import com.sunny.guardian.core.models.SafeZone

import kotlinx.coroutines.tasks.await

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

    /**
     * Save or update the family's home safe zone.
     */
    suspend fun saveSafeZone(
        familyId: String,
        latitude: Double,
        longitude: Double,
        radiusMeters: Double
    ) {

        require(latitude in -90.0..90.0) {
            "Invalid latitude"
        }

        require(longitude in -180.0..180.0) {
            "Invalid longitude"
        }

        require(radiusMeters in 50.0..10000.0) {
            "Safe Zone radius must be between 50 and 10000 meters"
        }

        val safeZone = SafeZone(
            latitude = latitude,
            longitude = longitude,
            radiusMeters = radiusMeters,
            enabled = true,
            updatedAt = Timestamp.now()
        )

        familyDocument(familyId)
            .collection("safeZones")
            .document("home")
            .set(safeZone)
            .await()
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
