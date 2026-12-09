package com.voluene.monobrowser.ai

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What the app knows about the model: the last answer of [OnDeviceModel.availability] and the download in progress. */
data class ModelState(
    /** Null until the model was asked. */
    val availability: ModelAvailability? = null,
    val downloading: Boolean = false,
    val downloadedBytes: Long = 0,
    /** 0 = unknown. */
    val totalBytes: Long = 0,
    val downloadFailure: AiFailure? = null,
) {
    /** 0..1, or null when the size is not known. */
    val progress: Float? get() = if (totalBytes > 0) (downloadedBytes.toFloat() / totalBytes).coerceIn(0f, 1f) else null
}

/**
 * Process-wide view of the model for the settings page and the AI sheet: remembers the last availability and runs the
 * (single) download on its own scope, so it goes on after the sheet that asked for it is closed. Main thread for the
 * calls, the state is a flow.
 */
class AiModelTracker(private val model: () -> OnDeviceModel, private val scope: CoroutineScope) {
    private val _state = MutableStateFlow(ModelState())
    val state: StateFlow<ModelState> = _state.asStateFlow()
    private var download: Job? = null

    /** Asks the model; [task] / [language] pick the feature (a summary in English may use another model than a question). */
    suspend fun check(task: AiTask = AiTask.GENERIC, language: String = "en"): ModelAvailability {
        val availability = try {
            model().availability(task, language)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            ModelAvailability.unavailable(UnavailableReason.ERROR)
        }
        _state.update {
            // A download that is running keeps its status until it ends.
            if (it.downloading && availability.status != ModelStatus.AVAILABLE) it else it.copy(availability = availability)
        }
        return availability
    }

    /** Starts the download of the model of [task] unless one is running. */
    fun startDownload(task: AiTask = AiTask.GENERIC, language: String = "en") {
        if (download?.isActive == true) return
        _state.update { it.copy(downloading = true, downloadedBytes = 0, totalBytes = 0, downloadFailure = null, availability = ModelAvailability.DOWNLOADING) }
        download = scope.launch {
            var failure: AiFailure? = null
            try {
                model().download(task, language).collect { step ->
                    when (step) {
                        is DownloadState.Started -> _state.update { it.copy(totalBytes = step.totalBytes) }
                        is DownloadState.Progress -> _state.update { it.copy(downloadedBytes = step.bytes) }
                        DownloadState.Completed -> Unit
                        is DownloadState.Failed -> failure = step.failure
                    }
                }
            } catch (e: CancellationException) {
                _state.update { it.copy(downloading = false) }
                throw e
            } catch (e: OnDeviceModelException) {
                failure = e.failure
            } catch (e: Throwable) {
                failure = AiFailure.UNKNOWN
            }
            _state.update { it.copy(downloading = false, downloadFailure = failure) }
            // The real status after the download (also after a failed one: it may still be downloadable).
            check(task, language)
        }
    }

    fun cancelDownload() {
        download?.cancel()
        download = null
    }
}
