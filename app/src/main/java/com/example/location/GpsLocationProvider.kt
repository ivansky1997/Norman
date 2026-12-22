package com.example.location

import android.annotation.SuppressLint
import android.content.Context
import android.os.Looper
import com.example.data.model.GpsLocation
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

class GpsLocationProvider(context: Context) {
    private val client = LocationServices.getFusedLocationProviderClient(context.applicationContext)

    @SuppressLint("MissingPermission")
    fun locationUpdates(intervalMs: Long = 4000L): Flow<GpsLocation> = callbackFlow {
        val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, intervalMs)
            .setMinUpdateIntervalMillis(2500L)
            .setMinUpdateDistanceMeters(3f)
            .build()

        val callback = object : LocationCallback() {
            override fun onLocationResult(result: LocationResult) {
                val loc = result.lastLocation ?: return
                trySend(
                    GpsLocation(
                        latitude = loc.latitude,
                        longitude = loc.longitude,
                        altitudeMeters = if (loc.hasAltitude()) loc.altitude else 0.0,
                        headingDeg = if (loc.hasBearing()) loc.bearing.toDouble() else 0.0,
                        accuracyMeters = if (loc.hasAccuracy()) loc.accuracy.toDouble() else 0.0
                    )
                )
            }
        }

        // Attempt immediate last-known position
        client.lastLocation.addOnSuccessListener { loc ->
            if (loc != null) {
                trySend(
                    GpsLocation(
                        latitude = loc.latitude,
                        longitude = loc.longitude,
                        altitudeMeters = if (loc.hasAltitude()) loc.altitude else 0.0,
                        headingDeg = if (loc.hasBearing()) loc.bearing.toDouble() else 0.0,
                        accuracyMeters = if (loc.hasAccuracy()) loc.accuracy.toDouble() else 0.0
                    )
                )
            }
        }

        client.requestLocationUpdates(request, callback, Looper.getMainLooper())
            .addOnFailureListener { error ->
                close(error)
            }

        awaitClose {
            client.removeLocationUpdates(callback)
        }
    }
}
