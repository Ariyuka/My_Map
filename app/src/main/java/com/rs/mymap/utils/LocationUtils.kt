package com.rs.mymap.utils

import android.annotation.SuppressLint
import android.content.Context
import android.location.Geocoder
import android.location.Location
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.maps.model.LatLng
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.util.Locale

object LocationUtils {
    @SuppressLint("MissingPermission")
    suspend fun getCurrentLocation(context: Context): LatLng? = withContext(Dispatchers.IO) {
        val fusedLocationClient = LocationServices.getFusedLocationProviderClient(context)
        return@withContext try {
            // Try last location first for speed
            val lastLocation: Location? = fusedLocationClient.lastLocation.await()
            if (lastLocation != null && (System.currentTimeMillis() - lastLocation.time) < 60000) {
                LatLng(lastLocation.latitude, lastLocation.longitude)
            } else {
                // Request fresh location if last is old or null
                val result = fusedLocationClient.getCurrentLocation(
                    Priority.PRIORITY_HIGH_ACCURACY,
                    null
                ).await()
                result?.let { LatLng(it.latitude, it.longitude) }
            }
        } catch (e: Exception) {
            null
        }
    }

    suspend fun getLatLngFromAddress(context: Context, address: String): LatLng? = withContext(Dispatchers.IO) {
        if (address.isBlank()) return@withContext null
        val geocoder = Geocoder(context, Locale.getDefault())
        return@withContext try {
            @Suppress("DEPRECATION")
            val results = geocoder.getFromLocationName(address, 1)
            if (results?.isNotEmpty() == true) {
                LatLng(results[0].latitude, results[0].longitude)
            } else null
        } catch (e: Exception) {
            null
        }
    }

    suspend fun getAddressFromLatLng(context: Context, latLng: LatLng): String = withContext(Dispatchers.IO) {
        val geocoder = Geocoder(context, Locale.getDefault())
        return@withContext try {
            @Suppress("DEPRECATION")
            val results = geocoder.getFromLocation(latLng.latitude, latLng.longitude, 1)
            if (results?.isNotEmpty() == true) {
                results[0].getAddressLine(0) ?: "Lokasi Terpilih"
            } else "Lokasi Terpilih"
        } catch (e: Exception) {
            "Lokasi Terpilih"
        }
    }
}
