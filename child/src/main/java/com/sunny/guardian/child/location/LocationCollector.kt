package com.sunny.guardian.child.location

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager

import androidx.core.content.ContextCompat

import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource

import com.google.firebase.Timestamp

import com.sunny.guardian.core.models.LocationPoint

import kotlinx.coroutines.tasks.await

class LocationCollector(
    private val context: Context
) {

    private val client =
        LocationServices.getFusedLocationProviderClient(context)

    fun hasLocationPermission(): Boolean {

        val fine = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED

        val coarse = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED

        return fine || coarse
    }

    fun hasBackgroundPermission(): Boolean {

        if (android.os.Build.VERSION.SDK_INT < 29) {
            return hasLocationPermission()
        }

        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_BACKGROUND_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
    }

    suspend fun getCurrentPoint(): LocationPoint? {

        if (!hasLocationPermission()) {
            throw SecurityException(
                "Location permission not granted"
            )
        }

        val cancellationToken =
            CancellationTokenSource()

        val location = client.getCurrentLocation(
            Priority.PRIORITY_BALANCED_POWER_ACCURACY,
            cancellationToken.token
        ).await()

        if (location == null) {
            return null
        }

        return LocationPoint(
            lat = location.latitude,
            lng = location.longitude,
            timestamp = Timestamp.now()
        )
    }
}
