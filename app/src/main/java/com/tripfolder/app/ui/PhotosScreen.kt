package com.tripfolder.app.ui

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Luggage
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.tripfolder.app.data.Store
import com.tripfolder.app.data.Trip
import com.tripfolder.app.media.Media
import com.tripfolder.app.media.MediaRepo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val monthFmt = DateTimeFormatter.ofPattern("MMMM yyyy")

/**
 * The whole gallery, newest first. Tap to view; long-press (or tap while
 * selecting) to pick photos, then add them to a trip or folder.
 * If [targetTripId] is set we came from a trip's "Add photos", so selecting
 * starts straight away and the button adds to that trip.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun PhotosScreen(targetTripId: String?, onClose: () -> Unit) {
    val context = LocalContext.current
    val state by Store.state.collectAsState()
    val target = state.trips.firstOrNull { it.id == targetTripId }

    var all by remember { mutableStateOf<List<Media>?>(null) }
    LaunchedEffect(Unit) { all = withContext(Dispatchers.IO) { MediaRepo.allMedia(context) } }

    val selected = remember { mutableStateListOf<Long>() }
    var selecting by remember { mutableStateOf(target != null) }
    var chooseFolder by remember { mutableStateOf(false) }
    var viewerIndex by remember { mutableStateOf<Int?>(null) }

    BackHandler {
        if (selecting && target == null) { selecting = false; selected.clear() } else onClose()
    }

    fun toggle(m: Media) { if (!selected.remove(m.id)) selected.add(m.id) }

    fun addTo(trip: Trip) {
        Store.addMedia(trip.id, selected.toList())
        Toast.makeText(context, "Added ${selected.size} to ${trip.name}", Toast.LENGTH_SHORT).show()
        selected.clear()
        if (target != null) onClose() else selecting = false
    }

    Box(Modifier.fillMaxSize()) {
    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = { IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                title = {
                    Column {
                        Text(
                            when {
                                selected.isNotEmpty() -> "${selected.size} selected"
                                target != null -> "Add to ${target.name}"
                                else -> "All photos"
                            },
                            fontWeight = FontWeight.Bold,
                        )
                        if (selected.isEmpty()) Text(
                            if (selecting) "Tap photos to select them" else "Long-press to select photos",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline,
                        )
                    }
                },
                actions = {
                    if (selecting && target == null) TextButton(onClick = { selecting = false; selected.clear() }) { Text("Cancel") }
                },
            )
        },
        floatingActionButton = {
            if (selected.isNotEmpty()) ExtendedFloatingActionButton(
                onClick = { if (target != null) addTo(target) else chooseFolder = true },
                icon = { Icon(Icons.Filled.CreateNewFolder, null) },
                text = { Text(if (target != null) "Add ${selected.size}" else "Add to folder") },
            )
        },
    ) { pad ->
        val list = all
        if (list == null) {
            LinearProgressIndicator(Modifier.fillMaxWidth().padding(pad))
            return@Scaffold
        }
        val zone = ZoneId.systemDefault()
        val months = remember(list) { list.groupBy { YearMonth.from(Instant.ofEpochMilli(it.takenMs).atZone(zone)) } }
        val inTarget = remember(target, list) { target?.let { t -> MediaRepo.forTrip(context, t).map { it.id }.toSet() } ?: emptySet() }

        LazyVerticalGrid(
            columns = GridCells.Fixed(4),
            modifier = Modifier.fillMaxSize().padding(pad),
            contentPadding = PaddingValues(start = 2.dp, end = 2.dp, bottom = 96.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            months.forEach { (month, media) ->
                item(key = "m$month", span = { GridItemSpan(maxLineSpan) }) {
                    Text(month.format(monthFmt), style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 10.dp, top = 18.dp, bottom = 6.dp))
                }
                items(media, key = { it.id }) { m ->
                    val isSel = m.id in selected
                    val already = m.id in inTarget
                    Box(
                        Modifier
                            .aspectRatio(1f)
                            .background(MaterialTheme.colorScheme.surfaceVariant)
                            .combinedClickable(
                                onClick = {
                                    when {
                                        already -> Unit
                                        selecting -> toggle(m)
                                        else -> viewerIndex = list.indexOf(m)
                                    }
                                },
                                onLongClick = { if (!already) { selecting = true; toggle(m) } },
                            ),
                    ) {
                        AsyncImage(model = m.uri, contentDescription = null, contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize().padding(if (isSel) 8.dp else 0.dp))
                        if (m.isVideo) Icon(Icons.Filled.PlayCircle, "Video", tint = Color.White,
                            modifier = Modifier.align(Alignment.Center).size(28.dp))
                        if (already) Box(Modifier.fillMaxSize().background(Color.White.copy(alpha = 0.55f))) {
                            Text("Added", Modifier.align(Alignment.Center), style = MaterialTheme.typography.labelSmall)
                        }
                        if (isSel) Icon(Icons.Filled.CheckCircle, "Selected", tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.align(Alignment.TopEnd).padding(4.dp).size(22.dp)
                                .background(Color.White, androidx.compose.foundation.shape.CircleShape))
                    }
                }
            }
        }
    }

    if (chooseFolder) AddToFolderDialog(
        count = selected.size,
        onDismiss = { chooseFolder = false },
        onChoose = { chooseFolder = false; addTo(it) },
    )

    viewerIndex?.let { i ->
        all?.let { list -> ViewerScreen(items = list, startIndex = i, onClose = { viewerIndex = null }) }
    }
    }
}

/** Pick a trip/folder to put photos in, or make a new folder. */
@Composable
fun AddToFolderDialog(count: Int, excludeId: String? = null, onDismiss: () -> Unit, onChoose: (Trip) -> Unit) {
    val state by Store.state.collectAsState()
    val choices = state.trips.filter { !it.suggested && it.id != excludeId }
        .sortedWith(compareByDescending<Trip> { it.isActive }.thenByDescending { it.startMs })
    var newName by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add $count to…") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("New folder", style = MaterialTheme.typography.labelLarge)
                OutlinedTextField(newName, { newName = it }, singleLine = true,
                    placeholder = { Text("e.g. Family, Receipts, Best of 2026") }, modifier = Modifier.fillMaxWidth())
                Button(onClick = { onChoose(Store.newFolder(newName.trim())) }, enabled = newName.isNotBlank()) {
                    Text("Create and add")
                }
                if (choices.isNotEmpty()) {
                    HorizontalDivider(Modifier.padding(vertical = 4.dp))
                    Text("Or an existing one", style = MaterialTheme.typography.labelLarge)
                    LazyColumn(Modifier.heightIn(max = 280.dp)) {
                        items(choices, key = { it.id }) { t ->
                            ListItem(
                                headlineContent = { Text(t.name) },
                                supportingContent = { Text(dateRange(t)) },
                                leadingContent = { Icon(if (t.isFolder) Icons.Filled.Folder else Icons.Filled.Luggage, null) },
                                modifier = Modifier.clickable { onChoose(t) },
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
