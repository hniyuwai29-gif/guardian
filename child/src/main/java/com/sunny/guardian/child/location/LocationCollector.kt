package com.sunny.guardian.child.location

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location

import androidx.core.content.ContextCompat

import com.google.android.gms.location.CurrentLocationRequest
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource

import kotlinx.coroutines.CancellationException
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

    suspend fun getLastKnownLocation(): Location? {
        return try {
            client.lastLocation.await()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
    }

    suspend fun getCurrentLocation(): Location? {

        if (!hasLocationPermission()) {
            throw SecurityException(
                "Location permission not granted"
            )
        }

        val cancellationToken = CancellationTokenSource()
        return try {
            client.getCurrentLocation(
                CurrentLocationRequest.Builder()
                    .setPriority(Priority.PRIORITY_HIGH_ACCURACY)
                    .setMaxUpdateAgeMillis(60_000)
                    .build(),
                cancellationToken.token
            ).await()
        } finally {
            cancellationToken.cancel()
        }
    }
}
