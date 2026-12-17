package com.tripfolder.app.share

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.provider.MediaStore
import com.tripfolder.app.data.Trip
import com.tripfolder.app.media.Media
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.min

/**
 * Turns a trip into something easy to share: a collage image or a short
 * slideshow video. Everything is made on the phone; nothing is uploaded.
 * Results are saved in "TripFolder Highlights" albums, which trips ignore.
 */
object Highlights {
    private const val TEAL = 0xFF0F5257.toInt()
    private const val SAND = 0xFFF4E9D8.toInt()
    private const val SUNSET = 0xFFF2994A.toInt()
    private val zone get() = ZoneId.systemDefault()

    /** One photo from each day first, then evenly spread extras; oldest first. Photos only. */
    fun pick(media: List<Media>, max: Int): List<Media> {
        val photos = media.filterNot { it.isVideo }.sortedBy { it.takenMs }
        if (photos.size <= max) return photos
        val byDay = photos.groupBy { Instant.ofEpochMilli(it.takenMs - 4 * 3600_000L).atZone(zone).toLocalDate() }
        val chosen = LinkedHashSet<Media>()
        byDay.values.forEach { day -> if (chosen.size < max) chosen += day[day.size / 2] }
        var step = photos.size.toFloat() / max
        var i = 0f
        while (chosen.size < max && i < photos.size) { chosen += photos[i.toInt()]; i += step }
        return chosen.sortedBy { it.takenMs }
    }

    private fun decode(context: Context, uri: Uri, maxSide: Int): Bitmap? = runCatching {
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { d, info, _ ->
            d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val s = min(1f, maxSide.toFloat() / maxOf(info.size.width, info.size.height))
            if (s < 1f) d.setTargetSize((info.size.width * s).toInt().coerceAtLeast(1), (info.size.height * s).toInt().coerceAtLeast(1))
        }
    }.getOrNull()

    /** Draws [bmp] filling [dst] (cropping the edges), zoomed in by [zoom] from the centre. */
    private fun drawCover(c: Canvas, bmp: Bitmap, dst: RectF, zoom: Float = 1f, paint: Paint? = null) {
        val dstRatio = dst.width() / dst.height()
        var sw = bmp.width.toFloat(); var sh = bmp.height.toFloat()
        if (sw / sh > dstRatio) sw = sh * dstRatio else sh = sw / dstRatio
        sw /= zoom; sh /= zoom
        val l = (bmp.width - sw) / 2; val t = (bmp.height - sh) / 2
        c.drawBitmap(bmp, Rect(l.toInt(), t.toInt(), (l + sw).toInt(), (t + sh).toInt()), dst, paint ?: Paint(Paint.FILTER_BITMAP_FLAG))
    }

    private fun subtitle(trip: Trip, place: String?): String {
        val f = DateTimeFormatter.ofPattern("d MMM yyyy")
        val a = Instant.ofEpochMilli(trip.startMs).atZone(zone).toLocalDate()
        val b = trip.endMs?.let { Instant.ofEpochMilli(it - 4 * 3600_000L - 1).atZone(zone).toLocalDate() }
        val dates = if (trip.isFolder) "" else if (b == null || b == a) a.format(f) else "${a.format(DateTimeFormatter.ofPattern("d MMM"))} – ${b.format(f)}"
        return listOfNotNull(dates.ifBlank { null }, place).joinToString(" · ")
    }

    /** Shrinks the text size until [text] fits in [width]. */
    private fun fit(paint: Paint, text: String, width: Float, start: Float) {
        paint.textSize = start
        while (paint.measureText(text) > width && paint.textSize > 20f) paint.textSize *= 0.92f
    }

    // ---------------- Collage ----------------

