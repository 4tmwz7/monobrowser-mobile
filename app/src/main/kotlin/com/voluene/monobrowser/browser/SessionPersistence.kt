package com.voluene.monobrowser.browser

import com.voluene.monobrowser.MonoApp
import com.voluene.monobrowser.data.SessionData
import com.voluene.monobrowser.data.SessionStore
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Writing the session (`session.json`): a change schedules a save a moment later (so a burst is one write), and
 * [saveNow] writes at once. The snapshot itself ([snapshot]) is built by the facade, which owns the tab bookkeeping; the
 * write goes to the app's session lane, which outlives the ViewModel. Main thread only.
 */
internal class SessionPersistence(
    private val core: TabCore,
    private val monoApp: MonoApp,
    private val sessionStore: SessionStore,
    private val snapshot: () -> SessionData,
) {
    private var pending: Job? = null
    @Volatile private var lastWritten: SessionData? = null

    /** Saves the session [DELAY_MS] from now; a later call restarts the wait. */
    fun schedule() {
        pending?.cancel()
        pending = core.scope.launch {
            delay(DELAY_MS)
            write(snapshot())
        }
    }

    /** Drops the scheduled save and writes the current session now (on the session lane) if anything changed. */
    fun saveNow() {
        pending?.cancel()
        write(snapshot())
    }

    /** Hands [data] to the session lane (and remembers it for a manager created later in this process). */
    private fun write(data: SessionData) {
        if (data == lastWritten) return
        lastWritten = data
        monoApp.latestSession = data
        monoApp.sessionScope.launch {
            // Not on disk (full storage): the next save must not skip it as "unchanged".
            if (!sessionStore.save(data) && lastWritten === data) lastWritten = null
        }
    }

    private companion object {
        const val DELAY_MS = 1_000L
    }
}
