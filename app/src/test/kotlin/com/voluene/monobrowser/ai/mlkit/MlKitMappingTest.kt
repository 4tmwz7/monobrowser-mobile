package com.voluene.monobrowser.ai.mlkit

import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.common.GenAiException
import com.google.mlkit.genai.summarization.SummarizerOptions
import com.voluene.monobrowser.ai.AiFailure
import com.voluene.monobrowser.ai.AiTask
import com.voluene.monobrowser.ai.ModelAvailability
import com.voluene.monobrowser.ai.ModelStatus
import com.voluene.monobrowser.ai.UnavailableReason
import java.time.Duration
import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.fail
import org.junit.Test

class MlKitMappingTest {
    @Test fun featureStatusMapsToModelStatus() {
        assertEquals(ModelStatus.AVAILABLE, MlKitMapping.status(FeatureStatus.AVAILABLE))
        assertEquals(ModelStatus.DOWNLOADABLE, MlKitMapping.status(FeatureStatus.DOWNLOADABLE))
        assertEquals(ModelStatus.DOWNLOADING, MlKitMapping.status(FeatureStatus.DOWNLOADING))
        assertEquals(ModelStatus.UNAVAILABLE, MlKitMapping.status(FeatureStatus.UNAVAILABLE))
        // A status of a newer library version is not trusted.
        assertEquals(ModelStatus.UNAVAILABLE, MlKitMapping.status(42))
    }

    @Test fun unavailableStatusMeansAnUnsupportedPhone() {
        assertEquals(ModelAvailability.unavailable(UnavailableReason.UNSUPPORTED), MlKitMapping.availability(FeatureStatus.UNAVAILABLE))
        assertEquals(ModelAvailability.AVAILABLE, MlKitMapping.availability(FeatureStatus.AVAILABLE))
        assertEquals(ModelAvailability.DOWNLOADABLE, MlKitMapping.availability(FeatureStatus.DOWNLOADABLE))
        assertEquals(ModelAvailability.DOWNLOADING, MlKitMapping.availability(FeatureStatus.DOWNLOADING))
    }

    @Test fun errorCodesMapToFailures() {
        assertEquals(AiFailure.BUSY, MlKitMapping.failure(GenAiException.ErrorCode.BUSY))
        assertEquals(AiFailure.QUOTA, MlKitMapping.failure(GenAiException.ErrorCode.PER_APP_BATTERY_USE_QUOTA_EXCEEDED))
        assertEquals(AiFailure.BACKGROUND, MlKitMapping.failure(GenAiException.ErrorCode.BACKGROUND_USE_BLOCKED))
        assertEquals(AiFailure.TOO_LARGE, MlKitMapping.failure(GenAiException.ErrorCode.REQUEST_TOO_LARGE))
        assertEquals(AiFailure.TOO_SMALL, MlKitMapping.failure(GenAiException.ErrorCode.REQUEST_TOO_SMALL))
        assertEquals(AiFailure.UNAVAILABLE, MlKitMapping.failure(GenAiException.ErrorCode.NOT_AVAILABLE))
        assertEquals(AiFailure.UNAVAILABLE, MlKitMapping.failure(GenAiException.ErrorCode.FEATURE_NOT_FOUND))
        assertEquals(AiFailure.NEEDS_UPDATE, MlKitMapping.failure(GenAiException.ErrorCode.NEEDS_SYSTEM_UPDATE))
        assertEquals(AiFailure.NEEDS_UPDATE, MlKitMapping.failure(GenAiException.ErrorCode.AICORE_INCOMPATIBLE))
        assertEquals(AiFailure.NO_SPACE, MlKitMapping.failure(GenAiException.ErrorCode.NOT_ENOUGH_DISK_SPACE))
        assertEquals(AiFailure.CANCELLED, MlKitMapping.failure(GenAiException.ErrorCode.CANCELLED))
        assertEquals(AiFailure.UNKNOWN, MlKitMapping.failure(GenAiException.ErrorCode.RESPONSE_GENERATION_ERROR))
        assertEquals(AiFailure.UNKNOWN, MlKitMapping.failure(12345))
    }

    @Test fun errorCodesExplainAnUnavailableModel() {
        assertEquals(UnavailableReason.NOT_READY, MlKitMapping.reasonOf(GenAiException.ErrorCode.FEATURE_NOT_FOUND))
        assertEquals(UnavailableReason.NEEDS_UPDATE, MlKitMapping.reasonOf(GenAiException.ErrorCode.NEEDS_SYSTEM_UPDATE))
        assertEquals(UnavailableReason.NEEDS_UPDATE, MlKitMapping.reasonOf(GenAiException.ErrorCode.AICORE_INCOMPATIBLE))
        assertEquals(UnavailableReason.UNSUPPORTED, MlKitMapping.reasonOf(GenAiException.ErrorCode.NOT_SUPPORTED))
        assertEquals(UnavailableReason.ERROR, MlKitMapping.reasonOf(GenAiException.ErrorCode.UNKNOWN))
    }

