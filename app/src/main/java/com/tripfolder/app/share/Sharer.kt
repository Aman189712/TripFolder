package com.tripfolder.app.share

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import com.tripfolder.app.media.Media
import java.io.File
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Sharing always sends the original files, never re-encoded copies.
 * The Android share sheet includes Quick Share for nearby phones.
 */
object Sharer {

    fun shareOriginals(context: Context, items: List<Media>, title: String) {
        if (items.isEmpty()) return
        val uris = ArrayList<Uri>(items.map { it.uri })
        val type = when {
            items.all { !it.isVideo } -> "image/*"
            items.all { it.isVideo } -> "video/*"
            else -> "*/*"
        }
        val send = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            this.type = type
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            clipData = ClipData.newRawUri(title, uris.first()).also { clip ->
                uris.drop(1).forEach { clip.addItem(ClipData.Item(it)) }
            }
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(
            Intent.createChooser(send, title).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    /**
     * Packs the originals into one ZIP with no compression (photos are already
     * compressed, so this is fast and changes nothing). Good for WhatsApp "Document".
     */
    fun buildZip(context: Context, items: List<Media>, name: String, onProgress: (Int, Int) -> Unit): File {
        val dir = File(context.cacheDir, "exports").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() } // keep only the latest export
        val safe = name.replace(Regex("[^A-Za-z0-9 _-]"), "").trim().ifBlank { "Trip" }
        val zip = File(dir, "$safe.zip")
        val used = HashSet<String>()
        ZipOutputStream(zip.outputStream().buffered()).use { out ->
            out.setLevel(Deflater.NO_COMPRESSION)
            items.forEachIndexed { i, m ->
                var entry = m.displayName
                var n = 1
                while (!used.add(entry)) entry = "${n++}_${m.displayName}"
                context.contentResolver.openInputStream(m.uri)?.use { input ->
                    out.putNextEntry(ZipEntry(entry).apply { time = m.takenMs })
                    input.copyTo(out)
                    out.closeEntry()
                }
                onProgress(i + 1, items.size)
            }
        }
        return zip
    }

    fun shareFile(context: Context, file: File) {
        val uri = FileProvider.getUriForFile(context, context.packageName + ".files", file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "application/zip"
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newRawUri(file.name, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(
            Intent.createChooser(send, "Share ${file.name}").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    /** Hands the photo to the phone's editor (Google Photos, Samsung Gallery…). */
    fun edit(context: Context, m: Media) {
        val edit = Intent(Intent.ACTION_EDIT).apply {
            setDataAndType(m.uri, m.mime)
            // Read-only: we can't hand out write access to photos other apps own (that made Edit silently fail).
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(edit, "Edit with").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(chooser) }.onFailure {
            android.widget.Toast.makeText(context, "No other photo editor found on this phone.", android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    fun shareUri(context: Context, uri: Uri, mime: String) {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newRawUri("", uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(send, "Share").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    fun openUri(context: Context, uri: Uri, mime: String) {
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    fun open(context: Context, m: Media) {
        val view = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(m.uri, m.mime)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(view) }
    }
}
