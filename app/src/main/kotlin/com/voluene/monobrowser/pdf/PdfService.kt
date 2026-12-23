package com.voluene.monobrowser.pdf

import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.pdf.LoadParams
import android.graphics.pdf.PdfRenderer
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.os.Parcel
import android.os.ParcelFileDescriptor
import android.os.Process
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Draws PDF pages in an isolated process (no permissions, no network, none of the app's files): the files come from the
 * web and the system's PDF library runs in the process that uses it. It gets an open file and returns pictures.
 */
class PdfService : Service() {
    private val documents = ArrayList<Document>()

    override fun onBind(intent: Intent?): IBinder = object : Binder() {
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code != OPEN || reply == null) return super.onTransact(code, data, reply, flags)
            data.enforceInterface(NAME)
            val file = ParcelFileDescriptor.CREATOR.createFromParcel(data)
            val password = data.readString()
            try {
                val document = Document(renderer(file, password))
                synchronized(documents) { documents += document }
                val sizes = document.sizes()
                reply.writeInt(OK)
                reply.writeIntArray(sizes)
                reply.writeStrongBinder(document)
            } catch (_: SecurityException) { // encrypted
                runCatching { file.close() }
                reply.setDataSize(0)
                reply.writeInt(LOCKED)
            } catch (_: Throwable) { // not a PDF, broken, out of memory
                runCatching { file.close() }
                reply.setDataSize(0)
                reply.writeInt(BROKEN)
            }
            return true
        }
    }

    private fun renderer(file: ParcelFileDescriptor, password: String?): PdfRenderer =
        if (Build.VERSION.SDK_INT >= 35 && password != null) PdfRenderer(file, LoadParams.Builder().setPassword(password).build())
        else PdfRenderer(file)

    private class Document(private val renderer: PdfRenderer) : Binder() {
        @Synchronized fun sizes(): IntArray {
            val count = renderer.pageCount.coerceAtMost(MAX_PAGES)
            val sizes = IntArray(count * 2)
            for (i in 0 until count) renderer.openPage(i).use { sizes[2 * i] = it.width; sizes[2 * i + 1] = it.height }
            return sizes
        }

        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code != RENDER || reply == null) return super.onTransact(code, data, reply, flags)
            data.enforceInterface(NAME)
            val page = data.readInt()
            val width = data.readInt()
            val height = data.readInt()
            val matrix = Matrix().apply { setScale(data.readFloat(), data.readFloat()); postTranslate(data.readFloat(), data.readFloat()) }
            try {
                val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                bitmap.eraseColor(Color.WHITE)
                synchronized(this) { renderer.openPage(page).use { it.render(bitmap, null, matrix, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY) } }
                reply.writeInt(OK)
                bitmap.writeToParcel(reply, 0)
                bitmap.recycle()
            } catch (_: Throwable) {
                reply.setDataSize(0)
                reply.writeInt(BROKEN)
            }
            return true
        }

        @Synchronized fun close() { runCatching { renderer.close() } }
    }

    override fun onDestroy() {
        super.onDestroy()
        // The process belongs to this service alone; a page that never finishes drawing ends with it.
        Process.killProcess(Process.myPid())
    }

    companion object {
        internal const val NAME = "com.voluene.monobrowser.pdf"
        internal const val OPEN = IBinder.FIRST_CALL_TRANSACTION
        internal const val RENDER = IBinder.FIRST_CALL_TRANSACTION + 1
        internal const val OK = 0
        internal const val LOCKED = 1
        internal const val BROKEN = 2
        private const val MAX_PAGES = 20_000

        /** True in the isolated process of this service: the app's own start-up must not run there. */
        fun isIsolated(): Boolean =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) Process.isIsolated() else Process.myUid() % 100_000 in 99_000..99_999
    }
}

/** The pages of an open document. */
interface PdfPages {
    val sizes: List<PageSize>

    /** The part of [page] that starts at ([left], [top]) when the page is [scaleX] x [scaleY] pixels per point; null when it cannot be drawn. */
    suspend fun render(page: Int, width: Int, height: Int, scaleX: Float, scaleY: Float, left: Float = 0f, top: Float = 0f): Bitmap?
}

sealed interface PdfOpen {
    class Ready(val pages: PdfPages) : PdfOpen
    data object Locked : PdfOpen
    data object Broken : PdfOpen
}

/** The app's side of [PdfService]: one connection per viewer. [onLost]: the drawing process is gone (main thread). */
class PdfClient(private val context: Context, private val onLost: () -> Unit) {
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val lane = Dispatchers.IO.limitedParallelism(1)
    private var service = CompletableDeferred<IBinder?>()
    private var bound = false

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            // A second connection is a new, empty process after a crash; that was reported already.
            service.complete(binder)
        }
        override fun onServiceDisconnected(name: ComponentName) = onLost()
        override fun onNullBinding(name: ComponentName) { service.complete(null) }
    }

    /** [file] is asked for again for every try (the call takes it over). */
    suspend fun open(password: String?, file: () -> ParcelFileDescriptor?): PdfOpen {
        if (!bound) bound = context.bindService(Intent(context, PdfService::class.java), connection, Context.BIND_AUTO_CREATE)
        val binder = if (bound) withTimeoutOrNull(BIND_TIMEOUT_MS) { service.await() } else null
        binder ?: return PdfOpen.Broken
        return withContext(lane) {
            val descriptor = runCatching(file).getOrNull() ?: return@withContext PdfOpen.Broken
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            try {
                data.writeInterfaceToken(PdfService.NAME)
                descriptor.writeToParcel(data, 0)
                data.writeString(password)
                binder.transact(PdfService.OPEN, data, reply, 0)
                when (reply.readInt()) {
                    PdfService.OK -> {
                        val sizes = reply.createIntArray() ?: IntArray(0)
                        val document = reply.readStrongBinder()
                        if (sizes.isEmpty() || document == null) PdfOpen.Broken
                        else PdfOpen.Ready(Remote(document, List(sizes.size / 2) { PageSize(sizes[2 * it], sizes[2 * it + 1]) }))
                    }
                    PdfService.LOCKED -> PdfOpen.Locked
                    else -> PdfOpen.Broken
                }
            } catch (_: Exception) { // the process died on this file
                PdfOpen.Broken
            } finally {
                data.recycle()
                reply.recycle()
                runCatching { descriptor.close() }
            }
        }
    }

    private inner class Remote(private val document: IBinder, override val sizes: List<PageSize>) : PdfPages {
        override suspend fun render(page: Int, width: Int, height: Int, scaleX: Float, scaleY: Float, left: Float, top: Float): Bitmap? = withContext(lane) {
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            try {
                data.writeInterfaceToken(PdfService.NAME)
                data.writeInt(page)
                data.writeInt(width)
                data.writeInt(height)
                data.writeFloat(scaleX)
                data.writeFloat(scaleY)
                data.writeFloat(-left)
                data.writeFloat(-top)
                document.transact(PdfService.RENDER, data, reply, 0)
                if (reply.readInt() == PdfService.OK) Bitmap.CREATOR.createFromParcel(reply) else null
            } catch (_: Exception) {
                null
            } catch (_: OutOfMemoryError) {
                null
            } finally {
                data.recycle()
                reply.recycle()
            }
        }
    }

    fun close() {
        if (bound) runCatching { context.unbindService(connection) }
        bound = false
    }

    private companion object {
        /** Starting the process takes a moment on a phone, long on a slow or busy one; the screen offers other apps meanwhile. */
        const val BIND_TIMEOUT_MS = 60_000L
    }
}
