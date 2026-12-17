package com.tripfolder.app.media

import android.content.Context
import android.location.Address
import android.location.Geocoder
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.round

/** Turns coordinates into place names, with a cache so each area is looked up once. */
object Places {
    private val cache = ConcurrentHashMap<String, Address?>()

    private fun key(p: LatLng) = "${round(p.lat * 20) / 20},${round(p.lng * 20) / 20}" // ~5 km cells

    @Suppress("DEPRECATION")
    private fun lookup(context: Context, p: LatLng): Address? {
        val k = key(p)
        if (cache.containsKey(k)) return cache[k]
        val a = runCatching {
            if (!Geocoder.isPresent()) null
            else Geocoder(context, Locale.getDefault()).getFromLocation(p.lat, p.lng, 1)?.firstOrNull()
        }.getOrNull()
        // Don't cache failures (often just no internet); try again next time.
        if (a != null) cache[k] = a
        return a
    }

    /** City-level name, good for a trip title: "Manali", "Goa". */
    fun city(context: Context, p: LatLng): String? = lookup(context, p)?.let {
        it.locality ?: it.subAdminArea ?: it.adminArea ?: it.countryName
    }

    /** (city, country) for the map and stats screen. */
    fun cityCountry(context: Context, p: LatLng): Pair<String?, String?> =
        lookup(context, p)?.let { (it.locality ?: it.subAdminArea ?: it.adminArea) to it.countryName } ?: (null to null)

    /** Neighbourhood-level name, good for a day label: "Baga", "Old Manali". */
    fun area(context: Context, p: LatLng): String? = lookup(context, p)?.let {
        it.subLocality ?: it.locality ?: it.subAdminArea ?: it.adminArea
    }
}
