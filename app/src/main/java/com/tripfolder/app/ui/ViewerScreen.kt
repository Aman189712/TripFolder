package com.tripfolder.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.RemoveCircleOutline
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.tripfolder.app.media.Media
import com.tripfolder.app.share.Sharer
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val viewerDate = DateTimeFormatter.ofPattern("EEE, d MMM yyyy · h:mm a")

/**
 * Full-screen viewer: swipe between photos, pinch or double-tap to zoom, tap to
 * hide the controls. Edit hands the photo to the phone's own editor.
 */
@Composable
fun ViewerScreen(
    items: List<Media>,
    startIndex: Int,
    onClose: () -> Unit,
    onRemove: ((Media) -> Unit)? = null,
    onEdited: ((Long) -> Unit)? = null,
) {
    val context = LocalContext.current
    BackHandler(onBack = onClose)
    if (items.isEmpty()) {
        androidx.compose.runtime.LaunchedEffect(Unit) { onClose() }
        return
    }
    val pager = rememberPagerState(initialPage = startIndex.coerceIn(0, items.lastIndex)) { items.size }
    var controls by remember { mutableStateOf(true) }
    var editing by remember { mutableStateOf<Media?>(null) }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        HorizontalPager(state = pager, modifier = Modifier.fillMaxSize(), key = { items[it].id }) { page ->
            val m = items[page]
            if (m.isVideo) {
                Box(Modifier.fillMaxSize().clickable { Sharer.open(context, m) }, contentAlignment = Alignment.Center) {
                    AsyncImage(model = m.uri, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
                    Icon(Icons.Filled.PlayCircle, "Play video", tint = Color.White, modifier = Modifier.size(72.dp))
                }
            } else {
                ZoomableImage(m, onTap = { controls = !controls })
            }
        }

        if (controls) {
            val m = items[pager.currentPage]
            Row(
                Modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.45f)).statusBarsPadding().padding(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = Color.White) }
                Column(Modifier.weight(1f)) {
                    Text(
                        Instant.ofEpochMilli(m.takenMs).atZone(ZoneId.systemDefault()).format(viewerDate),
                        color = Color.White, style = MaterialTheme.typography.bodyMedium,
                    )
                    Text("${pager.currentPage + 1} of ${items.size}", color = Color.White.copy(alpha = 0.7f),
                        style = MaterialTheme.typography.bodySmall)
                }
            }
            Row(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                    .background(Color.Black.copy(alpha = 0.45f)).navigationBarsPadding().padding(vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                ViewerAction(Icons.Filled.Share, "Share") { Sharer.shareOriginals(context, listOf(m), "Share") }
                if (!m.isVideo) ViewerAction(Icons.Filled.Edit, "Edit") { editing = m }
                if (!m.isVideo) ViewerAction(Icons.Filled.OpenInNew, "Other app") { Sharer.edit(context, m) }
                onRemove?.let { remove ->
                    ViewerAction(Icons.Filled.RemoveCircleOutline, "Remove from trip") { remove(m) }
                }
            }
        }

        editing?.let { m ->
            EditorScreen(media = m, onClose = { editing = null }, onSaved = { id -> editing = null; onEdited?.invoke(id) })
        }
    }
}

@Composable
private fun ViewerAction(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    Column(Modifier.clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(icon, null, tint = Color.White)
        Text(label, color = Color.White, style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun ZoomableImage(m: Media, onTap: () -> Unit) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    val state = rememberTransformableState { zoom, pan, _ ->
        scale = (scale * zoom).coerceIn(1f, 5f)
        offset = if (scale == 1f) Offset.Zero else offset + pan * scale
    }
    Box(
        Modifier
            .fillMaxSize()
            .pointerInput(m.id) {
                detectTapGestures(
                    onTap = { onTap() },
                    onDoubleTap = {
                        if (scale > 1f) { scale = 1f; offset = Offset.Zero } else scale = 2.5f
                    },
                )
            }
            // When not zoomed, one-finger swipes go to the pager to change photo.
            .transformable(state, canPan = { scale > 1f }),
    ) {
        AsyncImage(
            model = m.uri,
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize().graphicsLayer {
                scaleX = scale; scaleY = scale
                translationX = offset.x; translationY = offset.y
            },
        )
    }
}
