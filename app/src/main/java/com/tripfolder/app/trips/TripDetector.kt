package com.tripfolder.app.trips

import android.content.Context
import com.tripfolder.app.data.Home
import com.tripfolder.app.data.Store
import com.tripfolder.app.data.Trip
import com.tripfolder.app.data.TripSource
import com.tripfolder.app.media.LatLng
import com.tripfolder.app.media.Media
import com.tripfolder.app.media.MediaRepo
import com.tripfolder.app.media.Places
import java.time.Instant
import java.time.ZoneId
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.round
import kotlin.math.sin
import kotlin.math.sqrt

object TripDetector {
    /** Photos farther than this from home count as "away". */
    const val AWAY_KM = 50.0
    private const val MAX_GAP_MS = 48L * 3600_000   // a 2-day gap with no away photos splits trips
    private const val MIN_PHOTOS = 8
    private const val PAD_MS = 3600_000L

    data class Located(val media: Media, val at: LatLng)

    fun distanceKm(a: LatLng, b: LatLng): Double {
        val r = 6371.0
        val dLat = Math.toRadians(b.lat - a.lat)
        val dLng = Math.toRadians(b.lng - a.lng)
        val h = sin(dLat / 2).pow(2) +
            cos(Math.toRadians(a.lat)) * cos(Math.toRadians(b.lat)) * sin(dLng / 2).pow(2)
        return 2 * r * asin(sqrt(h))
    }

    /** Home = the ~20 km cell where photos were taken on the most different days. */
    fun inferHome(points: List<Located>): LatLng? {
        if (points.isEmpty()) return null
        val zone = ZoneId.systemDefault()
        val cells = points.groupBy { "${round(it.at.lat * 5) / 5},${round(it.at.lng * 5) / 5}" }
        val best = cells.maxByOrNull { (_, pts) ->
            pts.map { Instant.ofEpochMilli(it.media.takenMs).atZone(zone).toLocalDate() }.distinct().size
        } ?: return null
        val pts = best.value
        return LatLng(pts.map { it.at.lat }.average(), pts.map { it.at.lng }.average())
    }

    /**
     * One pass over the whole library: read GPS from every photo, work out home if
     * needed, then group runs of "away" photos into trips.
     */
    suspend fun scanPastTrips(context: Context, onProgress: (done: Int, total: Int) -> Unit): Int {
        val photos = MediaRepo.allPhotos(context)
        val located = ArrayList<Located>()
        photos.forEachIndexed { i, m ->
            MediaRepo.location(context, m)?.let { located += Located(m, it) }
            if (i % 50 == 0) onProgress(i, photos.size)
        }
        onProgress(photos.size, photos.size)

        var home = Store.state.value.home
        if (home == null) {
            val guess = inferHome(located) ?: return 0
            home = Home(guess.lat, guess.lng, Places.city(context, guess))
            Store.update { it.copy(home = home) }
        }
        val homePt = LatLng(home.lat, home.lng)

        val groups = mutableListOf<MutableList<Located>>()
        var current = mutableListOf<Located>()
        for (p in located) {
            val away = distanceKm(p.at, homePt) > AWAY_KM
            val last = current.lastOrNull()
            if (!away || (last != null && p.media.takenMs - last.media.takenMs > MAX_GAP_MS)) {
                if (current.isNotEmpty()) groups += current
                current = mutableListOf()
            }
            if (away) current += p
        }
        if (current.isNotEmpty()) groups += current

        val existing = Store.state.value.trips
        val newTrips = groups
            .filter { it.size >= MIN_PHOTOS }
            .map { g -> g.first().media.takenMs - PAD_MS to g.last().media.takenMs + PAD_MS to g }
            .filter { (range, _) -> existing.none { overlaps(it, range.first, range.second) } }
            .map { (range, g) ->
                Trip(
                    name = tripName(context, g.map { it.at }),
                    startMs = range.first,
                    endMs = range.second,
                    source = TripSource.PAST,
                )
            }
        Store.update { s -> s.copy(trips = s.trips + newTrips, pastScanDone = true) }
        return newTrips.size
    }

    private fun overlaps(t: Trip, start: Long, end: Long): Boolean {
        val tEnd = t.endMs ?: Long.MAX_VALUE
        return t.startMs < end && start < tEnd
    }

    /** "Manali Trip", or "Goa & Gokarna Trip" when two places stand out. */
    fun tripName(context: Context, points: List<LatLng>): String {
        if (points.isEmpty()) return "Trip"
        val step = maxOf(1, points.size / 12)
        val names = points.filterIndexed { i, _ -> i % step == 0 }
            .mapNotNull { Places.city(context, it) }
        val ranked = names.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }
        return when {
            ranked.isEmpty() -> "Trip"
            ranked.size > 1 && ranked[1].value * 3 >= ranked[0].value -> "${ranked[0].key} & ${ranked[1].key} Trip"
            else -> "${ranked[0].key} Trip"
        }
    }

    data class AwaySuggestion(val place: String, val startMs: Long)

    /**
     * Backup trip detection that needs no location permission: if the newest photos
     * (last 3 days) were taken far from home and no trip is running, suggest one,
     * starting from the first away photo so nothing is missed.
     */
    fun checkRecentAway(context: Context): AwaySuggestion? {
        val s = Store.state.value
        val home = s.home ?: return null
        if (s.activeTrip != null || System.currentTimeMillis() < s.awayPromptSnoozedUntil) return null
        val since = System.currentTimeMillis() - 3 * 24 * 3600_000L
        val recent = MediaRepo.inWindow(context, since, null).filterNot { it.isVideo }.takeLast(40)
        val homePt = LatLng(home.lat, home.lng)
        val located = recent.mapNotNull { m -> MediaRepo.location(context, m)?.let { Located(m, it) } }
        val newest = located.lastOrNull() ?: return null
        if (distanceKm(newest.at, homePt) <= AWAY_KM) return null
        // Walk back to the first photo of this away streak.
        val streak = located.takeLastWhile { distanceKm(it.at, homePt) > AWAY_KM }
        val alreadyCovered = s.trips.any { overlaps(it, streak.first().media.takenMs, newest.media.takenMs) }
        if (alreadyCovered) return null
        val place = Places.city(context, newest.at) ?: "somewhere new"
        return AwaySuggestion(place, streak.first().media.takenMs - PAD_MS)
    }

    /** Give trips started by "you left home" a real name once they contain photos. */
    fun refreshAutoNames(context: Context) {
        Store.state.value.trips.filter { it.autoName }.forEach { t ->
            val pts = MediaRepo.inWindow(context, t.startMs, t.endMs, t.excluded)
                .filterNot { it.isVideo }.takeLast(30)
                .mapNotNull { MediaRepo.location(context, it) }
            if (pts.isNotEmpty()) {
                val name = tripName(context, pts)
                if (name != "Trip") Store.updateTrip(t.id) { it.copy(name = name, autoName = false) }
            }
        }
    }
}
