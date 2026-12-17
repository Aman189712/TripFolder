@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.tripfolder.app.ui

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Luggage
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Public
import com.tripfolder.app.geo.Schedules
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DateRangePicker
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.rememberDateRangePickerState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import coil3.compose.AsyncImage
import com.tripfolder.app.data.Store
import com.tripfolder.app.data.Trip
import com.tripfolder.app.data.TripSource
import com.tripfolder.app.media.MediaRepo
import com.tripfolder.app.trips.ScanRunner
import com.tripfolder.app.trips.TripDetector
import java.time.LocalDate
import java.time.ZoneOffset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private data class TripSummary(val count: Int, val cover: Uri?)

@Composable
fun HomeScreen(onOpenTrip: (String) -> Unit, onOpenSettings: () -> Unit, onOpenPhotos: () -> Unit, onOpenMap: () -> Unit) {
    val context = LocalContext.current
    val state by Store.state.collectAsState()
    val scan by ScanRunner.progress.collectAsState()

    var resumes by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) { resumes++; onPauseOrDispose { } }

    var suggestion by remember { mutableStateOf<TripDetector.AwaySuggestion?>(null) }
    var summaries by remember { mutableStateOf<Map<String, TripSummary>>(emptyMap()) }
    var showStart by remember { mutableStateOf(false) }
    var showAddPast by remember { mutableStateOf(false) }
    var showPlan by remember { mutableStateOf(false) }
    var planName by remember { mutableStateOf<String?>(null) }
    var placeFor by remember { mutableStateOf<Trip?>(null) }
    var menuFor by remember { mutableStateOf<Trip?>(null) }
    var renameFor by remember { mutableStateOf<Trip?>(null) }
    val snackbar = remember { androidx.compose.material3.SnackbarHostState() }
    val deleted by Store.recentlyDeleted.collectAsState()
    LaunchedEffect(deleted) {
        val t = deleted ?: return@LaunchedEffect
        val r = snackbar.showSnackbar("Deleted \"${t.name}\". Your photos are still in your gallery.",
            actionLabel = "Undo", duration = androidx.compose.material3.SnackbarDuration.Long)
        if (r == androidx.compose.material3.SnackbarResult.ActionPerformed) {
            Store.restoreTrip(t)
            if (t.source == TripSource.SCHEDULED) Schedules.schedule(context, t)
        }
        Store.recentlyDeleted.value = null
    }
    var tipHidden by remember { mutableStateOf(false) }
    var tagsMissing by remember { mutableStateOf(false) }
    val locationOff = remember(resumes) { !Perms.location(context) }

    // First launch: look for past trips.
    LaunchedEffect(state.pastScanDone) {
        if (!state.pastScanDone) ScanRunner.start(context)
    }
    // On every return to the app: backup trip detection + naming new trips.
    LaunchedEffect(resumes, state.home) {
        withContext(Dispatchers.IO) {
            TripDetector.refreshAutoNames(context)
            TripDetector.refreshTripGeo(context)
            suggestion = TripDetector.checkRecentAway(context)
            // Do recent camera photos carry location tags?
            val recent = MediaRepo.inWindow(context, System.currentTimeMillis() - 30L * 24 * 3600_000, null)
                .filterNot { it.isVideo }.takeLast(15)
            tagsMissing = !Perms.mediaLocation(context) ||
                (recent.size >= 5 && recent.none { MediaRepo.location(context, it) != null })
        }
    }
    LaunchedEffect(state.trips, resumes) {
        summaries = withContext(Dispatchers.IO) {
            state.trips.associate { t ->
                val media = MediaRepo.forTrip(context, t)
                val cover = media.filterNot { it.isVideo }.let { it.getOrNull(it.size / 2) } ?: media.firstOrNull()
                t.id to TripSummary(media.size, cover?.uri)
            }
        }
    }

    val now = remember(resumes, state.trips) { System.currentTimeMillis() }
    val running = state.trips.filter { it.isRunning(now) }.sortedByDescending { it.startMs }
    val active = running.firstOrNull()
    val upcoming = state.trips.filter { it.isUpcoming(now) }.sortedBy { it.startMs }
    val past = state.trips.filter { !it.isRunning(now) && !it.isUpcoming(now) && !it.suggested }
        .sortedWith(compareBy<Trip> { it.isFolder }.thenByDescending { it.startMs })
    val suggested = state.trips.filter { it.suggested }.sortedByDescending { it.startMs }

    Scaffold(
        snackbarHost = { androidx.compose.material3.SnackbarHost(snackbar) },
        floatingActionButton = {
            if (active == null) ExtendedFloatingActionButton(
                onClick = { showStart = true },
                icon = { Icon(Icons.Filled.Luggage, null) },
                text = { Text("Start a trip") },
            )
        },
    ) { pad ->
        LazyColumn(
            Modifier.fillMaxSize().padding(pad),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Your trips", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                        state.home?.label?.let {
                            Text("Home: $it", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.outline)
                        }
                        if (state.trips.isNotEmpty()) Text("Long-press a trip to rename or delete it",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline)
                    }
                    IconButton(onClick = onOpenMap) { Icon(Icons.Filled.Public, "Travel map and stats") }
                    IconButton(onClick = onOpenSettings) { Icon(Icons.Filled.Settings, "Settings") }
                }
            }

            item {
                OutlinedButton(onClick = onOpenPhotos, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Filled.PhotoLibrary, null)
                    Spacer(Modifier.width(8.dp))
                    Text("All photos · pick photos for a folder")
                }
            }

            if (locationOff) {
                item {
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                        Column(Modifier.padding(16.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Location is off", style = MaterialTheme.typography.titleMedium)
                            Text("Trips won't start by themselves when you travel. You can still start them by hand.")
                            Button(onClick = onOpenSettings) { Text("Turn on location") }
                        }
                    }
                }
            }
            if ((locationOff || tagsMissing) && !tipHidden) {
                item {
                    CameraTipCard(
                        title = if (tagsMissing) "Your recent photos have no location" else "Turn on location tags in your camera",
                        onDismiss = { tipHidden = true },
                    )
                }
            }

            scan?.let { p ->
                item {
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
                        Column(Modifier.padding(16.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (!p.finished) {
                                Text("Looking for your past trips…", style = MaterialTheme.typography.titleMedium)
                                if (p.total > 0) {
                                    LinearProgressIndicator(progress = { p.done.toFloat() / p.total }, modifier = Modifier.fillMaxWidth())
                                    Text("${p.done} of ${p.total} photos checked", style = MaterialTheme.typography.bodySmall)
                                } else LinearProgressIndicator(Modifier.fillMaxWidth())
                            } else {
                                val r = p.result
                                Text(
                                    when {
                                        r == null -> "Something went wrong while looking for trips."
                                        r.found + r.suggested == 0 -> "No past trips found yet. You can add one by its dates below."
                                        r.found == 0 -> "We found ${r.suggested} possible trip${if (r.suggested == 1) "" else "s"}. Check them below."
                                        r.suggested == 0 -> "We found ${r.found} past trip${if (r.found == 1) "" else "s"}!"
                                        else -> "We found ${r.found} trip${if (r.found == 1) "" else "s"}, and ${r.suggested} more to check below."
                                    },
                                    style = MaterialTheme.typography.titleMedium,
                                )
                                if (r != null && r.photos > 0 && r.photosWithLocation == 0) {
                                    Text(
                                        "None of your photos have location tags, so we looked for days with lots of photos instead.",
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                }
                                TextButton(onClick = { ScanRunner.clear() }) { Text("OK") }
                            }
                        }
                    }
                }
            }

            suggestion?.let { s ->
                item {
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Looks like you're in ${s.place}", style = MaterialTheme.typography.titleMedium)
                            Text("Start a trip? Photos from ${fmtDate(s.startMs)} onwards will be included.")
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(onClick = {
                                    Store.startTrip("${s.place} Trip", s.startMs, TripSource.PHOTOS)
                                    suggestion = null
                                }) { Text("Start trip") }
                                OutlinedButton(onClick = {
                                    Store.update { it.copy(awayPromptSnoozedUntil = System.currentTimeMillis() + 24 * 3600_000L) }
                                    suggestion = null
                                }) { Text("Not a trip") }
                            }
                        }
                    }
                }
            }

            items(running, key = { "live" + it.id }) { t ->
                TripCard(t, summaries[t.id], live = true, onClick = { onOpenTrip(t.id) }, onLongClick = { menuFor = t })
            }

            if (upcoming.isNotEmpty()) {
                item {
                    Text("Coming up", style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp))
                }
                items(upcoming, key = { "up" + it.id }) { t -> UpcomingCard(t, onClick = { onOpenTrip(t.id) }, onLongClick = { menuFor = t }) }
            }

            if (past.isEmpty() && active == null && scan?.finished != false) {
                item {
                    Text(
                        "No trips yet. Tap \"Start a trip\", or just travel: we'll ask when you leave your home city.",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.outline,
                        modifier = Modifier.padding(vertical = 24.dp),
                    )
                }
            }

            if (suggested.isNotEmpty()) {
                item {
                    Text("Did you travel on these dates?", style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp))
                }
                items(suggested, key = { it.id }) { t ->
                    SuggestionCard(t, summaries[t.id], onOpen = { onOpenTrip(t.id) }, onConfirm = {
                        Store.updateTrip(t.id) { it.copy(suggested = false, autoName = true) }
                        if (t.city == null) placeFor = t // photos don't say where: ask
                    })
                }
                if (past.isNotEmpty()) item {
                    Text("Your trips", style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp))
                }
            }

            items(past, key = { it.id }) { t ->
                TripCard(t, summaries[t.id], live = false, onClick = { onOpenTrip(t.id) }, onLongClick = { menuFor = t })
            }
            item {
                Column(Modifier.fillMaxWidth()) {
                    TextButton(onClick = { showPlan = true }, modifier = Modifier.fillMaxWidth()) {
                        Text("+ Plan an upcoming trip")
                    }
                    TextButton(onClick = { showAddPast = true }, modifier = Modifier.fillMaxWidth()) {
                        Text("+ Add a past trip by its dates")
                    }
                }
            }
            item { Spacer(Modifier.padding(40.dp)) }
        }
    }

    menuFor?.let { t ->
        AlertDialog(
            onDismissRequest = { menuFor = null },
            title = { Text(t.name) },
            text = {
                Column {
                    TextButton(onClick = { menuFor = null; onOpenTrip(t.id) }, modifier = Modifier.fillMaxWidth()) { Text("Open") }
                    TextButton(onClick = { menuFor = null; renameFor = t }, modifier = Modifier.fillMaxWidth()) { Text("Rename") }
                    if (!t.isFolder) TextButton(onClick = { menuFor = null; placeFor = t }, modifier = Modifier.fillMaxWidth()) {
                        Text(if (t.city == null) "Set where it was" else "Change place")
                    }
                    TextButton(onClick = {
                        menuFor = null
                        Schedules.cancel(context, t)
                        Store.deleteTrip(t.id)
                    }, modifier = Modifier.fillMaxWidth()) {
                        Text(if (t.isFolder) "Delete folder" else "Delete trip (not a trip)", color = MaterialTheme.colorScheme.error)
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { menuFor = null }) { Text("Cancel") } },
        )
    }

    renameFor?.let { t ->
        var name by remember(t.id) { mutableStateOf(t.name) }
        AlertDialog(
            onDismissRequest = { renameFor = null },
            title = { Text(if (t.isFolder) "Rename folder" else "Rename trip") },
            text = { OutlinedTextField(name, { name = it }, singleLine = true) },
            confirmButton = {
                Button(onClick = {
                    if (name.isNotBlank()) Store.updateTrip(t.id) { it.copy(name = name.trim(), autoName = false) }
                    renameFor = null
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { renameFor = null }) { Text("Cancel") } },
        )
    }

    placeFor?.let { t ->
        PlaceDialog(
            title = "Great! Where did you go?",
            onDismiss = { placeFor = null },
            onPick = { a -> setTripPlace(t, a); placeFor = null },
        )
    }

    if (showPlan) PlanTripDialog(
        onDismiss = { showPlan = false },
        onNext = { name -> showPlan = false; planName = name },
    )
    planName?.let { name ->
        DateRangeDialog(
            title = "When is ${name.ifBlank { "the trip" }}?",
            confirm = "Plan trip",
            onDismiss = { planName = null },
        ) { start, end ->
            val trip = Trip(
                name = name.ifBlank { "Trip · ${TripDetector.rangeLabel(start, end)}" },
                startMs = start, endMs = end, source = TripSource.SCHEDULED, autoName = name.isBlank(),
            )
            Store.update { s -> s.copy(trips = s.trips + trip) }
            Schedules.schedule(context, trip)
            planName = null
        }
    }

    if (showAddPast) DateRangeDialog(title = "When was the trip?", confirm = "Add trip", onDismiss = { showAddPast = false }) { start, end ->
        Store.update { s ->
            s.copy(trips = s.trips + Trip(
                name = "Trip · ${TripDetector.rangeLabel(start, end)}",
                startMs = start, endMs = end, source = TripSource.PAST, autoName = true,
            ))
        }
        showAddPast = false
    }

    if (showStart) StartTripDialog(onDismiss = { showStart = false }) { name ->
        Store.startTrip(name.ifBlank { "Trip" }, System.currentTimeMillis(), TripSource.MANUAL, autoName = name.isBlank())
        showStart = false
    }
}

@Composable
private fun TripCard(t: Trip, summary: TripSummary?, live: Boolean, onClick: () -> Unit, onLongClick: () -> Unit) {
    Card(
        Modifier.fillMaxWidth().combinedClickable(onClick = onClick, onLongClick = onLongClick),
        shape = RoundedCornerShape(18.dp),
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(MaterialTheme.colorScheme.surfaceVariant)) {
            summary?.cover?.let {
                AsyncImage(model = it, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            }
            Box(
                Modifier.fillMaxSize().background(
                    Brush.verticalGradient(0.5f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.65f)),
                ),
            )
            if (live) {
                Text(
                    "● ON TRIP NOW",
                    Modifier.padding(12.dp).clip(RoundedCornerShape(50))
                        .background(MaterialTheme.colorScheme.secondary).padding(horizontal = 10.dp, vertical = 4.dp),
                    color = MaterialTheme.colorScheme.onSecondary,
                    style = MaterialTheme.typography.labelMedium,
                )
            }
            Column(Modifier.align(Alignment.BottomStart).padding(14.dp)) {
                Text(t.name, color = Color.White, style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Row {
                    Text(dateRange(t), color = Color.White.copy(alpha = 0.9f), style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.width(10.dp))
                    summary?.let {
                        Text("${it.count} photos", color = Color.White.copy(alpha = 0.9f), style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
    }
}

@Composable
fun StartTripDialog(onDismiss: () -> Unit, onStart: (String) -> Unit) {
    var name by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Start a trip") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Every photo you take from now until you end the trip goes into it.")
                OutlinedTextField(name, { name = it }, label = { Text("Trip name (optional)") }, singleLine = true)
            }
        },
        confirmButton = { Button(onClick = { onStart(name.trim()) }) { Text("Start") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

private val zone: ZoneId get() = ZoneId.systemDefault()
private val dayFmt = DateTimeFormatter.ofPattern("d MMM")
private val dayYearFmt = DateTimeFormatter.ofPattern("d MMM yyyy")

fun fmtDate(ms: Long): String = Instant.ofEpochMilli(ms).atZone(zone).format(dayFmt)

fun dateRange(t: Trip): String {
    if (t.isFolder) return "Folder"
    val start = Instant.ofEpochMilli(t.startMs).atZone(zone)
    val end = t.endMs?.let { Instant.ofEpochMilli(it).atZone(zone) } ?: return "Since ${start.format(dayFmt)}"
    return if (start.toLocalDate() == end.toLocalDate()) start.format(dayYearFmt)
    else "${start.format(dayFmt)} – ${end.format(dayYearFmt)}"
}


@Composable
private fun SuggestionCard(t: Trip, summary: TripSummary?, onOpen: () -> Unit, onConfirm: () -> Unit) {
    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp)) {
        Row(Modifier.clickable(onClick = onOpen).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.width(88.dp).aspectRatio(1f).clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant),
            ) {
                summary?.cover?.let {
                    AsyncImage(model = it, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                }
            }
            Column(Modifier.padding(start = 12.dp).weight(1f)) {
                Text(dateRange(t), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                summary?.let { Text("${it.count} photos · tap to look", style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.outline) }
            }
        }
        Row(Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onConfirm) { Text("Yes, a trip") }
            OutlinedButton(onClick = { Store.dismissSuggestion(t) }) { Text("Not a trip") }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DateRangeDialog(title: String, confirm: String, onDismiss: () -> Unit, onAdd: (startMs: Long, endMs: Long) -> Unit) {
    val picker = rememberDateRangePickerState()
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(
                enabled = picker.selectedStartDateMillis != null,
                onClick = {
                    // The picker gives UTC midnights; turn them into local days, 4 a.m. to 4 a.m.
                    val zone = ZoneId.systemDefault()
                    fun day(ms: Long) = Instant.ofEpochMilli(ms).atZone(ZoneOffset.UTC).toLocalDate()
                    val a: LocalDate = day(picker.selectedStartDateMillis!!)
                    val b: LocalDate = picker.selectedEndDateMillis?.let { day(it) } ?: a
                    val start = a.atTime(4, 0).atZone(zone).toInstant().toEpochMilli()
                    val end = b.plusDays(1).atTime(4, 0).atZone(zone).toInstant().toEpochMilli()
                    onAdd(start, end)
                },
            ) { Text(confirm) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    ) {
        DateRangePicker(
            state = picker,
            title = { Text(title, Modifier.padding(start = 24.dp, top = 16.dp)) },
            modifier = Modifier.weight(1f),
        )
    }
}


@Composable
private fun PlanTripDialog(onDismiss: () -> Unit, onNext: (String) -> Unit) {
    var name by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Plan a trip") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Pick the dates and every photo you take during them goes into the trip, even if you forget to open the app. We'll remind you when it starts.")
                OutlinedTextField(name, { name = it }, label = { Text("Trip name (optional)") },
                    placeholder = { Text("e.g. Goa with college gang") }, singleLine = true)
            }
        },
        confirmButton = { Button(onClick = { onNext(name.trim()) }) { Text("Choose dates") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun UpcomingCard(t: Trip, onClick: () -> Unit, onLongClick: () -> Unit) {
    val days = java.time.temporal.ChronoUnit.DAYS.between(
        java.time.LocalDate.now(), Instant.ofEpochMilli(t.startMs).atZone(ZoneId.systemDefault()).toLocalDate(),
    )
    Card(Modifier.fillMaxWidth().combinedClickable(onClick = onClick, onLongClick = onLongClick), shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Luggage, null, tint = MaterialTheme.colorScheme.primary)
            Column(Modifier.padding(start = 12.dp).weight(1f)) {
                Text(t.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(dateRange(t), style = MaterialTheme.typography.bodyMedium)
            }
            Text(
                when (days) { 0L -> "Today"; 1L -> "Tomorrow"; else -> "In $days days" },
                style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}
