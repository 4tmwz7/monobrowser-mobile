package com.voluene.monobrowser.pdf

/** One thing per client: a new one closes the previous. Thread-safe, pure. */
internal class PerClient<K : Any, V : AutoCloseable> {
    private val open = HashMap<K, V>()

    fun put(client: K, value: V) {
        synchronized(open) { open.put(client, value) }?.close()
    }

    fun close(client: K) {
        synchronized(open) { open.remove(client) }?.close()
    }
}

/** [use], closing this when it throws. */
internal inline fun <T : AutoCloseable, R> T.closingOnFailure(use: (T) -> R): R = try {
    use(this)
} catch (e: Throwable) {
    close()
    throw e
}

/**
 * A document whose drawing process died is opened again by itself, but not when the process dies again right after that
 * (a file that kills it every time). Pure.
 */
internal class PdfRecovery(private val now: () -> Long) {
    private var again = false
    private var since = 0L

    /** A document is being opened, or is open now. */
    fun opened() { since = now() }

    /** The process died: true to open once more. */
    fun lost(): Boolean {
        if (again && now() - since < LOOP_MS) return false
        again = true
        return true
    }

    /** The user asks to try again. */
    fun reset() { again = false }

    companion object {
        const val LOOP_MS = 10_000L
    }
}
