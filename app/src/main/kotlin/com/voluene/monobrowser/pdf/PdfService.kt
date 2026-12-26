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
import android.os.DeadObjectException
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
    /** Viewers share the service; each keeps one document. */
    private val documents = PerClient<IBinder, Document>()

    override fun onBind(intent: Intent?): IBinder = object : Binder() {
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code == CLOSE) {
                data.enforceInterface(NAME)
                documents.close(data.readStrongBinder() ?: return false)
                return true
            }
            if (code != OPEN || reply == null) return super.onTransact(code, data, reply, flags)
            data.enforceInterface(NAME)
            val client = data.readStrongBinder() ?: return false
            val file = ParcelFileDescriptor.CREATOR.createFromParcel(data)
            val password = data.readString()
            documents.close(client)
            try {
                val document = Document(renderer(file, password))
                val sizes = document.closingOnFailure { it.sizes() }
                documents.put(client, document)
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

    private class Document(private val renderer: PdfRenderer) : Binder(), AutoCloseable {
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

        @Synchronized override fun close() { runCatching { renderer.close() } }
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
        internal const val CLOSE = IBinder.FIRST_CALL_TRANSACTION + 2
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
    /** The drawing process died meanwhile; the client's `onLost` has been called. */
    data object Lost : PdfOpen
}

/**
 * The app's side of [PdfService]: one per viewer. [onLost]: the drawing process is gone, with the open document (main
 * thread, once per process); the next [open] starts a new one. Main thread only.
 */
class PdfClient(private val context: Context, private val onLost: () -> Unit) {
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val lane = Dispatchers.IO.limitedParallelism(1)

    /** Tells this viewer's document apart in the service. */
    private val token = Binder()
    private var connection: Connection? = null

    /** One binding to one process: what arrives for an older one is ignored. */
    private inner class Connection : ServiceConnection {
        val binder = CompletableDeferred<IBinder?>()
        override fun onServiceConnected(name: ComponentName, service: IBinder) {
            // A second connection is a new, empty process after a crash.
            if (!binder.complete(service)) lost(this)
        }
        override fun onServiceDisconnected(name: ComponentName) = lost(this)
        override fun onBindingDied(name: ComponentName) = lost(this)
        override fun onNullBinding(name: ComponentName) { binder.complete(null) }
    }

    private fun connect(): Connection? {
        connection?.let { return it }
        val made = Connection()
        // Important: short of memory, the system does not take the process of a document on screen before others.
        if (!context.bindService(Intent(context, PdfService::class.java), made, Context.BIND_AUTO_CREATE or Context.BIND_IMPORTANT)) {
            runCatching { context.unbindService(made) }
            return null
        }
        connection = made
        return made
    }

    private fun drop() {
        val old = connection ?: return
        connection = null
        runCatching { context.unbindService(old) }
    }

    private fun lost(dead: Connection) {
        if (dead !== connection) return
        drop()
        dead.binder.complete(null)
        onLost()
    }

    /** [file] is asked for again for every try (the call takes it over). */
    suspend fun open(password: String?, file: () -> ParcelFileDescriptor?): PdfOpen {
        val used = connect() ?: return PdfOpen.Broken
        val binder = withTimeoutOrNull(BIND_TIMEOUT_MS) { used.binder.await() }
        if (used !== connection) return PdfOpen.Lost
        if (binder == null) {
            drop() // the next try binds afresh
            return PdfOpen.Broken
        }
        val result = withContext(lane) {
            val descriptor = runCatching(file).getOrNull() ?: return@withContext PdfOpen.Broken
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            try {
                data.writeInterfaceToken(PdfService.NAME)
                data.writeStrongBinder(token)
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
            } catch (_: DeadObjectException) { // the process died on this file
                PdfOpen.Lost
            } catch (_: Exception) {
                PdfOpen.Broken
            } finally {
                data.recycle()
                reply.recycle()
                runCatching { descriptor.close() }
            }
        }
        if (result == PdfOpen.Lost) lost(used) // the death notice may still be on its way
        return result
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

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun close() {
        // The process may stay for another viewer: this one's document is closed by name.
        connection?.binder?.takeIf { it.isCompleted }?.getCompleted()?.let { service ->
            val data = Parcel.obtain()
            try {
                data.writeInterfaceToken(PdfService.NAME)
                data.writeStrongBinder(token)
                runCatching { service.transact(PdfService.CLOSE, data, null, IBinder.FLAG_ONEWAY) }
            } finally {
                data.recycle()
            }
        }
        drop()
    }

    private companion object {
        /** Starting the process takes a moment on a phone, long on a slow or busy one; the screen offers other apps meanwhile. */
        const val BIND_TIMEOUT_MS = 60_000L
    }
}
