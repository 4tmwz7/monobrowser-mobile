package com.voluene.monobrowser.download

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import java.io.FileOutputStream

/** The public Downloads folder through MediaStore (Android 10+, no permission): partial files are "pending", so nobody else sees them. */
@RequiresApi(Build.VERSION_CODES.Q)
class MediaStoreFiles(context: Context) : DownloadFiles {
    private val resolver = context.applicationContext.contentResolver

    override fun create(name: String, mimeType: String): String? = runCatching {
        resolver.insert(
            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
            ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name)
                put(MediaStore.Downloads.MIME_TYPE, mimeType)
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                put(MediaStore.Downloads.IS_PENDING, 1)
            },
        )?.toString()
    }.getOrNull()

    override fun open(uri: String): DownloadSink =
        Sink(resolver.openFileDescriptor(Uri.parse(uri), "rw") ?: throw java.io.FileNotFoundException(uri))

    private class Sink(private val descriptor: ParcelFileDescriptor) : DownloadSink {
        private val out = FileOutputStream(descriptor.fileDescriptor)
        private val channel = out.channel.also { it.position(it.size()) }
        override val size: Long get() = channel.size()
        override fun truncate(size: Long) {
            channel.truncate(size)
            channel.position(size)
        }
        override fun write(buffer: ByteArray, count: Int) = out.write(buffer, 0, count)
        override fun sync() = descriptor.fileDescriptor.sync()
        override fun close() {
            runCatching { out.close() }
            runCatching { descriptor.close() }
        }
    }

    override fun readHead(uri: String, max: Int): ByteArray {
        val head = ByteArray(max)
        var size = 0
        resolver.openInputStream(Uri.parse(uri))?.use { input ->
            while (size < max) {
                val n = input.read(head, size, max - size)
                if (n < 0) break
                size += n
            }
        }
        return head.copyOf(size)
    }

    override fun publish(uri: String, name: String, mimeType: String): String? {
        val at = Uri.parse(uri)
        val (current, type) = describe(at)
        // Renamed only when the download got another name or type: a copy number MediaStore gave it stays.
        if (current == null || type != mimeType || !DownloadNames.isCopyOf(current, name)) {
            for (n in 0..MAX_COPIES) {
                val candidate = if (n == 0) name else DownloadNames.numbered(name, n)
                val renamed = show(at, ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, candidate)
                    put(MediaStore.Downloads.MIME_TYPE, mimeType)
                })
                if (renamed) return describe(at).first ?: candidate
            }
        }
        return if (show(at, ContentValues())) describe(at).first ?: current ?: name else null
    }

    private fun show(uri: Uri, values: ContentValues): Boolean = runCatching {
        values.put(MediaStore.Downloads.IS_PENDING, 0)
        resolver.update(uri, values, null, null) > 0
    }.getOrDefault(false)

    /** The file's name and type as MediaStore has them. */
    private fun describe(uri: Uri): Pair<String?, String?> = runCatching {
        resolver.query(uri, arrayOf(MediaStore.Downloads.DISPLAY_NAME, MediaStore.Downloads.MIME_TYPE), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) to it.getString(1) else null }
    }.getOrNull() ?: (null to null)

    override fun keep(uri: String) {
        // Setting it again moves the day the system would clear the file away.
        runCatching { resolver.update(Uri.parse(uri), ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 1) }, null, null) }
    }

    override fun delete(uri: String) {
        if (uri.isNotEmpty()) runCatching { resolver.delete(Uri.parse(uri), null, null) }
    }

    override fun exists(uri: String): Boolean =
        runCatching { resolver.openFileDescriptor(Uri.parse(uri), "r")?.use { true } == true }.getOrDefault(false)

    private companion object {
        const val MAX_COPIES = 30
    }
}
