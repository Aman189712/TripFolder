package com.tripfolder.app.ui

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.ColorMatrixColorFilter
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Paint
import android.provider.MediaStore
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.RotateLeft
import androidx.compose.material.icons.automirrored.filled.RotateRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Flip
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.exifinterface.media.ExifInterface
import com.tripfolder.app.media.Media
import com.tripfolder.app.media.MediaRepo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.abs
import kotlin.math.min

private const val MAX_SIDE = 3000 // big enough for sharp prints, small enough for phone memory

/** Crop rectangle as fractions (0..1) of the rotated image. */
private data class CropRect(val l: Float, val t: Float, val r: Float, val b: Float)

private fun adjustMatrix(brightness: Float, contrast: Float, saturation: Float, warmth: Float): android.graphics.ColorMatrix {
    val m = android.graphics.ColorMatrix().apply { setSaturation(saturation) }
    val t = 128f * (1 - contrast) + brightness * 255f
    m.postConcat(android.graphics.ColorMatrix(floatArrayOf(
        contrast, 0f, 0f, 0f, t,
        0f, contrast, 0f, 0f, t,
        0f, 0f, contrast, 0f, t,
        0f, 0f, 0f, 1f, 0f,
    )))
    m.postConcat(android.graphics.ColorMatrix(floatArrayOf(
        1 + 0.15f * warmth, 0f, 0f, 0f, 0f,
        0f, 1f, 0f, 0f, 0f,
        0f, 0f, 1 - 0.15f * warmth, 0f, 0f,
        0f, 0f, 0f, 1f, 0f,
    )))
    return m
}

private fun loadBitmap(context: Context, m: Media): Bitmap {
    val src = ImageDecoder.createSource(context.contentResolver, m.uri)
    return ImageDecoder.decodeBitmap(src) { decoder, info, _ ->
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        val w = info.size.width; val h = info.size.height
        val scale = min(1f, MAX_SIDE.toFloat() / maxOf(w, h))
        if (scale < 1f) decoder.setTargetSize((w * scale).toInt(), (h * scale).toInt())
    }
}

private fun transform(base: Bitmap, rotation: Int, flipped: Boolean): Bitmap {
    if (rotation == 0 && !flipped) return base
    val mx = Matrix().apply {
        if (flipped) postScale(-1f, 1f)
        postRotate(rotation.toFloat())
    }
    return Bitmap.createBitmap(base, 0, 0, base.width, base.height, mx, true)
}

/** Writes the edited picture as a NEW photo, keeping the original's date and location. Returns its MediaStore id. */
private fun saveCopy(
    context: Context,
    original: Media,
    image: Bitmap,
    crop: CropRect,
    matrix: android.graphics.ColorMatrix,
): Long {
    val left = (crop.l * image.width).toInt().coerceIn(0, image.width - 1)
    val top = (crop.t * image.height).toInt().coerceIn(0, image.height - 1)
    val w = ((crop.r - crop.l) * image.width).toInt().coerceIn(1, image.width - left)
    val h = ((crop.b - crop.t) * image.height).toInt().coerceIn(1, image.height - top)
    val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    android.graphics.Canvas(out).drawBitmap(
        image,
        android.graphics.Rect(left, top, left + w, top + h),
        android.graphics.Rect(0, 0, w, h),
        Paint(Paint.FILTER_BITMAP_FLAG).apply { colorFilter = ColorMatrixColorFilter(matrix) },
    )

    val base = original.displayName.substringBeforeLast('.')
    val values = ContentValues().apply {
        put(MediaStore.Images.Media.DISPLAY_NAME, "${base}_edited_${System.currentTimeMillis() / 1000}.jpg")
        put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
        put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/TripFolder")
        put(MediaStore.Images.Media.DATE_TAKEN, original.takenMs)
        put(MediaStore.Images.Media.IS_PENDING, 1)
    }
    val resolver = context.contentResolver
    val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
        ?: error("Couldn't create the new photo")
    try {
        resolver.openOutputStream(uri)?.use { out.compress(Bitmap.CompressFormat.JPEG, 95, it) }
            ?: error("Couldn't write the new photo")
        // Copy date and place into the file itself, so every gallery app files it correctly.
        val location = MediaRepo.location(context, original)
        resolver.openFileDescriptor(uri, "rw")?.use { fd ->
            val exif = ExifInterface(fd.fileDescriptor)
            val time = Instant.ofEpochMilli(original.takenMs).atZone(ZoneId.systemDefault())
            exif.setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, time.format(DateTimeFormatter.ofPattern("yyyy:MM:dd HH:mm:ss")))
            exif.setAttribute(ExifInterface.TAG_OFFSET_TIME_ORIGINAL, time.format(DateTimeFormatter.ofPattern("xxx")))
            location?.let { exif.setLatLong(it.lat, it.lng) }
            exif.saveAttributes()
        }
    } catch (e: Exception) {
        resolver.delete(uri, null, null)
        throw e
    } finally {
        out.recycle()
    }
    resolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
    return ContentUris.parseId(uri)
}