    @Test fun libraryExceptionsBecomeModelExceptionsKeepingTheRetryDelay() {
        val busy = GenAiException("busy", RuntimeException("x"), GenAiException.ErrorCode.BUSY, Duration.ofMillis(1500))
        val wrapped = MlKitMapping.wrap(busy)
        assertEquals(AiFailure.BUSY, wrapped.failure)
        assertEquals(1500L, wrapped.retryAfterMs)
        assertSame(busy, wrapped.cause)
        assertEquals(AiFailure.UNAVAILABLE, MlKitMapping.wrap(NoSuchMethodError("x")).failure)
        assertEquals(AiFailure.UNKNOWN, MlKitMapping.wrap(IllegalStateException("x")).failure)
        assertSame(wrapped, MlKitMapping.wrap(wrapped))
    }

    @Test fun cancellationIsNeverWrapped() {
        try {
            MlKitMapping.wrap(CancellationException("stop"))
            fail("expected the cancellation to pass through")
        } catch (e: CancellationException) {
            assertEquals("stop", e.message)
        }
    }

    @Test fun anExceptionWhenAskingForTheStatusMakesTheModelUnavailable() {
        assertEquals(
            ModelAvailability.unavailable(UnavailableReason.NOT_READY),
            MlKitMapping.unavailable(GenAiException(RuntimeException(), GenAiException.ErrorCode.FEATURE_NOT_FOUND)),
        )
        assertEquals(ModelAvailability.unavailable(UnavailableReason.UNSUPPORTED), MlKitMapping.unavailable(NoClassDefFoundError("x")))
        assertEquals(ModelAvailability.unavailable(UnavailableReason.ERROR), MlKitMapping.unavailable(RuntimeException("x")))
    }

    @Test fun summarizerKnowsEnglishJapaneseAndKorean() {
        assertEquals(SummarizerOptions.Language.ENGLISH, MlKitMapping.summarizerLanguage("en"))
        assertEquals(SummarizerOptions.Language.ENGLISH, MlKitMapping.summarizerLanguage("en-GB"))
        assertEquals(SummarizerOptions.Language.JAPANESE, MlKitMapping.summarizerLanguage("ja"))
        assertEquals(SummarizerOptions.Language.KOREAN, MlKitMapping.summarizerLanguage("ko_KR"))
        assertNull(MlKitMapping.summarizerLanguage("pl"))
        assertNull(MlKitMapping.summarizerLanguage(""))
    }

    @Test fun summariesGoToTheDedicatedModelOnlyWhenItIsReady() {
        val s = AiTask.SUMMARIZE
        assertEquals(MlKitMapping.Backend.SUMMARIZER, MlKitMapping.choose(s, true, ModelStatus.AVAILABLE, ModelStatus.AVAILABLE))
        assertEquals(MlKitMapping.Backend.SUMMARIZER, MlKitMapping.choose(s, true, ModelStatus.AVAILABLE, ModelStatus.UNAVAILABLE))
        // Not ready: the general model, which would need the same download anyway.
        assertEquals(MlKitMapping.Backend.PROMPT, MlKitMapping.choose(s, true, ModelStatus.DOWNLOADABLE, ModelStatus.AVAILABLE))
        assertEquals(MlKitMapping.Backend.PROMPT, MlKitMapping.choose(s, true, ModelStatus.DOWNLOADABLE, ModelStatus.DOWNLOADABLE))
        // A phone that has only the summarizer.
        assertEquals(MlKitMapping.Backend.SUMMARIZER, MlKitMapping.choose(s, true, ModelStatus.DOWNLOADABLE, ModelStatus.UNAVAILABLE))
        assertEquals(MlKitMapping.Backend.SUMMARIZER, MlKitMapping.choose(s, true, ModelStatus.DOWNLOADING, null))
        assertEquals(MlKitMapping.Backend.PROMPT, MlKitMapping.choose(s, true, ModelStatus.UNAVAILABLE, ModelStatus.UNAVAILABLE))
        // Other tasks and languages never use it.
        assertEquals(MlKitMapping.Backend.PROMPT, MlKitMapping.choose(AiTask.ASK, true, ModelStatus.AVAILABLE, ModelStatus.AVAILABLE))
        assertEquals(MlKitMapping.Backend.PROMPT, MlKitMapping.choose(s, false, ModelStatus.AVAILABLE, ModelStatus.AVAILABLE))
        assertEquals(MlKitMapping.Backend.PROMPT, MlKitMapping.choose(s, true, null, ModelStatus.AVAILABLE))
    }

    @Test fun streamedPiecesAreDeltasOrTheSummarySoFar() {
        assertEquals("- one", MlKitMapping.delta("", "- one"))
        assertEquals("\n- two", MlKitMapping.delta("- one", "\n- two"))
        assertEquals("\n- two", MlKitMapping.delta("- one", "- one\n- two"))
        // The same text twice is a new piece, not the summary so far.
        assertEquals("ab", MlKitMapping.delta("ab", "ab"))
    }
}
