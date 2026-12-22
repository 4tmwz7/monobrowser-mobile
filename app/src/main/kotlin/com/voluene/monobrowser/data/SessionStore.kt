package com.voluene.monobrowser.data

import com.voluene.monobrowser.util.writeBytesAtomically
import com.voluene.monobrowser.util.writeTextAtomically
import java.io.File

/**
 * Files in the app's private storage: `session.json` and one WebView state blob per tab (`tabstate/<id>.bin`).
 * Blocking IO: TabManager calls it on its background writer (MonoApp.persistScope), except the small reads at startup.
 */
class SessionStore(private val dir: File) {
    private val sessionFile = File(dir, "session.json")
    private val stateDir = File(dir, "tabstate")

    /** The saved session; an unreadable file is moved aside (`session.json.damaged`), so the next save does not replace it. */
    fun load(): SessionData? {
        if (!sessionFile.isFile) return null
        runCatching { SessionCodec.decode(sessionFile.readText()) }.getOrNull()?.let { return it }
        val damaged = File(dir, sessionFile.name + ".damaged")
        damaged.delete()
        sessionFile.renameTo(damaged)
        return null
    }

    fun save(data: SessionData): Boolean = runCatching { writeTextAtomically(sessionFile, SessionCodec.encode(data)) }.isSuccess

    fun readTabState(id: Long): ByteArray? = runCatching { File(stateDir, "$id.bin").readBytes() }.getOrNull()

    fun writeTabState(id: Long, bytes: ByteArray) {
        // A cache: a lost blob only means the tab reloads its URL, so no fsync (session.json keeps it).
        runCatching { writeBytesAtomically(File(stateDir, "$id.bin"), bytes, sync = false) }
    }

    fun deleteTabState(id: Long) {
        File(stateDir, "$id.bin").delete()
    }

    /** Removes state blobs of tabs that no longer exist. */
    fun pruneTabStates(keep: Set<Long>) {
        stateDir.listFiles()?.forEach { file ->
            val id = file.name.removeSuffix(".bin").toLongOrNull()
            if (id == null || id !in keep) file.delete()
        }
    }
}
