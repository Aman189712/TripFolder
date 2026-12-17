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

    data class ScanResult(val found: Int, val suggested: Int, val photosWithLocation: Int, val photos: Int)

    /**
     * One pass over the whole library.
     *  1. Photos with GPS: runs of photos taken far from home become trips.
     *  2. Everything else: days with far more photos than usual become
     *     "Did you travel on these dates?" suggestions. This works with no
     *     location data at all.
     */
    suspend fun scanPastTrips(context: Context, onProgress: (done: Int, total: Int) -> Unit): ScanResult {
        val photos = MediaRepo.allPhotos(context)
        val located = ArrayList<Located>()
        photos.forEachIndexed { i, m ->
            MediaRepo.location(context, m)?.let { located += Located(m, it) }
            if (i % 50 == 0) onProgress(i, photos.size)
        }
        onProgress(photos.size, photos.size)

        var home = Store.state.value.home
        if (home == null && located.size >= 20) {
            inferHome(located)?.let { guess ->
                home = Home(guess.lat, guess.lng, Places.city(context, guess))
                Store.update { it.copy(home = home) }
            }
        }

        val state = Store.state.value
        val taken = state.trips.map { it.startMs to (it.endMs ?: Long.MAX_VALUE) }.toMutableList()
        // Dates the user deleted or said "not a trip" to: never suggest anything overlapping them again.
        val dismissedRanges = state.dismissed.mapNotNull { k ->
            k.split("-").takeIf { it.size == 2 }?.let { (x, y) -> x.toLongOrNull()?.let { a -> y.toLongOrNull()?.let { b -> a to b } } }
        }
        fun free(a: Long, b: Long) = taken.none { (s, e) -> s < b && a < e } && dismissedRanges.none { (s, e) -> s < b && a < e }

        // 1. GPS trips.
        val gpsTrips = ArrayList<Trip>()
        home?.let { h ->
            val homePt = LatLng(h.lat, h.lng)
            val groups = mutableListOf<MutableList<Located>>()
            var current = mutableListOf<Located>()
            for (p in located.filter { it.media.hasTakenDate }) {
                val away = distanceKm(p.at, homePt) > AWAY_KM
                val last = current.lastOrNull()
                if (!away || (last != null && p.media.takenMs - last.media.takenMs > MAX_GAP_MS)) {
                    if (current.isNotEmpty()) groups += current
                    current = mutableListOf()
                }
                if (away) current += p
            }
            if (current.isNotEmpty()) groups += current
            groups.filter { it.size >= MIN_PHOTOS }.forEach { g ->
                val a = g.first().media.takenMs - PAD_MS
                val b = g.last().media.takenMs + PAD_MS
                if (free(a, b)) {
                    gpsTrips += Trip(name = tripName(context, g.map { it.at }), startMs = a, endMs = b, source = TripSource.PAST)
                    taken += a to b
                }
            }
        }

        // 2. Photo-burst suggestions.
        val homePt = home?.let { LatLng(it.lat, it.lng) }
        val locById = located.associate { it.media.id to it.at }
        val suggestions = burstRanges(photos).mapNotNull { (a, b) ->
            if (!free(a, b)) return@mapNotNull null
            // If location tags in this burst say "at home", it was an event at home, not a trip.
            if (homePt != null) {
                val pts = photos.filter { it.takenMs in a..b }.mapNotNull { locById[it.id] }
                if (pts.size >= 3 && pts.count { distanceKm(it, homePt) <= AWAY_KM } * 2 > pts.size) return@mapNotNull null
            }
            taken += a to b
            Trip(name = "Trip · ${rangeLabel(a, b)}", startMs = a, endMs = b, source = TripSource.PAST, suggested = true)
        }

        Store.update { s -> s.copy(trips = s.trips + gpsTrips + suggestions, pastScanDone = true) }
        return ScanResult(gpsTrips.size, suggestions.size, located.size, photos.size)
    }

    /** Photos taken before 4 a.m. count as the day before. */
    private fun dayOf(ms: Long) = Instant.ofEpochMilli(ms - 4 * 3600_000L).atZone(ZoneId.systemDefault()).toLocalDate()

    /**
     * Days where the user took far more photos than on a normal day, merged into
     * ranges (a one-day quiet gap is allowed inside a trip).
     */
    fun burstRanges(all: List<Media>): List<Pair<Long, Long>> {
        // Files with no real "date taken" (common after restoring a backup) would all pile up
        // on the day they were copied, so leave them out.
        val photos = all.filter { it.hasTakenDate }
        val byDay = photos.groupBy { dayOf(it.takenMs) }.filterValues { !looksLikeImport(it) }
        if (byDay.size < 7) return emptyList() // not enough history to know what "normal" is
        val sorted = byDay.values.map { it.size }.sorted()
        val median = sorted[sorted.size / 2]
        val threshold = maxOf(15, median * 3)
        val hot = byDay.filter { it.value.size >= threshold }.keys.sorted()

        val ranges = mutableListOf<MutableList<java.time.LocalDate>>()
        for (d in hot) {
            val last = ranges.lastOrNull()?.last()
            if (last != null && java.time.temporal.ChronoUnit.DAYS.between(last, d) <= 2) ranges.last() += d
            else ranges += mutableListOf(d)
        }
        return ranges
            .filter { r -> r.size >= 2 || byDay.getValue(r.first()).size >= 40 }
            .map { r ->
                val inRange = r.first()..r.last()
                val media = byDay.filterKeys { it in inRange }.values.flatten()
                media.minOf { it.takenMs } - PAD_MS to media.maxOf { it.takenMs } + PAD_MS
            }
    }

    /**
     * A day where a big share of the photos were "taken" within the same few minutes
     * is almost certainly a backup restore or a bulk copy, not a day out.
     */
    private fun looksLikeImport(day: List<Media>): Boolean {
        if (day.size < 80) return false
        val times = day.map { it.takenMs }.sorted()
        val window = 10 * 60_000L
        var best = 0; var j = 0
        for (i in times.indices) {
            while (times[i] - times[j] > window) j++
            best = maxOf(best, i - j + 1)
        }
        return best >= 150 || best * 10 >= day.size * 6
    }

    fun rangeLabel(a: Long, b: Long): String {
        val f = java.time.format.DateTimeFormatter.ofPattern("d MMM")
        val fy = java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy")
        val da = dayOf(a + PAD_MS); val db = dayOf(b - PAD_MS)
        return if (da == db) da.format(fy) else "${da.format(f)} – ${db.format(fy)}"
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
        // Skip undated files: restored backups would look like "photos taken today, far away".
        val recent = MediaRepo.inWindow(context, since, null).filter { !it.isVideo && it.hasTakenDate }.takeLast(40)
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

    /**
     * Work out where each finished trip was (centre point, city, country) from its
     * photos' locations, once. Used by the travel map and stats.
     */
    fun refreshTripGeo(context: Context) {
        val now = System.currentTimeMillis()
        Store.state.value.trips
            .filter { !it.geoChecked && !it.isFolder && !it.suggested && !it.isRunning(now) && !it.isUpcoming(now) }
            .forEach { t ->
                val photos = MediaRepo.forTrip(context, t).filterNot { it.isVideo }
                val step = maxOf(1, photos.size / 30)
                val pts = photos.filterIndexed { i, _ -> i % step == 0 }.mapNotNull { MediaRepo.location(context, it) }
                    .ifEmpty { t.track.map { LatLng(it.lat, it.lng) } } // photos untagged: use where the phone was
                if (pts.isEmpty()) {
                    Store.updateTrip(t.id) { it.copy(geoChecked = true) }
                    return@forEach
                }
                // Median is robust to the odd photo taken at the airport back home.
                val lat = pts.map { it.lat }.sorted()[pts.size / 2]
                val lng = pts.map { it.lng }.sorted()[pts.size / 2]
                val (city, country) = Places.cityCountry(context, LatLng(lat, lng))
                if (country == null) return@forEach // probably offline; try again next time
                Store.updateTrip(t.id) {
                    if (it.placeManual) it
                    else it.copy(centerLat = lat, centerLng = lng, city = city, country = country, geoChecked = true,
                        name = if (it.autoName && city != null) "$city Trip" else it.name,
                        autoName = if (city != null) false else it.autoName)
                }
            }
    }

    /** Give trips started by "you left home" a real name once they contain photos. */
    fun refreshAutoNames(context: Context) {
        // Finished trips get named by refreshTripGeo; this keeps running trips' names fresh.
        Store.state.value.trips.filter { it.autoName && it.isRunning() }.forEach { t ->
            val pts = MediaRepo.forTrip(context, t)
                .filterNot { it.isVideo }.takeLast(30)
                .mapNotNull { MediaRepo.location(context, it) }
                .ifEmpty { t.track.takeLast(30).map { LatLng(it.lat, it.lng) } }
            if (pts.isNotEmpty()) {
                val name = tripName(context, pts)
                if (name != "Trip") Store.updateTrip(t.id) { it.copy(name = name, autoName = false) }
            }
        }
    }
}
