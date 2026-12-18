package com.tripfolder.app.ui

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.RemoveCircleOutline
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import com.tripfolder.app.media.Media
import com.tripfolder.app.media.MediaRepo
import com.tripfolder.app.media.Places
import com.tripfolder.app.share.Sharer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Photos taken before 4 a.m. belong to the previous day (late nights out). */
private const val DAY_CUTOFF_MS = 4 * 3600_000L

private data class Day(val date: LocalDate, val number: Int, val media: List<Media>) {
    val key: String get() = date.toString()
    val cover: Media get() = media.filterNot { it.isVideo }.let { it.getOrNull(it.size / 2) } ?: media.first()
}

private fun groupDays(media: List<Media>): List<Day> {
    val zone = ZoneId.systemDefault()
    val byDate = media.groupBy { Instant.ofEpochMilli(it.takenMs - DAY_CUTOFF_MS).atZone(zone).toLocalDate() }
    val first = byDate.keys.minOrNull() ?: return emptyList()
    return byDate.entries.sortedBy { it.key }.map { (d, list) ->
        Day(d, (java.time.temporal.ChronoUnit.DAYS.between(first, d) + 1).toInt(), list)
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun TripScreen(trip: Trip, onBack: () -> Unit, onAddPhotos: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var resumes by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) { resumes++; onPauseOrDispose { } }

    var media by remember { mutableStateOf<List<Media>?>(null) }
    LaunchedEffect(trip, resumes) {
        media = withContext(Dispatchers.IO) { MediaRepo.forTrip(context, trip) }
    }
    // Photos added from outside the trip's dates (mostly friends' photos whose date WhatsApp
    // removed) get their own section instead of creating odd extra days.
    fun inDates(m: Media) = trip.isFolder || (m.takenMs >= trip.startMs && m.takenMs < (trip.endMs ?: Long.MAX_VALUE))
    val days = remember(media, trip.startMs, trip.endMs) { groupDays(media.orEmpty().filter { inDates(it) }) }
    val friends = remember(media, trip.startMs, trip.endMs) { media.orEmpty().filterNot { inDates(it) } }
    // The viewer swipes through the trip in the same order the timeline shows it.
    val ordered = remember(days, friends) { days.flatMap { d -> listOf(d.cover) + d.media.filter { it.id != d.cover.id } } + friends }

    // Photos that arrived from friends during the trip or the week after, not yet reviewed.
    var received by remember { mutableStateOf<List<Media>>(emptyList()) }
    var reviewing by remember { mutableStateOf(false) }
    var lookFurther by remember { mutableStateOf(false) } // menu: search a month after the trip, not a week
    LaunchedEffect(trip, media, lookFurther) {
        val list = media ?: return@LaunchedEffect
        if (trip.isFolder || trip.startMs > System.currentTimeMillis()) { received = emptyList(); return@LaunchedEffect }
        val inTrip = list.map { it.id }.toSet()
        val days = if (lookFurther) 30L else 7L
        val until = minOf(System.currentTimeMillis(), (trip.endMs ?: System.currentTimeMillis()) + days * 24 * 3600_000)
        received = withContext(Dispatchers.IO) {
            MediaRepo.receivedBetween(context, trip.startMs, until)
                .filter { it.id !in inTrip && it.id !in trip.excluded }
        }
        if (lookFurther) {
            lookFurther = false
            if (received.isEmpty()) Toast.makeText(
                context,
                "No new photos from WhatsApp or other apps arrived between ${fmtDate(trip.startMs)} and ${fmtDate(until)}.",
                Toast.LENGTH_LONG,
            ).show() else reviewing = true
        }
    }

    // Place names per day, filled in as they are looked up.
    val places = remember { mutableStateMapOf<String, String>() }
    LaunchedEffect(days) {
        withContext(Dispatchers.IO) {
            days.filterNot { places.containsKey(it.key) }.forEach { day ->
                val photos = day.media.filterNot { it.isVideo }
                val step = maxOf(1, photos.size / 6)
                val name = photos.filterIndexed { i, _ -> i % step == 0 }.asSequence()
                    .mapNotNull { MediaRepo.location(context, it) }
                    .mapNotNull { Places.area(context, it) }
                    .firstOrNull()
                    ?: run {
                        // Photos have no location: use where the phone was that day, if the app recorded it.
                        val zone = ZoneId.systemDefault()
                        val pts = trip.track.filter {
                            Instant.ofEpochMilli(it.ms - DAY_CUTOFF_MS).atZone(zone).toLocalDate() == day.date
                        }
                        pts.getOrNull(pts.size / 2)?.let { Places.area(context, com.tripfolder.app.media.LatLng(it.lat, it.lng)) }
                    }
                if (name != null) places[day.key] = name
            }
        }
    }

    val selected = remember { mutableStateListOf<Long>() }
    val selecting = selected.isNotEmpty()
    fun toggle(m: Media) { if (!selected.remove(m.id)) selected.add(m.id) }
    fun selectedMedia() = ordered.filter { it.id in selected }

    var viewerIndex by remember { mutableStateOf<Int?>(null) }
    var menu by remember { mutableStateOf(false) }
    var renamingTrip by remember { mutableStateOf(false) }
    var renamingDay by remember { mutableStateOf<Day?>(null) }
    var confirmRemove by remember { mutableStateOf(false) }
    var moving by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var zipProgress by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var highlightsOpen by remember { mutableStateOf(false) }
    var placeOpen by remember { mutableStateOf(false) }

    BackHandler(enabled = selecting) { selected.clear() }

    fun exportZip(items: List<Media>, name: String) {
        zipProgress = 0 to items.size
        scope.launch {
            val file = withContext(Dispatchers.IO) {
                runCatching { Sharer.buildZip(context, items, name) { d, t -> zipProgress = d to t } }.getOrNull()
            }
            zipProgress = null
            file?.let { Sharer.shareFile(context, it) }
        }
    }

    Box(Modifier.fillMaxSize()) {
        Scaffold(
            topBar = {
                if (selecting) TopAppBar(
                    navigationIcon = { IconButton(onClick = { selected.clear() }) { Icon(Icons.Filled.Close, "Cancel") } },
                    title = { Text("${selected.size} selected", fontWeight = FontWeight.Bold) },
                    actions = {
                        IconButton(onClick = { Sharer.shareOriginals(context, selectedMedia(), trip.name) }) {
                            Icon(Icons.Filled.Share, "Share selected")
                        }
                        IconButton(onClick = { moving = true }) { Icon(Icons.Filled.CreateNewFolder, "Add to another folder") }
                        IconButton(onClick = { confirmRemove = true }) { Icon(Icons.Filled.RemoveCircleOutline, "Remove from this trip") }
                    },
                ) else TopAppBar(
                    navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                    title = {
                        Column(Modifier.clickable { renamingTrip = true }) {
                            Text(trip.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Bold)
                            Text(
                                dateRange(trip) + (media?.let { " · ${it.size} photos" } ?: ""),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.outline,
                            )
                        }
                    },
                    actions = {
                        IconButton(onClick = onAddPhotos) { Icon(Icons.Filled.AddPhotoAlternate, "Add photos") }
                        IconButton(onClick = { media?.let { Sharer.shareOriginals(context, it, trip.name) } }) {
                            Icon(Icons.Filled.Share, "Share all")
                        }
                        IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "More") }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(text = { Text("Add photos") }, onClick = { menu = false; onAddPhotos() })
                            DropdownMenuItem(text = { Text("Select photos") }, onClick = {
                                menu = false; ordered.firstOrNull()?.let { selected.add(it.id) }
                            })
                            DropdownMenuItem(text = { Text(if (trip.isFolder) "Rename folder" else "Rename trip") },
                                onClick = { menu = false; renamingTrip = true })
                            if (!trip.isFolder) DropdownMenuItem(
                                text = { Text(if (trip.city == null) "Set where this trip was" else "Change place (${trip.city})") },
                                onClick = { menu = false; placeOpen = true },
                            )
                            if (!trip.isFolder) DropdownMenuItem(
                                text = { Text("Find photos friends sent") },
                                onClick = { menu = false; lookFurther = true },
                            )
                            DropdownMenuItem(
                                text = { Text("Make highlights (collage or video)") },
                                onClick = { menu = false; highlightsOpen = true },
                            )
                            DropdownMenuItem(
                                text = { Text("Export as ZIP (original quality)") },
                                onClick = { menu = false; media?.let { exportZip(it, trip.name) } },
                            )
                            if (trip.isActive) DropdownMenuItem(
                                text = { Text("End trip now") },
                                onClick = { menu = false; Store.endActiveTrip() },
                            )
                            DropdownMenuItem(text = { Text(if (trip.isFolder) "Delete folder" else "Delete trip") },
                                onClick = { menu = false; confirmDelete = true })
                        }
                    },
                )
            },
        ) { pad ->
            val list = media
            when {
                list == null -> Box(Modifier.fillMaxSize().padding(pad)) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
                list.isEmpty() -> Column(
                    Modifier.fillMaxSize().padding(pad).padding(32.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        when {
                            trip.isFolder -> "This folder is empty."
                            trip.isActive -> "No photos yet. Photos you take during this trip will show up here, sorted by day."
                            else -> "No photos found for these dates."
                        },
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.outline,
                    )
                    OutlinedButton(onClick = onAddPhotos) { Text("Add photos") }
                    if (received.isNotEmpty()) Button(onClick = { reviewing = true }) {
                        Text("Review ${received.size} photos friends sent")
                    }
                }
                else -> LazyVerticalGrid(
                    columns = GridCells.Fixed(3),
                    modifier = Modifier.fillMaxSize().padding(pad),
                    contentPadding = PaddingValues(start = 2.dp, end = 2.dp, bottom = 48.dp),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    if (received.isNotEmpty()) {
                        item(key = "received", span = { GridItemSpan(maxLineSpan) }) {
                            androidx.compose.material3.Card(
                                Modifier.fillMaxWidth().padding(8.dp),
                                colors = androidx.compose.material3.CardDefaults.cardColors(
                                    containerColor = MaterialTheme.colorScheme.primaryContainer),
                            ) {
                                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text("Photos friends sent?", style = MaterialTheme.typography.titleMedium)
                                    Text(
                                        "${received.size} photo${if (received.size == 1) "" else "s"} arrived on WhatsApp or other apps " +
                                            "during this trip or the week after. Pick the ones from this trip.",
                                        style = MaterialTheme.typography.bodyMedium,
                                    )
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Button(onClick = { reviewing = true }) { Text("Review") }
                                        TextButton(onClick = {
                                            Store.updateTrip(trip.id) { it.copy(excluded = it.excluded + received.map { m -> m.id }) }
                                        }) { Text("None are from it") }
                                    }
                                }
                            }
                        }
                    }
                    if (!trip.isFolder && trip.city == null && !trip.isRunning()) {
                        item(key = "where", span = { GridItemSpan(maxLineSpan) }) {
                            androidx.compose.material3.Card(
                                Modifier.fillMaxWidth().padding(8.dp),
                                colors = androidx.compose.material3.CardDefaults.cardColors(
                                    containerColor = MaterialTheme.colorScheme.secondaryContainer),
                            ) {
                                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text("Where was this trip?", style = MaterialTheme.typography.titleMedium)
                                    Text("These photos don't say where they were taken. Add the place to name the trip and put it on your map.",
                                        style = MaterialTheme.typography.bodyMedium)
                                    Button(onClick = { placeOpen = true }) { Text("Add place") }
                                }
                            }
                        }
                    }
                    days.forEach { day ->
                        item(key = "h" + day.key, span = { GridItemSpan(maxLineSpan) }) {
                            DayHeader(
                                day = day,
                                isFolder = trip.isFolder,
                                customName = trip.dayNames[day.key],
                                note = trip.notes[day.key],
                                place = trip.dayPlaces[day.key] ?: places[day.key],
                                onRename = { renamingDay = day },
                                onShare = { Sharer.shareOriginals(context, day.media, "Day ${day.number}") },
                            )
                        }
                        val rest = day.media.filter { it.id != day.cover.id }
                        item(key = "c" + day.key, span = { GridItemSpan(maxLineSpan) }) {
                            Thumb(
                                day.cover, day.cover.id in selected, selecting,
                                Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(12.dp)),
                                onClick = { if (selecting) toggle(day.cover) else viewerIndex = ordered.indexOf(day.cover) },
                                onLongClick = { toggle(day.cover) },
                            )
                        }
                        items(rest, key = { it.id }) { m ->
                            Thumb(
                                m, m.id in selected, selecting, Modifier.aspectRatio(1f),
                                onClick = { if (selecting) toggle(m) else viewerIndex = ordered.indexOf(m) },
                                onLongClick = { toggle(m) },
                            )
                        }
                    }
                    if (friends.isNotEmpty()) {
                        item(key = "friends", span = { GridItemSpan(maxLineSpan) }) {
                            Column(Modifier.fillMaxWidth().padding(start = 12.dp, top = 22.dp, bottom = 8.dp)) {
                                Text("Shared by friends", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                                Text("${friends.size} photos · their original dates weren't kept, so they're shown here",
                                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.outline)
                            }
                        }
                        items(friends, key = { "f" + it.id }) { m ->
                            Thumb(
                                m, m.id in selected, selecting, Modifier.aspectRatio(1f),
                                onClick = { if (selecting) toggle(m) else viewerIndex = ordered.indexOf(m) },
                                onLongClick = { toggle(m) },
                            )
                        }
                    }
                }
            }
        }

        if (reviewing) ReceivedReview(
            candidates = received,
            tripName = trip.name,
            onClose = { reviewing = false },
            onDone = { add, hide ->
                Store.updateTrip(trip.id) { it.copy(included = it.included + add, excluded = it.excluded + hide) }
                if (add.isNotEmpty()) Toast.makeText(context, "Added ${add.size} to ${trip.name}", Toast.LENGTH_SHORT).show()
                reviewing = false
            },
        )

        viewerIndex?.let { i ->
            ViewerScreen(
                items = ordered,
                startIndex = i,
                onClose = { viewerIndex = null },
                onEdited = { id -> Store.addMedia(trip.id, listOf(id)) },
                onRemove = { m ->
                    Store.removeMedia(trip.id, listOf(m.id))
                    Toast.makeText(context, "Removed from ${trip.name}", Toast.LENGTH_SHORT).show()
                    viewerIndex = null
                },
            )
        }
    }

    if (renamingTrip) TextDialog(
        title = if (trip.isFolder) "Rename folder" else "Rename trip", initial = trip.name, onDismiss = { renamingTrip = false },
    ) { v ->
        if (v.isNotBlank()) Store.updateTrip(trip.id) { it.copy(name = v, autoName = false) }
        renamingTrip = false
    }

    renamingDay?.let { day ->
        DayDialog(
            title = if (trip.isFolder) day.date.format(headerDateYear) else "Day ${day.number} · ${day.date.format(headerDate)}",
            name = trip.dayNames[day.key] ?: "",
            note = trip.notes[day.key] ?: "",
            place = trip.dayPlaces[day.key] ?: "",
            onDismiss = { renamingDay = null },
        ) { name, note, place ->
            Store.updateTrip(trip.id) {
                it.copy(
                    dayPlaces = if (place.isBlank()) it.dayPlaces - day.key else it.dayPlaces + (day.key to place),
                    dayNames = if (name.isBlank()) it.dayNames - day.key else it.dayNames + (day.key to name),
                    notes = if (note.isBlank()) it.notes - day.key else it.notes + (day.key to note),
                )
            }
            renamingDay = null
        }
    }

    if (confirmRemove) AlertDialog(
        onDismissRequest = { confirmRemove = false },
        title = { Text("Remove ${selected.size} from ${if (trip.isFolder) "this folder" else "this trip"}?") },
        text = { Text("They stay in your gallery. They just won't show here.") },
        confirmButton = {
            Button(onClick = {
                Store.removeMedia(trip.id, selected.toList())
                selected.clear()
                confirmRemove = false
            }) { Text("Remove") }
        },
        dismissButton = { TextButton(onClick = { confirmRemove = false }) { Text("Cancel") } },
    )

    if (moving) AddToFolderDialog(
        count = selected.size,
        excludeId = trip.id,
        onDismiss = { moving = false },
        onChoose = { target ->
            Store.addMedia(target.id, selected.toList())
            Toast.makeText(context, "Added ${selected.size} to ${target.name}", Toast.LENGTH_SHORT).show()
            selected.clear()
            moving = false
        },
    )

    if (confirmDelete) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text(if (trip.isFolder) "Delete this folder?" else "Delete this trip?") },
        text = { Text("Only the ${if (trip.isFolder) "folder" else "trip"} is removed. Your photos stay in your gallery.") },
        confirmButton = {
            Button(onClick = {
                confirmDelete = false
                com.tripfolder.app.geo.Schedules.cancel(context, trip)
                Store.deleteTrip(trip.id)
                onBack()
            }) { Text("Delete") }
        },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
    )

    if (placeOpen) PlaceDialog(
        title = "Where was ${trip.name}?",
        onDismiss = { placeOpen = false },
        onPick = { a -> setTripPlace(trip, a); placeOpen = false },
    )

    if (highlightsOpen) HighlightsDialog(trip, media.orEmpty(), onDismiss = { highlightsOpen = false })

    zipProgress?.let { (d, t) ->
        AlertDialog(
            onDismissRequest = {},
            title = { Text("Packing original photos…") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    LinearProgressIndicator(progress = { if (t == 0) 0f else d.toFloat() / t }, modifier = Modifier.fillMaxWidth())
                    Text("$d of $t")
                }
            },
            confirmButton = {},
        )
    }
}

