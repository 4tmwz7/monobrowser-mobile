package com.voluene.monobrowser.ai.mlkit

import com.google.common.util.concurrent.ListenableFuture
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executor
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine

private val DIRECT = Executor { it.run() }

/** Waits for the result without blocking a thread; cancelling the coroutine cancels the future. The failure is the cause, not the [ExecutionException]. */
internal suspend fun <T> ListenableFuture<T>.awaitResult(): T {
    if (isDone) {
        try {
            return get()
        } catch (e: ExecutionException) {
            throw e.cause ?: e
        }
    }
    return suspendCancellableCoroutine { cont ->
        addListener({
            try {
                cont.resume(get())
            } catch (e: ExecutionException) {
                cont.resumeWithException(e.cause ?: e)
            } catch (e: Throwable) {
                cont.resumeWithException(e)
            }
        }, DIRECT)
        cont.invokeOnCancellation { cancel(true) }
    }
}
