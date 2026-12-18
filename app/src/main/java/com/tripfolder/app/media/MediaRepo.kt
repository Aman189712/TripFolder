package com.tripfolder.app.media

import android.content.ContentUris
import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.MediaStore
import android.provider.MediaStore.Files.FileColumns
import androidx.exifinterface.media.ExifInterface

data class Media(
    val id: Long,
    val uri: Uri,
    val isVideo: Boolean,
    val takenMs: Long,
    val path: String,
    val displayName: String,
    val mime: String,
    /** False when the file had no "date taken" and we fell back to when it was copied onto the phone. */
    val hasTakenDate: Boolean = true,
)

data class LatLng(val lat: Double, val lng: Double)

object MediaRepo {

    private val MESSAGING = listOf("whatsapp", "telegram", "signal", "instagram", "snapchat", "messenger")

    fun isScreenshotOrOurs(path: String): Boolean {
        val p = path.lowercase()
        return "tripfolder highlights" in p || "screenshot" in p || "screenrecord" in p || "screen_record" in p
    }

    /** Came in through a chat app (WhatsApp, Telegram…) rather than this phone's camera. */
    fun isReceived(path: String): Boolean {
        val p = path.lowercase()
        return MESSAGING.any { it in p }
    }

    private val WHATSAPP_NAME = Regex("""-WA\d+""", RegexOption.IGNORE_CASE)

    /** Arrived from someone else: chat apps, downloads, Bluetooth. */
    fun isFromOthers(path: String): Boolean {
        val p = path.lowercase()
        return isReceived(p) || "download" in p || "bluetooth" in p
    }

    /**
     * For received files, Android often fills "date taken" with the time the file was saved,
     * i.e. when it arrived. Treat that as no date. WhatsApp's normal sending (files named
     * like IMG-20261216-WA0012) always strips the real date.
     */
    private fun looksUndated(name: String, takenMs: Long, modifiedMs: Long): Boolean =
        WHATSAPP_NAME.containsMatchIn(name) || kotlin.math.abs(takenMs - modifiedMs) < 3 * 60_000L

    /** Never for the past-trip scan: screenshots and anything received from others. */
    fun isNoise(path: String): Boolean = isScreenshotOrOurs(path) || isReceived(path)

    /**
     * For trips: screenshots are out. Received photos are in only if they still carry their
     * real "date taken" (sent as a WhatsApp document, Quick Share, Drive…). WhatsApp's normal
     * sending strips that date, and those go through the "Photos friends sent" review instead.
     */
    fun belongsByDate(m: Media): Boolean =
        !isScreenshotOrOurs(m.path) && (!isReceived(m.path) || m.hasTakenDate)

    /**
     * Photos and videos taken between [startMs] and [endMs] (null = now), oldest first.
     * Uses DATE_TAKEN, falling back to DATE_ADDED for files without it.
     */
    fun inWindow(context: Context, startMs: Long, endMs: Long?, excluded: Set<Long> = emptySet()): List<Media> {
        val end = endMs ?: (System.currentTimeMillis() + 60_000)
        val sel = "(${FileColumns.MEDIA_TYPE} = ? OR ${FileColumns.MEDIA_TYPE} = ?) AND (" +
            "(${FileColumns.DATE_TAKEN} >= ? AND ${FileColumns.DATE_TAKEN} < ?) OR " +
            "((${FileColumns.DATE_TAKEN} IS NULL OR ${FileColumns.DATE_TAKEN} = 0) AND " +
            "${FileColumns.DATE_ADDED} >= ? AND ${FileColumns.DATE_ADDED} < ?))"
        val args = arrayOf(
            FileColumns.MEDIA_TYPE_IMAGE.toString(), FileColumns.MEDIA_TYPE_VIDEO.toString(),
            startMs.toString(), end.toString(),
            (startMs / 1000).toString(), (end / 1000).toString(),
        )
        return query(context, sel, args)
            .filter { belongsByDate(it) && it.id !in excluded }
            .sortedBy { it.takenMs }
    }

    /**
     * Photos that arrived through chat apps (or downloads) without their original date,
     * between [fromMs] and [toMs]. Candidates for "Photos friends sent".
     */
    fun receivedBetween(context: Context, fromMs: Long, toMs: Long): List<Media> =
        query(
            context,
            "(${FileColumns.MEDIA_TYPE} = ? OR ${FileColumns.MEDIA_TYPE} = ?) AND ${FileColumns.DATE_ADDED} >= ? AND ${FileColumns.DATE_ADDED} < ?",
            arrayOf(
                FileColumns.MEDIA_TYPE_IMAGE.toString(), FileColumns.MEDIA_TYPE_VIDEO.toString(),
                (fromMs / 1000).toString(), (toMs / 1000).toString(),
            ),
        ).filter { !it.hasTakenDate && isFromOthers(it.path) }
            .filterNot { isScreenshotOrOurs(it.path) }
            .sortedBy { it.takenMs }

    /** Everything in a trip or folder: photos inside its dates plus ones added by hand, oldest first. */
    fun forTrip(context: Context, t: com.tripfolder.app.data.Trip): List<Media> {
        val inDates = if (t.isFolder) emptyList() else inWindow(context, t.startMs, t.endMs, t.excluded)
        val extra = byIds(context, t.included - t.excluded - inDates.map { it.id }.toSet())
        return (inDates + extra).sortedBy { it.takenMs }
    }

