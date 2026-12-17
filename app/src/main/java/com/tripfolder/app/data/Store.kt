package com.tripfolder.app.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/** FOLDER = a hand-made folder with no dates; it only holds photos the user added. */
/** Where the phone was at a moment during a trip (recorded by the app, not from photos). */
data class TrackPoint(val ms: Long, val lat: Double, val lng: Double)

enum class TripSource { MANUAL, LEFT_HOME, PHOTOS, PAST, FOLDER, SCHEDULED }

/**
 * A trip is just a time window. Its photos are whatever MediaStore holds that was
 * taken inside the window (minus screenshots, messaging-app media and anything
 * the user removed). Nothing on disk is moved or copied.
 */
data class Trip(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val startMs: Long,
    val endMs: Long?, // null = trip still running
    val source: TripSource,
    val dayNames: Map<String, String> = emptyMap(), // "2026-12-14" -> "Beach day"
    val excluded: Set<Long> = emptySet(),          // MediaStore ids removed by the user
    val autoName: Boolean = false,                 // name will be replaced by the place once photos exist
    val suggested: Boolean = false,                // found from photo bursts; user must confirm
    val included: Set<Long> = emptySet(),          // photos added by hand from outside the dates
    val notes: Map<String, String> = emptyMap(),   // "2026-12-14" -> journal text for that day
    // Where the trip was, worked out once from photo locations (for the map and stats).
    val centerLat: Double? = null,
    val centerLng: Double? = null,
    val city: String? = null,
    val country: String? = null,
    val geoChecked: Boolean = false,
    val placeManual: Boolean = false,              // the user picked the place themselves
    val dayPlaces: Map<String, String> = emptyMap(), // "2026-12-14" -> place typed by the user
    val track: List<TrackPoint> = emptyList(),
) {
    val isActive get() = endMs == null
    val isFolder get() = source == TripSource.FOLDER
    /** A planned trip whose dates haven't started yet. */
    fun isUpcoming(now: Long = System.currentTimeMillis()) = !isFolder && !suggested && startMs > now
    /** Happening right now: started by hand, or a planned trip inside its dates. */
    fun isRunning(now: Long = System.currentTimeMillis()) =
        isActive || (!isFolder && !suggested && startMs <= now && (endMs ?: Long.MAX_VALUE) > now)
}

data class Home(val lat: Double, val lng: Double, val label: String?)

data class AppState(
    val onboarded: Boolean = false,
    val home: Home? = null,
    val pastScanDone: Boolean = false,
    val awayPromptSnoozedUntil: Long = 0,
    val trips: List<Trip> = emptyList(),
    val dismissed: Set<String> = emptySet(),       // "start-end" of suggestions the user said weren't trips
) {
    val activeTrip get() = trips.firstOrNull { it.isActive }
}

/** Tiny JSON-file store. Small enough that rewriting the whole file on each change is fine. */
object Store {
    private val _state = MutableStateFlow(AppState())
    val state: StateFlow<AppState> = _state.asStateFlow()
    private var file: File? = null

    /** The last trip deleted, so the home screen can offer Undo. */
    val recentlyDeleted = MutableStateFlow<Trip?>(null)

    @Synchronized
    fun init(context: Context) {
        if (file != null) return
        val f = File(context.filesDir, "state.json")
        file = f
        if (f.exists()) runCatching { _state.value = decode(JSONObject(f.readText())) }
    }

    @Synchronized
    fun update(change: (AppState) -> AppState) {
        val next = change(_state.value)
        _state.value = next
        file?.let { f ->
            val tmp = File(f.parentFile, "state.json.tmp")
            tmp.writeText(encode(next).toString())
            tmp.renameTo(f)
        }
    }

    fun updateTrip(id: String, change: (Trip) -> Trip) = update { s ->
        s.copy(trips = s.trips.map { if (it.id == id) change(it) else it })
    }

    fun startTrip(name: String, startMs: Long, source: TripSource, autoName: Boolean = false): Trip {
        val trip = Trip(name = name, startMs = startMs, endMs = null, source = source, autoName = autoName)
        update { s ->
            // Only one running trip at a time: close any other.
            val closed = s.trips.map { if (it.isActive) it.copy(endMs = startMs) else it }
            s.copy(trips = closed + trip)
        }
        return trip
    }

    fun endActiveTrip(endMs: Long = System.currentTimeMillis()): Trip? {
        val active = state.value.activeTrip ?: return null
        updateTrip(active.id) { it.copy(endMs = endMs) }
        return active
    }

    fun newFolder(name: String): Trip {
        val f = Trip(name = name, startMs = 0, endMs = 0, source = TripSource.FOLDER)
        update { s -> s.copy(trips = s.trips + f) }
        return f
    }

    fun addMedia(tripId: String, ids: Collection<Long>) = updateTrip(tripId) {
        it.copy(included = it.included + ids, excluded = it.excluded - ids.toSet())
    }

    fun removeMedia(tripId: String, ids: Collection<Long>) = updateTrip(tripId) {
        it.copy(included = it.included - ids.toSet(), excluded = it.excluded + ids)
    }

    /** Records where the phone is, on every trip running right now. Keeps the last 1,000 points. */
    fun addTrackPoint(p: TrackPoint) = update { s ->
        s.copy(trips = s.trips.map { t -> if (t.isRunning(p.ms)) t.copy(track = (t.track + p).takeLast(1000)) else t })
    }