private val headerDate = DateTimeFormatter.ofPattern("EEE, d MMM")
private val headerDateYear = DateTimeFormatter.ofPattern("EEE, d MMM yyyy")

@Composable
private fun DayHeader(
    day: Day,
    isFolder: Boolean,
    customName: String?,
    note: String?,
    place: String?,
    onRename: () -> Unit,
    onShare: () -> Unit,
) {
    Column {
    Row(
        Modifier.fillMaxWidth().padding(start = 12.dp, top = 22.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).clickable(onClick = onRename)) {
            // Folders hold photos from any dates, so "Day 37" would mean nothing there.
            val defaultTitle = if (isFolder) day.date.format(headerDateYear) else "Day ${day.number}"
            Text(customName ?: defaultTitle, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            val sub = buildList {
                if (customName != null) add(defaultTitle)
                if (!isFolder) add(day.date.format(headerDate))
                place?.let { add(it) }
                add("${day.media.size} photos")
            }.joinToString(" · ")
            Text(sub, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.outline)
        }
        IconButton(onClick = onRename) { Icon(Icons.Filled.Edit, "Name and notes for this day", Modifier.size(20.dp)) }
        IconButton(onClick = onShare) { Icon(Icons.Filled.Share, "Share day", Modifier.size(20.dp)) }
    }
    if (!note.isNullOrBlank()) {
        Text(
            note,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 10.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .clickable(onClick = onRename)
                .padding(12.dp),
        )
    } else {
        Text(
            "+ Add a note about this day",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.clickable(onClick = onRename).padding(start = 12.dp, bottom = 8.dp),
        )
    }
    }
}