/**
 * The built-in photo editor: crop, rotate, flip and colour adjustments.
 * Always saves a new copy; the original photo is never touched.
 */
@Composable
fun EditorScreen(media: Media, onClose: () -> Unit, onSaved: (newId: Long) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    BackHandler(onBack = onClose)

    var base by remember { mutableStateOf<Bitmap?>(null) }
    var loadError by remember { mutableStateOf(false) }
    LaunchedEffect(media.id) {
        base = withContext(Dispatchers.IO) { runCatching { loadBitmap(context, media) }.getOrNull() }
        if (base == null) loadError = true
    }

    var rotation by remember { mutableIntStateOf(0) }
    var flipped by remember { mutableStateOf(false) }
    val image = remember(base, rotation, flipped) { base?.let { transform(it, rotation, flipped) } }
    val preview: ImageBitmap? = remember(image) { image?.asImageBitmap() }

    var crop by remember { mutableStateOf(CropRect(0f, 0f, 1f, 1f)) }
    var aspect by remember { mutableStateOf<Float?>(null) } // width / height in pixels, null = free
    var brightness by remember { mutableFloatStateOf(0f) }
    var contrast by remember { mutableFloatStateOf(1f) }
    var saturation by remember { mutableFloatStateOf(1f) }
    var warmth by remember { mutableFloatStateOf(0f) }
    var tab by remember { mutableIntStateOf(0) }
    var saving by remember { mutableStateOf(false) }

    val matrix = remember(brightness, contrast, saturation, warmth) { adjustMatrix(brightness, contrast, saturation, warmth) }
    val filter = remember(matrix) { ColorFilter.colorMatrix(androidx.compose.ui.graphics.ColorMatrix(matrix.array.copyOf())) }

    /** Largest centred crop with the chosen shape. */
    fun applyAspect(a: Float?) {
        aspect = a
        val img = image ?: return
        if (a == null) { crop = CropRect(0f, 0f, 1f, 1f); return }
        val imgRatio = img.width.toFloat() / img.height
        crop = if (a > imgRatio) {
            val hFrac = imgRatio / a
            CropRect(0f, (1 - hFrac) / 2, 1f, (1 + hFrac) / 2)
        } else {
            val wFrac = a / imgRatio
            CropRect((1 - wFrac) / 2, 0f, (1 + wFrac) / 2, 1f)
        }
    }

    fun rotate(by: Int) {
        rotation = ((rotation + by) % 360 + 360) % 360
        crop = CropRect(0f, 0f, 1f, 1f)
        aspect = null
    }

    Column(Modifier.fillMaxSize().background(Color.Black)) {
        Row(
            Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onClose) { Icon(Icons.Filled.Close, "Cancel", tint = Color.White) }
            Text("Edit", color = Color.White, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            TextButton(onClick = {
                brightness = 0f; contrast = 1f; saturation = 1f; warmth = 0f
                rotation = 0; flipped = false; crop = CropRect(0f, 0f, 1f, 1f); aspect = null
            }) { Text("Reset", color = Color.White) }
            Button(
                enabled = image != null && !saving,
                onClick = {
                    val img = image ?: return@Button
                    saving = true
                    scope.launch {
                        val result = withContext(Dispatchers.IO) { runCatching { saveCopy(context, media, img, crop, matrix) } }
                        saving = false
                        result.onSuccess {
                            Toast.makeText(context, "Saved as a new photo. Your original is unchanged.", Toast.LENGTH_SHORT).show()
                            onSaved(it)
                        }.onFailure {
                            Toast.makeText(context, "Couldn't save: ${it.message}", Toast.LENGTH_LONG).show()
                        }
                    }
                },
            ) { Text(if (saving) "Saving…" else "Save copy") }
        }

        // Preview with crop frame
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
            val bmp = preview
            when {
                loadError -> Text("Couldn't open this photo for editing.", color = Color.White)
                bmp == null -> CircularProgressIndicator()
                else -> {
                    val boxW = constraints.maxWidth.toFloat()
                    val boxH = constraints.maxHeight.toFloat()
                    val s = min(boxW / bmp.width, boxH / bmp.height)
                    val dw = bmp.width * s; val dh = bmp.height * s
                    val ox = (boxW - dw) / 2; val oy = (boxH - dh) / 2
                    val cropping = tab == 0

                    Canvas(
                        Modifier.fillMaxSize().pointerInput(cropping, aspect, bmp) {
                            if (!cropping) return@pointerInput
                            var handle = -1 // 0..3 corners (tl, tr, bl, br), 4 = move
                            detectDragGestures(
                                onDragStart = { p ->
                                    val c = crop
                                    val corners = listOf(
                                        Offset(ox + c.l * dw, oy + c.t * dh), Offset(ox + c.r * dw, oy + c.t * dh),
                                        Offset(ox + c.l * dw, oy + c.b * dh), Offset(ox + c.r * dw, oy + c.b * dh),
                                    )
                                    val near = corners.indexOfFirst { (it - p).getDistance() < 60.dp.toPx() }
                                    handle = if (near >= 0) near else 4
                                },
                                onDrag = { change, d ->
                                    change.consume()
                                    val dx = d.x / dw; val dy = d.y / dh
                                    val c = crop
                                    val minF = 0.08f
                                    val next: CropRect? = when (handle) {
                                        4 -> {
                                            val w = c.r - c.l; val h = c.b - c.t
                                            val l = (c.l + dx).coerceIn(0f, 1f - w); val t = (c.t + dy).coerceIn(0f, 1f - h)
                                            CropRect(l, t, l + w, t + h)
                                        }
                                        else -> {
                                            var l = c.l; var t = c.t; var r = c.r; var b = c.b
                                            when (handle) {
                                                0 -> { l = (l + dx).coerceIn(0f, r - minF); t = (t + dy).coerceIn(0f, b - minF) }
                                                1 -> { r = (r + dx).coerceIn(l + minF, 1f); t = (t + dy).coerceIn(0f, b - minF) }
                                                2 -> { l = (l + dx).coerceIn(0f, r - minF); b = (b + dy).coerceIn(t + minF, 1f) }
                                                3 -> { r = (r + dx).coerceIn(l + minF, 1f); b = (b + dy).coerceIn(t + minF, 1f) }
                                            }
                                            aspect?.let { a ->
                                                // Keep the chosen shape: height follows width.
                                                val hFrac = ((r - l) * dw / a) / dh
                                                if (handle == 0 || handle == 1) t = (b - hFrac) else b = (t + hFrac)
                                            }
                                            if (t < 0f || b > 1f) null else CropRect(l, t, r, b)
                                        }
                                    }
                                    if (next != null) crop = next
                                },
                            )
                        },
                    ) {
                        drawImage(
                            bmp,
                            dstOffset = IntOffset(ox.toInt(), oy.toInt()),
                            dstSize = IntSize(dw.toInt(), dh.toInt()),
                            colorFilter = filter,
                        )
                        if (cropping) {
                            val c = Rect(ox + crop.l * dw, oy + crop.t * dh, ox + crop.r * dw, oy + crop.b * dh)
                            val shade = Color.Black.copy(alpha = 0.55f)
                            drawRect(shade, Offset(ox, oy), Size(dw, c.top - oy))
                            drawRect(shade, Offset(ox, c.bottom), Size(dw, oy + dh - c.bottom))
                            drawRect(shade, Offset(ox, c.top), Size(c.left - ox, c.height))
                            drawRect(shade, Offset(c.right, c.top), Size(ox + dw - c.right, c.height))
                            drawRect(Color.White, c.topLeft, c.size, style = Stroke(2.dp.toPx()))
                            // Rule-of-thirds guides
                            for (i in 1..2) {
                                val x = c.left + c.width * i / 3; val y = c.top + c.height * i / 3
                                drawLine(Color.White.copy(alpha = 0.4f), Offset(x, c.top), Offset(x, c.bottom), 1.dp.toPx())
                                drawLine(Color.White.copy(alpha = 0.4f), Offset(c.left, y), Offset(c.right, y), 1.dp.toPx())
                            }
                            val r = 9.dp.toPx()
                            listOf(c.topLeft, c.topRight, c.bottomLeft, c.bottomRight).forEach { drawCircle(Color.White, r, it) }
                        }
                    }
                }
            }
        }

        // Tools
        Column(Modifier.fillMaxWidth().background(Color(0xFF151515)).navigationBarsPadding()) {
            TabRow(selectedTabIndex = tab, containerColor = Color(0xFF151515), contentColor = Color.White) {
                Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("Crop & rotate") })
                Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("Adjust") })
            }
            if (tab == 0) {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = { rotate(-90) }) { Icon(Icons.AutoMirrored.Filled.RotateLeft, "Rotate left", tint = Color.White) }
                    IconButton(onClick = { rotate(90) }) { Icon(Icons.AutoMirrored.Filled.RotateRight, "Rotate right", tint = Color.White) }
                    IconButton(onClick = { flipped = !flipped; crop = CropRect(0f, 0f, 1f, 1f); aspect = null }) {
                        Icon(Icons.Filled.Flip, "Flip", tint = Color.White)
                    }
                    listOf<Pair<String, Float?>>("Free" to null, "Square" to 1f, "4:3" to 4f / 3, "3:4" to 3f / 4, "16:9" to 16f / 9)
                        .forEach { (label, a) ->
                            FilterChip(
                                selected = aspect == a,
                                onClick = { applyAspect(a) },
                                label = { Text(label, color = Color.White) },
                            )
                        }
                }
                Text(
                    "Drag the corners to crop, or drag inside the frame to move it.",
                    color = Color.White.copy(alpha = 0.6f),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(start = 16.dp, bottom = 12.dp),
                )
            } else {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    AdjustSlider("Brightness", brightness, -0.4f..0.4f) { brightness = it }
                    AdjustSlider("Contrast", contrast, 0.6f..1.6f) { contrast = it }
                    AdjustSlider("Saturation", saturation, 0f..2f) { saturation = it }
                    AdjustSlider("Warmth", warmth, -1f..1f) { warmth = it }
                }
            }
        }
    }
}

@Composable
private fun AdjustSlider(label: String, value: Float, range: ClosedFloatingPointRange<Float>, onChange: (Float) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = Color.White, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.width(92.dp))
        Slider(
            value = value, onValueChange = onChange, valueRange = range,
            modifier = Modifier.weight(1f),
            colors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = MaterialTheme.colorScheme.secondary),
        )
    }
}