    /** Deletes a trip and remembers its dates, so "look for past trips" won't bring it back. */
    fun deleteTrip(id: String) = update { s ->
        val t = s.trips.firstOrNull { it.id == id }
        recentlyDeleted.value = t
        val remember = t != null && !t.isFolder && t.endMs != null
        s.copy(
            trips = s.trips.filterNot { it.id == id },
            dismissed = if (remember) s.dismissed + "${t!!.startMs}-${t.endMs}" else s.dismissed,
        )
    }

    /** Puts back a trip deleted by mistake (the Undo button). */
    fun restoreTrip(t: Trip) = update { s ->
        s.copy(trips = s.trips.filterNot { it.id == t.id } + t, dismissed = s.dismissed - "${t.startMs}-${t.endMs}")
    }

    /** "Not a trip" on a suggestion: remove it and never suggest that range again. */
    fun dismissSuggestion(t: Trip) = update { s ->
        s.copy(trips = s.trips.filterNot { it.id == t.id }, dismissed = s.dismissed + "${t.startMs}-${t.endMs}")
    }

    // ---- JSON ----

    private fun encode(s: AppState) = JSONObject().apply {
        put("onboarded", s.onboarded)
        put("pastScanDone", s.pastScanDone)
        put("awayPromptSnoozedUntil", s.awayPromptSnoozedUntil)
        put("dismissed", JSONArray().apply { s.dismissed.forEach { put(it) } })
        s.home?.let { h ->
            put("home", JSONObject().put("lat", h.lat).put("lng", h.lng).put("label", h.label ?: ""))
        }
        put("trips", JSONArray().apply {
            s.trips.forEach { t ->
                put(JSONObject().apply {
                    put("id", t.id)
                    put("name", t.name)
                    put("startMs", t.startMs)
                    put("endMs", t.endMs ?: -1L)
                    put("source", t.source.name)
                    put("dayNames", JSONObject().apply { t.dayNames.forEach { (k, v) -> put(k, v) } })
                    put("excluded", JSONArray().apply { t.excluded.forEach { put(it) } })
                    put("autoName", t.autoName)
                    put("suggested", t.suggested)
                    put("included", JSONArray().apply { t.included.forEach { put(it) } })
                    put("notes", JSONObject().apply { t.notes.forEach { (k, v) -> put(k, v) } })
                    t.centerLat?.let { put("centerLat", it) }
                    t.centerLng?.let { put("centerLng", it) }
                    t.city?.let { put("city", it) }
                    t.country?.let { put("country", it) }
                    put("geoChecked", t.geoChecked)
                    put("placeManual", t.placeManual)
                    put("dayPlaces", JSONObject().apply { t.dayPlaces.forEach { (k, v) -> put(k, v) } })
                    put("track", JSONArray().apply { t.track.forEach { p -> put(JSONArray().put(p.ms).put(p.lat).put(p.lng)) } })
                })
            }
        })
    }

    private fun decode(o: JSONObject): AppState {
        val home = o.optJSONObject("home")?.let {
            Home(it.getDouble("lat"), it.getDouble("lng"), it.optString("label").ifBlank { null })
        }
        val tripsJson = o.optJSONArray("trips") ?: JSONArray()
        val trips = (0 until tripsJson.length()).map { i ->
            val t = tripsJson.getJSONObject(i)
            val names = t.optJSONObject("dayNames") ?: JSONObject()
            val excl = t.optJSONArray("excluded") ?: JSONArray()
            Trip(
                id = t.getString("id"),
                name = t.getString("name"),
                startMs = t.getLong("startMs"),
                endMs = t.getLong("endMs").takeIf { it >= 0 },
                source = runCatching { TripSource.valueOf(t.getString("source")) }.getOrDefault(TripSource.MANUAL),
                dayNames = names.keys().asSequence().associateWith { names.getString(it) },
                excluded = (0 until excl.length()).map { excl.getLong(it) }.toSet(),
                autoName = t.optBoolean("autoName"),
                suggested = t.optBoolean("suggested"),
                included = (t.optJSONArray("included") ?: JSONArray()).let { a -> (0 until a.length()).map { a.getLong(it) }.toSet() },
                notes = (t.optJSONObject("notes") ?: JSONObject()).let { n -> n.keys().asSequence().associateWith { n.getString(it) } },
                centerLat = if (t.has("centerLat")) t.getDouble("centerLat") else null,
                centerLng = if (t.has("centerLng")) t.getDouble("centerLng") else null,
                city = t.optString("city").ifBlank { null },
                country = t.optString("country").ifBlank { null },
                geoChecked = t.optBoolean("geoChecked"),
                placeManual = t.optBoolean("placeManual"),
                dayPlaces = (t.optJSONObject("dayPlaces") ?: JSONObject()).let { n -> n.keys().asSequence().associateWith { n.getString(it) } },
                track = (t.optJSONArray("track") ?: JSONArray()).let { a ->
                    (0 until a.length()).map { i -> a.getJSONArray(i).let { p -> TrackPoint(p.getLong(0), p.getDouble(1), p.getDouble(2)) } }
                },
            )
        }
        return AppState(
            onboarded = o.optBoolean("onboarded"),
            home = home,
            pastScanDone = o.optBoolean("pastScanDone"),
            awayPromptSnoozedUntil = o.optLong("awayPromptSnoozedUntil"),
            trips = trips,
            dismissed = (o.optJSONArray("dismissed") ?: JSONArray()).let { a -> (0 until a.length()).map { a.getString(it) }.toSet() },
        )
    }
}
