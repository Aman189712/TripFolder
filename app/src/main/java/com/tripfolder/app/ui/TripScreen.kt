package com.tripfolder.app.ui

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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayCircle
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
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
fun TripScreen(trip: Trip, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var resumes by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) { resumes++; onPauseOrDispose { } }

    var media by remember { mutableStateOf<List<Media>?>(null) }
    LaunchedEffect(trip.startMs, trip.endMs, trip.excluded, resumes) {
        media = withContext(Dispatchers.IO) { MediaRepo.inWindow(context, trip.startMs, trip.endMs, trip.excluded) }
    }
    val days = remember(media) { groupDays(media.orEmpty()) }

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
                if (name != null) places[day.key] = name
            }
        }
    }

    var menu by remember { mutableStateOf(false) }
    var renamingTrip by remember { mutableStateOf(false) }
    var renamingDay by remember { mutableStateOf<Day?>(null) }
    var removing by remember { mutableStateOf<Media?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    var zipProgress by remember { mutableStateOf<Pair<Int, Int>?>(null) }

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

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
                },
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
                    IconButton(onClick = { media?.let { Sharer.shareOriginals(context, it, trip.name) } }) {
                        Icon(Icons.Filled.Share, "Share trip")
                    }
                    IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "More") }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(text = { Text("Rename trip") }, onClick = { menu = false; renamingTrip = true })
                        DropdownMenuItem(
                            text = { Text("Export as ZIP (original quality)") },
                            onClick = { menu = false; media?.let { exportZip(it, trip.name) } },
                        )
                        if (trip.isActive) DropdownMenuItem(
                            text = { Text("End trip now") },
                            onClick = { menu = false; Store.endActiveTrip() },
                        )
                        DropdownMenuItem(text = { Text("Delete trip") }, onClick = { menu = false; confirmDelete = true })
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
            list.isEmpty() -> Box(Modifier.fillMaxSize().padding(pad).padding(32.dp), contentAlignment = Alignment.Center) {
                Text(
                    if (trip.isActive) "No photos yet. Photos you take during this trip will show up here, sorted by day."
                    else "No photos found for these dates.",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.outline,
                )
            }
            else -> LazyVerticalGrid(
                columns = GridCells.Fixed(3),
                modifier = Modifier.fillMaxSize().padding(pad),
                contentPadding = PaddingValues(start = 2.dp, end = 2.dp, bottom = 48.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                days.forEach { day ->
                    item(key = "h" + day.key, span = { GridItemSpan(maxLineSpan) }) {
                        DayHeader(
                            day = day,
                            customName = trip.dayNames[day.key],
                            place = places[day.key],
                            onRename = { renamingDay = day },
                            onShare = { Sharer.shareOriginals(context, day.media, "Day ${day.number}") },
                        )
                    }
                    item(key = "c" + day.key, span = { GridItemSpan(maxLineSpan) }) {
                        Thumb(day.cover, Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(12.dp)),
                            onClick = { Sharer.open(context, day.cover) }, onLongClick = { removing = day.cover })
                    }
                    items(day.media.filter { it.id != day.cover.id }, key = { it.id }) { m ->
                        Thumb(m, Modifier.aspectRatio(1f), onClick = { Sharer.open(context, m) }, onLongClick = { removing = m })
                    }
                }
            }
        }
    }

    if (renamingTrip) TextDialog(
        title = "Rename trip", initial = trip.name, onDismiss = { renamingTrip = false },
    ) { v ->
        if (v.isNotBlank()) Store.updateTrip(trip.id) { it.copy(name = v, autoName = false) }
        renamingTrip = false
    }

    renamingDay?.let { day ->
        TextDialog(
            title = "Name Day ${day.number}",
            initial = trip.dayNames[day.key] ?: "",
            hint = "e.g. Beach day (leave empty to reset)",
            onDismiss = { renamingDay = null },
        ) { v ->
            Store.updateTrip(trip.id) {
                it.copy(dayNames = if (v.isBlank()) it.dayNames - day.key else it.dayNames + (day.key to v))
            }
            renamingDay = null
        }
    }

    removing?.let { m ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text("Remove from trip?") },
            text = { Text("It stays in your gallery. It just won't show in this trip.") },
            confirmButton = {
                Button(onClick = {
                    Store.updateTrip(trip.id) { it.copy(excluded = it.excluded + m.id) }
                    removing = null
                }) { Text("Remove") }
            },
            dismissButton = { TextButton(onClick = { removing = null }) { Text("Cancel") } },
        )
    }

    if (confirmDelete) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text("Delete this trip?") },
        text = { Text("Only the trip is removed. Your photos stay in your gallery.") },
        confirmButton = {
            Button(onClick = { confirmDelete = false; Store.deleteTrip(trip.id); onBack() }) { Text("Delete trip") }
        },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
    )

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

@Composable
private fun DayHeader(day: Day, customName: String?, place: String?, onRename: () -> Unit, onShare: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(start = 12.dp, top = 22.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).clickable(onClick = onRename)) {
            Text(
                customName ?: "Day ${day.number}",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
            )
            val sub = buildList {
                if (customName != null) add("Day ${day.number}")
                add(day.date.format(headerDate))
                place?.let { add(it) }
                add("${day.media.size} photos")
            }.joinToString(" · ")
            Text(sub, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.outline)
        }
        IconButton(onClick = onRename) { Icon(Icons.Filled.Edit, "Rename day", Modifier.size(20.dp)) }
        IconButton(onClick = onShare) { Icon(Icons.Filled.Share, "Share day", Modifier.size(20.dp)) }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Thumb(m: Media, modifier: Modifier, onClick: () -> Unit, onLongClick: () -> Unit) {
    Box(
        modifier
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
    ) {
        AsyncImage(model = m.uri, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        if (m.isVideo) Icon(
            Icons.Filled.PlayCircle, "Video",
            tint = Color.White, modifier = Modifier.align(Alignment.Center).size(36.dp),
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