    fun byIds(context: Context, ids: Collection<Long>): List<Media> =
        ids.chunked(500).flatMap { chunk ->
            query(
                context,
                "${FileColumns._ID} IN (${chunk.joinToString(",") { "?" }})",
                chunk.map { it.toString() }.toTypedArray(),
            )
        }

    /** The whole gallery (photos and videos), newest first. Used by the photo picker. */
    fun allMedia(context: Context): List<Media> =
        query(
            context,
            "${FileColumns.MEDIA_TYPE} = ? OR ${FileColumns.MEDIA_TYPE} = ?",
            arrayOf(FileColumns.MEDIA_TYPE_IMAGE.toString(), FileColumns.MEDIA_TYPE_VIDEO.toString()),
        ).sortedByDescending { it.takenMs }

    /** Every camera photo (images only), oldest first. Used for the past-trip scan. */
    fun allPhotos(context: Context): List<Media> =
        query(context, "${FileColumns.MEDIA_TYPE} = ?", arrayOf(FileColumns.MEDIA_TYPE_IMAGE.toString()))
            .filterNot { isNoise(it.path) }
            .sortedBy { it.takenMs }

    private fun query(context: Context, selection: String, args: Array<String>): List<Media> {
        val projection = arrayOf(
            FileColumns._ID, FileColumns.MEDIA_TYPE, FileColumns.DATE_TAKEN, FileColumns.DATE_ADDED,
            FileColumns.RELATIVE_PATH, FileColumns.BUCKET_DISPLAY_NAME, FileColumns.DISPLAY_NAME,
            FileColumns.MIME_TYPE,
            FileColumns.DATE_MODIFIED,
        )
        val out = ArrayList<Media>()
        val collection = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL)
        runCatching {
            context.contentResolver.query(collection, projection, selection, args, null)?.use { c ->
                val iId = c.getColumnIndexOrThrow(FileColumns._ID)
                val iType = c.getColumnIndexOrThrow(FileColumns.MEDIA_TYPE)
                val iTaken = c.getColumnIndexOrThrow(FileColumns.DATE_TAKEN)
                val iAdded = c.getColumnIndexOrThrow(FileColumns.DATE_ADDED)
                val iPath = c.getColumnIndexOrThrow(FileColumns.RELATIVE_PATH)
                val iBucket = c.getColumnIndexOrThrow(FileColumns.BUCKET_DISPLAY_NAME)
                val iName = c.getColumnIndexOrThrow(FileColumns.DISPLAY_NAME)
                val iMime = c.getColumnIndexOrThrow(FileColumns.MIME_TYPE)
                val iModified = c.getColumnIndexOrThrow(FileColumns.DATE_MODIFIED)
                while (c.moveToNext()) {
                    val id = c.getLong(iId)
                    val video = c.getInt(iType) == FileColumns.MEDIA_TYPE_VIDEO
                    val taken = if (c.isNull(iTaken)) 0L else c.getLong(iTaken)
                    val relPath = (c.getString(iPath) ?: "") + "/" + (c.getString(iBucket) ?: "")
                    val name = c.getString(iName) ?: ""
                    val modifiedMs = c.getLong(iModified) * 1000
                    val base = if (video) MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                    else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                    out += Media(
                        id = id,
                        uri = ContentUris.withAppendedId(base, id),
                        isVideo = video,
                        takenMs = if (taken > 0) taken else c.getLong(iAdded) * 1000,
                        hasTakenDate = taken > 0 && !(isFromOthers(relPath) && looksUndated(name, taken, modifiedMs)),
                        path = (c.getString(iPath) ?: "") + "/" + (c.getString(iBucket) ?: ""),
                        displayName = c.getString(iName) ?: "$id",
                        mime = c.getString(iMime) ?: if (video) "video/*" else "image/*",
                    )
                }
            }
        }
        return out
    }

    /** GPS position stored inside the file, or null if the camera didn't tag it. */
    fun location(context: Context, media: Media): LatLng? = runCatching {
        if (media.isVideo) videoLocation(context, media.uri) else photoLocation(context, media.uri)
    }.getOrNull()

    private fun photoLocation(context: Context, uri: Uri): LatLng? {
        // Without setRequireOriginal Android strips the GPS tags before we see them.
        val original = runCatching { MediaStore.setRequireOriginal(uri) }.getOrDefault(uri)
        context.contentResolver.openInputStream(original)?.use { input ->
            val latLng = ExifInterface(input).latLong ?: return null
            if (latLng[0] == 0.0 && latLng[1] == 0.0) return null
            return LatLng(latLng[0], latLng[1])
        }
        return null
    }

    private fun videoLocation(context: Context, uri: Uri): LatLng? {
        val r = MediaMetadataRetriever()
        try {
            val original = runCatching { MediaStore.setRequireOriginal(uri) }.getOrDefault(uri)
            r.setDataSource(context, original)
            // Format: "+15.5528+073.7517/"
            val s = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_LOCATION) ?: return null
            val m = Regex("([+-]\\d+(?:\\.\\d+)?)([+-]\\d+(?:\\.\\d+)?)").find(s) ?: return null
            return LatLng(m.groupValues[1].toDouble(), m.groupValues[2].toDouble())
        } finally {
            runCatching { r.release() }
        }
    }
}
