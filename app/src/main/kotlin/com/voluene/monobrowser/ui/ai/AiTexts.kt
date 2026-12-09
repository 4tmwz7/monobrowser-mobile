package com.voluene.monobrowser.ui.ai

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.voluene.monobrowser.R
import com.voluene.monobrowser.ai.AiFailure
import com.voluene.monobrowser.ai.ModelState
import com.voluene.monobrowser.ai.ModelStatus
import com.voluene.monobrowser.ai.UnavailableReason

/** Resource of the message for a failed AI request. */
@StringRes
internal fun failureRes(failure: AiFailure?): Int = when (failure) {
    AiFailure.BUSY -> R.string.ai_fail_busy
    AiFailure.QUOTA -> R.string.ai_fail_quota
    AiFailure.BACKGROUND -> R.string.ai_fail_background
    AiFailure.TOO_LARGE -> R.string.ai_fail_too_large
    AiFailure.TOO_SMALL -> R.string.ai_fail_too_small
    AiFailure.UNAVAILABLE -> R.string.ai_fail_unavailable
    AiFailure.NEEDS_UPDATE -> R.string.ai_fail_update
    AiFailure.NO_SPACE -> R.string.ai_fail_space
    AiFailure.EMPTY -> R.string.ai_fail_empty
    AiFailure.CANCELLED -> R.string.ai_fail_cancelled
    AiFailure.UNKNOWN, null -> R.string.ai_fail_unknown
}

/** Resource of the explanation for an unavailable model. */
@StringRes
internal fun unavailableRes(reason: UnavailableReason?): Int = when (reason) {
    UnavailableReason.UNSUPPORTED -> R.string.ai_unavail_unsupported
    UnavailableReason.NEEDS_UPDATE -> R.string.ai_unavail_update
    UnavailableReason.NOT_READY -> R.string.ai_unavail_not_ready
    UnavailableReason.ERROR, null -> R.string.ai_unavail_error
}

/** The model's status as a line of text (settings). */
@Composable
internal fun modelStatusText(state: ModelState): String {
    val availability = state.availability
    val percent = state.progress?.let { (it * 100).toInt() }
    return when {
        state.downloading -> if (percent != null) stringResource(R.string.ai_status_downloading_pct, percent) else stringResource(R.string.ai_status_downloading)
        availability == null -> stringResource(R.string.ai_status_checking)
        availability.status == ModelStatus.AVAILABLE -> stringResource(R.string.ai_status_available)
        availability.status == ModelStatus.DOWNLOADABLE ->
            stringResource(if (state.downloadFailure != null) R.string.ai_status_download_failed else R.string.ai_status_downloadable)
        availability.status == ModelStatus.DOWNLOADING -> stringResource(R.string.ai_status_downloading)
        else -> stringResource(unavailableRes(availability.reason))
    }
}