    fun collage(context: Context, trip: Trip, media: List<Media>): Uri {
        val chosen = pick(media, 9)
        require(chosen.isNotEmpty()) { "This trip has no photos yet." }
        val w = 2160; val h = 2700 // 4:5, the shape Instagram and WhatsApp show best
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        c.drawColor(SAND)

        // Header
        val header = 400f
        c.drawRect(0f, 0f, w.toFloat(), header, Paint().apply { color = TEAL })
        val title = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; typeface = Typeface.DEFAULT_BOLD }
        fit(title, trip.name, w - 160f, 120f)
        c.drawText(trip.name, 80f, 200f, title)
        val sub = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = SAND; textSize = 56f }
        c.drawText(subtitle(trip, trip.city), 80f, 300f, sub)
        c.drawRect(80f, 340f, 240f, 352f, Paint().apply { color = SUNSET })

        // Grid
        val (cols, rows) = when (chosen.size) { 1 -> 1 to 1; 2 -> 1 to 2; 3 -> 1 to 3; 4 -> 2 to 2; 5, 6 -> 2 to 3; 7, 8 -> 2 to 4; else -> 3 to 3 }
        val n = min(chosen.size, cols * rows)
        val gap = 16f; val pad = 40f
        val gridTop = header + pad
        val cellW = (w - 2 * pad - (cols - 1) * gap) / cols
        val cellH = (h - gridTop - pad - (rows - 1) * gap) / rows
        for (i in 0 until n) {
            val bmp = decode(context, chosen[i].uri, 1400) ?: continue
            val col = i % cols; val row = i / cols
            val l = pad + col * (cellW + gap); val t = gridTop + row * (cellH + gap)
            drawCover(c, bmp, RectF(l, t, l + cellW, t + cellH))
            bmp.recycle()
        }
        val uri = saveImage(context, out, trip.name)
        out.recycle()
        return uri
    }

    private fun safeName(name: String) = name.replace(Regex("[^A-Za-z0-9 _-]"), "").trim().ifBlank { "Trip" }

    private fun saveImage(context: Context, bmp: Bitmap, name: String): Uri {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "${safeName(name)} collage ${System.currentTimeMillis() / 1000}.jpg")
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/TripFolder Highlights")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val r = context.contentResolver
        val uri = r.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: error("Couldn't save the collage")
        r.openOutputStream(uri)?.use { bmp.compress(Bitmap.CompressFormat.JPEG, 92, it) }
        r.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
        return uri
    }

    // ---------------- Slideshow video ----------------

    private sealed class Slide(val seconds: Float) {
        object Title : Slide(2.5f)
        class Photo(val media: Media, val caption: String) : Slide(2.6f)
        object End : Slide(1.6f)
    }

    /**
     * A vertical (9:16) slideshow: title card, photos with a slow zoom and
     * cross-fades, then an end card. No music, so it's safe to post anywhere.
     */
    fun video(context: Context, trip: Trip, media: List<Media>, onProgress: (Int, Int) -> Unit): Uri {
        val chosen = pick(media, 15)
        require(chosen.isNotEmpty()) { "This trip has no photos yet." }
        val first = Instant.ofEpochMilli(chosen.first().takenMs - 4 * 3600_000L).atZone(zone).toLocalDate()
        val dayFmt = DateTimeFormatter.ofPattern("EEE d MMM")
        val slides = buildList {
            add(Slide.Title)
            chosen.forEach { m ->
                val d = Instant.ofEpochMilli(m.takenMs - 4 * 3600_000L).atZone(zone).toLocalDate()
                val n = java.time.temporal.ChronoUnit.DAYS.between(first, d) + 1
                val label = if (trip.isFolder) d.format(dayFmt) else "Day $n · ${d.format(dayFmt)}"
                add(Slide.Photo(m, trip.dayNames[d.toString()] ?: label))
            }
            add(Slide.End)
        }

        val file = File(context.cacheDir, "highlight.mp4").apply { delete() }
        val sizes = listOf(1080 to 1920, 720 to 1280)
        var lastError: Throwable? = null
        for ((w, h) in sizes) {
            try {
                encode(context, trip, slides, w, h, file, onProgress)
                return saveVideo(context, file, trip.name)
            } catch (e: Throwable) {
                lastError = e // some phones can't encode 1080p; try smaller
                file.delete()
            }
        }
        throw lastError ?: IllegalStateException("Couldn't make the video")
    }

    private fun encode(
        context: Context, trip: Trip, slides: List<Slide>, w: Int, h: Int, file: File,
        onProgress: (Int, Int) -> Unit,
    ) {
        val fps = 30
        val frameUs = 1_000_000L / fps
        val fade = 0.6f
        // Slide i starts when the previous one starts fading out.
        val starts = FloatArray(slides.size)
        for (i in 1 until slides.size) starts[i] = starts[i - 1] + slides[i - 1].seconds - fade
        val total = starts.last() + slides.last().seconds
        val frames = (total * fps).toInt()

        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, if (w >= 1080) 10_000_000 else 5_000_000)
            setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }
        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        val surface = codec.createInputSurface()
        codec.start()
        val muxer = MediaMuxer(file.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var track = -1
        var muxing = false
        var written = 0L
        val info = MediaCodec.BufferInfo()

        fun drain(end: Boolean) {
            if (end) codec.signalEndOfInputStream()
            var idle = 0
            while (true) {
                val idx = codec.dequeueOutputBuffer(info, 10_000)
                when {
                    idx == MediaCodec.INFO_TRY_AGAIN_LATER -> { if (!end || ++idle > 300) return }
                    idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        track = muxer.addTrack(codec.outputFormat); muxer.start(); muxing = true
                    }
                    idx >= 0 -> {
                        val buf = codec.getOutputBuffer(idx)
                        if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) info.size = 0
                        if (buf != null && info.size > 0 && muxing) {
                            // Frames are drawn faster than real time, so set the timing ourselves.
                            info.presentationTimeUs = written * frameUs
                            buf.position(info.offset); buf.limit(info.offset + info.size)
                            muxer.writeSampleData(track, buf, info)
                            written++
                        }
                        codec.releaseOutputBuffer(idx, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                    }
                }
            }
        }

        val cache = HashMap<Int, Bitmap>()
        fun bitmapFor(i: Int): Bitmap? {
            val s = slides[i] as? Slide.Photo ?: return null
            cache[i]?.let { return it }
            // Keep at most the current and next photo in memory.
            cache.keys.filter { it < i - 1 }.forEach { cache.remove(it)?.recycle() }
            return decode(context, s.media.uri, maxOf(w, h))?.also { cache[i] = it }
        }

        val bg = Paint().apply { color = TEAL }
        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; typeface = Typeface.DEFAULT_BOLD }
        val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = SAND; textSize = w * 0.045f }
        val capPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE; textSize = w * 0.042f; typeface = Typeface.DEFAULT_BOLD
            setShadowLayer(8f, 0f, 2f, Color.argb(160, 0, 0, 0))
        }
        val accent = Paint().apply { color = SUNSET }
        val full = RectF(0f, 0f, w.toFloat(), h.toFloat())

        fun drawSlide(c: Canvas, i: Int, local: Float, alpha: Int) {
            val layer = c.saveLayerAlpha(full, alpha)
            when (val s = slides[i]) {
                Slide.Title, Slide.End -> {
                    c.drawRect(full, bg)
                    val name = trip.name
                    fit(titlePaint, name, w * 0.84f, w * 0.10f)
                    c.drawText(name, w * 0.08f, h * 0.46f, titlePaint)
                    c.drawRect(w * 0.08f, h * 0.48f, w * 0.22f, h * 0.48f + 10f, accent)
                    val sub = if (s == Slide.End) "Made with TripFolder" else subtitle(trip, trip.city)
                    fit(subPaint, sub, w * 0.84f, w * 0.045f)
                    c.drawText(sub, w * 0.08f, h * 0.53f, subPaint)
                }
                is Slide.Photo -> {
                    c.drawColor(Color.BLACK)
                    bitmapFor(i)?.let { drawCover(c, it, full, zoom = 1f + 0.08f * (local / s.seconds)) }
                    c.drawText(s.caption, w * 0.06f, h * 0.93f, capPaint)
                }
            }
            c.restoreToCount(layer)
        }

        try {
            for (f in 0 until frames) {
                val t = f.toFloat() / fps
                val canvas = surface.lockHardwareCanvas()
                try {
                    canvas.drawColor(Color.BLACK)
                    val active = slides.indices.filter { t >= starts[it] && t < starts[it] + slides[it].seconds }
                    active.forEachIndexed { k, i ->
                        val local = t - starts[i]
                        val alpha = if (k == 0) 255 else (255 * (local / fade)).toInt().coerceIn(0, 255)
                        drawSlide(canvas, i, local, alpha)
                    }
                } finally {
                    surface.unlockCanvasAndPost(canvas)
                }
                drain(false)
                if (f % 10 == 0) onProgress(f, frames)
            }
            drain(true)
            onProgress(frames, frames)
        } finally {
            cache.values.forEach { it.recycle() }
            runCatching { codec.stop() }; codec.release(); surface.release()
            if (muxing) runCatching { muxer.stop() }
            muxer.release()
        }
        check(written > 0) { "No video frames were written" }
    }

    private fun saveVideo(context: Context, file: File, name: String): Uri {
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, "${safeName(name)} highlights ${System.currentTimeMillis() / 1000}.mp4")
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/TripFolder Highlights")
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        val r = context.contentResolver
        val uri = r.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values) ?: error("Couldn't save the video")
        r.openOutputStream(uri)?.use { out -> file.inputStream().use { it.copyTo(out) } }
        r.update(uri, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null)
        file.delete()
        return uri
    }
}
