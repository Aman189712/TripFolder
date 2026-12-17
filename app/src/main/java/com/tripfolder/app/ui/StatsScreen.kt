package com.tripfolder.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.tripfolder.app.data.Store
import com.tripfolder.app.data.Trip
import com.tripfolder.app.media.MediaRepo
import com.tripfolder.app.trips.TripDetector
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit

private data class Stats(
    val trips: Int,
    val days: Long,
    val photos: Int,
    val places: List<Pair<String, Int>>, // city -> number of trips there
    val countries: List<String>,
    val perYear: List<Pair<Int, Int>>,
)

private fun tripDays(t: Trip): Long {
    val zone = ZoneId.systemDefault()
    val end = t.endMs ?: System.currentTimeMillis()
    val a = Instant.ofEpochMilli(t.startMs - 4 * 3600_000L).atZone(zone).toLocalDate()
    val b = Instant.ofEpochMilli(end - 1 - 4 * 3600_000L).atZone(zone).toLocalDate()
    return maxOf(1, ChronoUnit.DAYS.between(a, b) + 1)
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun StatsScreen(onClose: () -> Unit, onOpenTrip: (String) -> Unit) {
    val context = LocalContext.current
    val state by Store.state.collectAsState()
    val now = remember { System.currentTimeMillis() }
    val trips = state.trips.filter { !it.isFolder && !it.suggested && !it.isUpcoming(now) }

    var locating by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) { TripDetector.refreshTripGeo(context) }
        locating = false
    }
    var stats by remember { mutableStateOf<Stats?>(null) }
    LaunchedEffect(locating, trips.size) {
        if (locating) return@LaunchedEffect
        stats = withContext(Dispatchers.IO) {
            val photos = trips.sumOf { MediaRepo.forTrip(context, it).size }
            val zone = ZoneId.systemDefault()
            Stats(
                trips = trips.size,
                days = trips.sumOf { tripDays(it) },
                photos = photos,
                places = trips.mapNotNull { it.city }.groupingBy { it }.eachCount().entries
                    .sortedByDescending { it.value }.map { it.key to it.value },
                countries = trips.mapNotNull { it.country }.distinct().sorted(),
                perYear = trips.groupingBy { Instant.ofEpochMilli(it.startMs).atZone(zone).year }.eachCount()
                    .entries.sortedByDescending { it.key }.map { it.key to it.value },
            )
        }
    }
    val mapped = trips.filter { it.centerLat != null && it.centerLng != null }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = { IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                title = { Text("Your travels", fontWeight = FontWeight.Bold) },
            )
        },
    ) { pad ->
        LazyColumn(
            Modifier.fillMaxSize().padding(pad),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item {
                Card(shape = RoundedCornerShape(18.dp)) {
                    if (mapped.isEmpty()) {
                        Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (locating) {
                                Text("Finding where your trips were…")
                                LinearProgressIndicator(Modifier.fillMaxWidth())
                            } else {
                                Text("No trips on the map yet", style = MaterialTheme.typography.titleMedium)
                                Text("Trips appear here once their photos have location tags. The map needs internet to load.",
                                    style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    } else {
                        TripMap(mapped, onOpenTrip, Modifier.fillMaxWidth().height(340.dp).clip(RoundedCornerShape(18.dp)))
                    }
                }
                if (mapped.isNotEmpty()) Text(
                    "Tap a pin to open that trip.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline,
                    modifier = Modifier.padding(start = 4.dp, top = 6.dp),
                )
            }

            val s = stats
            if (s == null) {
                item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            } else {
                item {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        StatTile("${s.trips}", if (s.trips == 1) "trip" else "trips")
                        StatTile("${s.days}", if (s.days == 1L) "day away" else "days away")
                        StatTile("${s.photos}", "photos")
                        StatTile("${s.places.size}", if (s.places.size == 1) "place" else "places")
                        StatTile("${s.countries.size}", if (s.countries.size == 1) "country" else "countries")
                    }
                }
                if (s.places.isNotEmpty()) item {
                    Section("Places you've been") {
                        s.places.take(10).forEach { (city, n) ->
                            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                                Text(city, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                                Text(if (n == 1) "1 trip" else "$n trips", color = MaterialTheme.colorScheme.outline)
                            }
                        }
                    }
                }
                if (s.countries.isNotEmpty()) item {
                    Section("Countries") {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            s.countries.forEach { AssistChip(onClick = {}, label = { Text(it) }) }
                        }
                    }
                }
                if (s.perYear.isNotEmpty()) item {
                    Section("Trips by year") {
                        val max = s.perYear.maxOf { it.second }.toFloat()
                        s.perYear.forEach { (year, n) ->
                            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                Text("$year", Modifier.padding(end = 12.dp), style = MaterialTheme.typography.bodyLarge)
                                LinearProgressIndicator(progress = { n / max }, modifier = Modifier.weight(1f).height(10.dp).clip(RoundedCornerShape(5.dp)))
                                Text("  $n", style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StatTile(value: String, label: String) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
        Column(Modifier.padding(horizontal = 18.dp, vertical = 12.dp)) {
            Text(value, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onPrimaryContainer)
            Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onPrimaryContainer)
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            content()
        }
    }
}

/** OpenStreetMap with a pin per trip. Map tiles load from the internet; no photos are sent anywhere. */
@Composable
private fun TripMap(trips: List<Trip>, onOpenTrip: (String) -> Unit, modifier: Modifier) {
    val context = LocalContext.current
    val map = remember {
        Configuration.getInstance().apply {
            userAgentValue = context.packageName
            osmdroidBasePath = File(context.cacheDir, "osmdroid")
            osmdroidTileCache = File(context.cacheDir, "osmdroid/tiles")
        }
        MapView(context).apply {
            setTileSource(TileSourceFactory.MAPNIK)
            setMultiTouchControls(true)
            zoomController.setVisibility(org.osmdroid.views.CustomZoomButtonsController.Visibility.NEVER)
            minZoomLevel = 2.0
        }
    }
    DisposableEffect(map) {
        map.onResume()
        onDispose { map.onPause(); map.onDetach() }
    }
    AndroidView(
        factory = { map },
        modifier = modifier,
        update = { m ->
            m.overlays.clear()
            val points = trips.map { t ->
                val p = GeoPoint(t.centerLat!!, t.centerLng!!)
                m.overlays.add(Marker(m).apply {
                    position = p
                    title = t.name
                    snippet = dateRange(t)
                    setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                    setOnMarkerClickListener { _, _ -> onOpenTrip(t.id); true }
                })
                p
            }
            m.invalidate()
            m.post {
                if (points.size == 1) {
                    m.controller.setZoom(8.0)
                    m.controller.setCenter(points.first())
                } else if (points.size > 1) {
                    val box = BoundingBox.fromGeoPointsSafe(points)
                    m.zoomToBoundingBox(box.increaseByScale(1.4f), false, 64)
                }
            }
        },
    )
}
