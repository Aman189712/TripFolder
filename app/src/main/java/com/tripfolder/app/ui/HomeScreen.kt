package com.tripfolder.app.ui

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private data class TripSummary(val count: Int, val cover: Uri?)

@Composable
fun HomeScreen(onOpenTrip: (String) -> Unit) {
    val context = LocalContext.current
    val state by Store.state.collectAsState()
    val scan by ScanRunner.progress.collectAsState()

    var resumes by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) { resumes++; onPauseOrDispose { } }

    var suggestion by remember { mutableStateOf<TripDetector.AwaySuggestion?>(null) }
    var summaries by remember { mutableStateOf<Map<String, TripSummary>>(emptyMap()) }
    var showStart by remember { mutableStateOf(false) }

    // First launch: look for past trips.
    LaunchedEffect(state.pastScanDone) {
        if (!state.pastScanDone) ScanRunner.start(context)
    }
    // On every return to the app: backup trip detection + naming new trips.
    LaunchedEffect(resumes, state.home) {
        withContext(Dispatchers.IO) {
            TripDetector.refreshAutoNames(context)
            suggestion = TripDetector.checkRecentAway(context)
        }
    }
    LaunchedEffect(state.trips, resumes) {
        summaries = withContext(Dispatchers.IO) {
            state.trips.associate { t ->
                val media = MediaRepo.inWindow(context, t.startMs, t.endMs, t.excluded)
                val cover = media.filterNot { it.isVideo }.let { it.getOrNull(it.size / 2) } ?: media.firstOrNull()
                t.id to TripSummary(media.size, cover?.uri)
            }
        }
    }

    val active = state.activeTrip
    val past = state.trips.filter { !it.isActive }.sortedByDescending { it.startMs }

    Scaffold(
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
                Column {
                    Text("Your trips", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                    state.home?.label?.let {
                        Text("Home: $it", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.outline)
                    }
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
                                Text(
                                    when (p.found) {
                                        0 -> "No past trips found. Photos need location tags, so check your camera settings."
                                        1 -> "We found 1 past trip!"
                                        else -> "We found ${p.found} past trips!"
                                    },
                                    style = MaterialTheme.typography.titleMedium,
                                )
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

            if (active != null) {
                item {
                    TripCard(active, summaries[active.id], live = true, onClick = { onOpenTrip(active.id) })
                }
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

            items(past, key = { it.id }) { t ->
                TripCard(t, summaries[t.id], live = false, onClick = { onOpenTrip(t.id) })
            }
            item { Spacer(Modifier.padding(40.dp)) }
        }
    }

    if (showStart) StartTripDialog(onDismiss = { showStart = false }) { name ->
        Store.startTrip(name.ifBlank { "Trip" }, System.currentTimeMillis(), TripSource.MANUAL, autoName = name.isBlank())
        showStart = false
    }
}

@Composable
private fun TripCard(t: Trip, summary: TripSummary?, live: Boolean, onClick: () -> Unit) {
    Card(
        Modifier.fillMaxWidth().clickable(onClick = onClick),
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
    val start = Instant.ofEpochMilli(t.startMs).atZone(zone)
    val end = t.endMs?.let { Instant.ofEpochMilli(it).atZone(zone) } ?: return "Since ${start.format(dayFmt)}"
    return if (start.toLocalDate() == end.toLocalDate()) start.format(dayYearFmt)
    else "${start.format(dayFmt)} – ${end.format(dayYearFmt)}"
}
