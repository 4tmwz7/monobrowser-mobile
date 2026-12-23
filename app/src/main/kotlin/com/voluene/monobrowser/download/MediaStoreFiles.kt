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

    override fun publish(uri: String): String? {
        val at = Uri.parse(uri)
        val shown = runCatching { resolver.update(at, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null) }.getOrDefault(0)
        return if (shown > 0) nameOf(at) else null
    }

    private fun nameOf(uri: Uri): String? = runCatching {
        resolver.query(uri, arrayOf(MediaStore.Downloads.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
    }.getOrNull()

    override fun keep(uri: String) {
        // Setting it again moves the day the system would clear the file away.
        runCatching { resolver.update(Uri.parse(uri), ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 1) }, null, null) }
    }

    override fun delete(uri: String) {
        if (uri.isNotEmpty()) runCatching { resolver.delete(Uri.parse(uri), null, null) }
    }

    override fun exists(uri: String): Boolean =
        runCatching { resolver.openFileDescriptor(Uri.parse(uri), "r")?.use { true } == true }.getOrDefault(false)
}
