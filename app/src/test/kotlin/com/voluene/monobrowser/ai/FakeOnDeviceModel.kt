package com.voluene.monobrowser.ai

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/**
 * A scripted [OnDeviceModel] for tests (of the AI features and, later, of an agent): [availability] is a variable, every
 * [generate] call plays the next [Script] (an echo of the prompt's last line once the scripts are used up), every request
 * is recorded in [requests]. A download plays [downloadSteps] and then makes the model available.
 */
class FakeOnDeviceModel(
    var availability: ModelAvailability = ModelAvailability.AVAILABLE,
    var limit: Int? = 4000,
) : OnDeviceModel {
    sealed interface Script {
        /** Streams [pieces] ([pauseMs] between them), then ends. */
        data class Pieces(val pieces: List<String>, val pauseMs: Long = 0) : Script

        /** Streams [pieces], then fails with [failure]. */
        data class Fail(val failure: AiFailure, val pieces: List<String> = emptyList(), val retryAfterMs: Long = 0) : Script
    }

    val scripts = ArrayDeque<Script>()
    val requests = mutableListOf<GenerationRequest>()
    val availabilityCalls = mutableListOf<Pair<AiTask, String>>()
    var downloadSteps: List<DownloadState> = listOf(DownloadState.Started(100), DownloadState.Progress(50), DownloadState.Progress(100), DownloadState.Completed)
    var downloadPauseMs = 0L
    var downloads = 0
    var closed = false
    var failAvailability: Throwable? = null

    override suspend fun availability(task: AiTask, language: String): ModelAvailability {
        availabilityCalls += task to language
        failAvailability?.let { throw it }
        return availability
    }

    override fun download(task: AiTask, language: String): Flow<DownloadState> = flow {
        downloads++
        availability = ModelAvailability.DOWNLOADING
        for (step in downloadSteps) {
            if (downloadPauseMs > 0) delay(downloadPauseMs)
            emit(step)
            if (step is DownloadState.Failed) {
                availability = ModelAvailability.DOWNLOADABLE
                return@flow
            }
        }
        availability = ModelAvailability.AVAILABLE
    }

    override fun generate(request: GenerationRequest): Flow<String> = flow {
        requests += request
        when (val script = scripts.removeFirstOrNull()) {
            is Script.Pieces -> for (piece in script.pieces) {
                if (script.pauseMs > 0) delay(script.pauseMs)
                emit(piece)
            }
            is Script.Fail -> {
                script.pieces.forEach { emit(it) }
                throw OnDeviceModelException(script.failure, retryAfterMs = script.retryAfterMs)
            }
            null -> emit("echo: " + request.prompt.lines().last())
        }
    }

    override suspend fun tokenLimit(): Int? = limit

    override fun close() {
        closed = true
    }
}
