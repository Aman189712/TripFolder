package com.tripfolder.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.tripfolder.app.media.Media
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val arrivedFmt = DateTimeFormatter.ofPattern("EEE d MMM")

/**
 * Photos that arrived from friends (WhatsApp etc.) around the trip. The user picks the
 * ones that belong; the rest are hidden from this trip for good.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReceivedReview(
    candidates: List<Media>,
    tripName: String,
    onClose: () -> Unit,
    onDone: (add: List<Long>, hide: List<Long>) -> Unit,
) {
    BackHandler(onBack = onClose)
    val picked = remember { mutableStateListOf<Long>() }
    val zone = ZoneId.systemDefault()
    val byDay = remember(candidates) {
        candidates.groupBy { Instant.ofEpochMilli(it.takenMs).atZone(zone).toLocalDate() }.toSortedMap()
    }

    Surface(Modifier.fillMaxSize()) {
        Scaffold(
            topBar = {
                TopAppBar(
                    navigationIcon = { IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                    title = {
                        Column {
                            Text(if (picked.isEmpty()) "Photos friends sent" else "${picked.size} selected", fontWeight = FontWeight.Bold)
                            Text("Tap the ones from $tripName", style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.outline)
                        }
                    },
                    actions = {
                        TextButton(onClick = {
                            if (picked.size == candidates.size) picked.clear()
                            else { picked.clear(); picked.addAll(candidates.map { it.id }) }
                        }) { Text(if (picked.size == candidates.size) "Select none" else "Select all") }
                    },
                )
            },
            bottomBar = {
                Row(
                    Modifier.fillMaxWidth().navigationBarsPadding().padding(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OutlinedButton(
                        onClick = { onDone(emptyList(), candidates.map { it.id }) },
                        modifier = Modifier.weight(1f),
                    ) { Text("None are from it") }
                    Button(
                        enabled = picked.isNotEmpty(),
                        onClick = { onDone(picked.toList(), candidates.map { it.id }.filterNot { it in picked }) },
                        modifier = Modifier.weight(1f),
                    ) { Text("Add ${picked.size}") }
                }
            },
        ) { pad ->
            LazyVerticalGrid(
                columns = GridCells.Fixed(3),
                modifier = Modifier.fillMaxSize().padding(pad),
                contentPadding = PaddingValues(2.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Text(
                        "WhatsApp removes the original date when photos are sent normally, so these are grouped by the day they arrived. " +
                            "Tip: ask friends to send photos as a Document. They then keep their real date and go into the right day automatically.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.outline,
                        modifier = Modifier.padding(10.dp),
                    )
                }
                byDay.forEach { (day, list) ->
                    item(key = "d$day", span = { GridItemSpan(maxLineSpan) }) {
                        Text("Arrived ${day.format(arrivedFmt)}", style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 10.dp, top = 14.dp, bottom = 6.dp))
                    }
                    items(list, key = { it.id }) { m ->
                        val sel = m.id in picked
                        Box(
                            Modifier.aspectRatio(1f).background(MaterialTheme.colorScheme.surfaceVariant)
                                .clickable { if (!picked.remove(m.id)) picked.add(m.id) },
                        ) {
                            AsyncImage(model = m.uri, contentDescription = null, contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize().padding(if (sel) 8.dp else 0.dp))
                            if (m.isVideo) Icon(Icons.Filled.PlayCircle, "Video", tint = Color.White,
                                modifier = Modifier.align(Alignment.Center).size(30.dp))
                            Icon(
                                Icons.Filled.CheckCircle, if (sel) "Selected" else "Not selected",
                                tint = if (sel) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.7f),
                                modifier = Modifier.align(Alignment.TopEnd).padding(6.dp).size(22.dp)
                                    .background(if (sel) Color.White else Color.Black.copy(alpha = 0.25f), CircleShape),
                            )
                        }
                    }
                }
            }
        }
    }
}