@Composable
private fun DayDialog(title: String, name: String, note: String, place: String, onDismiss: () -> Unit, onSave: (String, String, String) -> Unit) {
    var n by remember { mutableStateOf(name) }
    var p by remember { mutableStateOf(place) }
    var t by remember { mutableStateOf(note) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(n, { n = it }, singleLine = true, label = { Text("Name this day") },
                    placeholder = { Text("e.g. Beach day") })
                OutlinedTextField(p, { p = it }, singleLine = true, label = { Text("Place") },
                    placeholder = { Text("e.g. Baga Beach, Old Manali") })
                OutlinedTextField(t, { t = it }, label = { Text("Journal note") },
                    placeholder = { Text("What did you do? What will you remember?") },
                    minLines = 4, maxLines = 10)
            }
        },
        confirmButton = { Button(onClick = { onSave(n.trim(), t.trim(), p.trim()) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Thumb(
    m: Media,
    isSelected: Boolean,
    selecting: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    Box(
        modifier
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
    ) {
        AsyncImage(model = m.uri, contentDescription = null, contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize().padding(if (isSelected) 8.dp else 0.dp))
        if (m.isVideo) Icon(
            Icons.Filled.PlayCircle, "Video",
            tint = Color.White, modifier = Modifier.align(Alignment.Center).size(36.dp),
        )
        if (selecting) Icon(
            Icons.Filled.CheckCircle,
            if (isSelected) "Selected" else "Not selected",
            tint = if (isSelected) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.7f),
            modifier = Modifier.align(Alignment.TopEnd).padding(6.dp).size(22.dp)
                .background(if (isSelected) Color.White else Color.Black.copy(alpha = 0.25f), CircleShape),
        )
    }
}

@Composable
private fun TextDialog(
    title: String,
    initial: String,
    hint: String? = null,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    var value by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(value, { value = it }, singleLine = true, placeholder = hint?.let { { Text(it) } })
        },
        confirmButton = { Button(onClick = { onSave(value.trim()) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}


/** Choose collage or video, watch it being made, then share or open it. */
@Composable
private fun HighlightsDialog(trip: Trip, media: List<Media>, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var working by remember { mutableStateOf<String?>(null) }
    var progress by remember { mutableStateOf(0f) }
    var result by remember { mutableStateOf<Pair<android.net.Uri, String>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    fun make(video: Boolean) {
        working = if (video) "Making your video…" else "Making your collage…"
        progress = 0f
        error = null
        scope.launch {
            val r = withContext(Dispatchers.Default) {
                runCatching {
                    if (video) com.tripfolder.app.share.Highlights.video(context, trip, media) { d, t -> progress = d.toFloat() / t } to "video/mp4"
                    else com.tripfolder.app.share.Highlights.collage(context, trip, media) to "image/jpeg"
                }
            }
            working = null
            r.onSuccess { result = it }.onFailure { error = it.message ?: "Something went wrong." }
        }
    }

    AlertDialog(
        onDismissRequest = { if (working == null) onDismiss() },
        title = { Text(if (result != null) "Your highlights are ready" else "Make highlights") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                val res = result
                when {
                    working != null -> {
                        Text(working!!)
                        if (progress > 0f) LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                        else LinearProgressIndicator(Modifier.fillMaxWidth())
                        Text("Keep the app open. Videos take about a minute.", style = MaterialTheme.typography.bodySmall)
                    }
                    res != null -> {
                        AsyncImage(
                            model = res.first, contentDescription = null, contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxWidth().aspectRatio(if (res.second.startsWith("video")) 9f / 16f else 4f / 5f)
                                .clip(RoundedCornerShape(12.dp)),
                        )
                        Text("Saved in your gallery under \"TripFolder Highlights\".", style = MaterialTheme.typography.bodySmall)
                    }
                    else -> {
                        Text("Turn this trip into something easy to share. It's made on your phone; nothing is uploaded.")
                        Button(onClick = { make(false) }, modifier = Modifier.fillMaxWidth()) { Text("Photo collage") }
                        Button(onClick = { make(true) }, modifier = Modifier.fillMaxWidth()) { Text("Slideshow video (9:16)") }
                        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    }
                }
            }
        },
        confirmButton = {
            result?.let { (uri, mime) ->
                Button(onClick = { com.tripfolder.app.share.Sharer.shareUri(context, uri, mime) }) { Text("Share") }
            }
        },
        dismissButton = {
            Row {
                result?.let { (uri, mime) ->
                    TextButton(onClick = { com.tripfolder.app.share.Sharer.openUri(context, uri, mime) }) { Text("Open") }
                }
                if (working == null) TextButton(onClick = onDismiss) { Text("Close") }
            }
        },
    )
}
