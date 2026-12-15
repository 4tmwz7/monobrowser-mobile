package com.voluene.monobrowser.ui_tests

import android.os.Looper
import android.webkit.WebView
import androidx.activity.ComponentActivity
import com.voluene.monobrowser.ui.notes.NotePrinter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowWebView
import org.robolectric.shadow.api.Shadow
import java.time.Duration

/** The throw-away print WebView is destroyed when the page never loads and when the Activity goes away. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], shadows = [RecordingWebView::class])
class NotePrinterTest {
    private fun print(onFailed: () -> Unit = {}): Pair<org.robolectric.android.controller.ActivityController<ComponentActivity>, RecordingWebView> {
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        NotePrinter.print(activity.get(), "job", "<p>x</p>", onFailed)
        return activity to Shadow.extract(RecordingWebView.last!!)
    }

    @Test fun aPageThatNeverLoadsFailsOnceAndTheWebViewIsDestroyed() {
        var failures = 0
        val (_, web) = print { failures++ }
        assertFalse(web.destroyed)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(NotePrinter.LOAD_TIMEOUT_MS + 1))
        assertTrue(web.destroyed)
        assertEquals(1, failures)
    }

    @Test fun theWebViewGoesWithTheActivity() {
        var failures = 0
        val (activity, web) = print { failures++ }
        activity.pause().stop().destroy()
        assertTrue(web.destroyed)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(NotePrinter.LOAD_TIMEOUT_MS + 1))
        assertEquals(0, failures)
    }
}

@org.robolectric.annotation.Implements(WebView::class)
class RecordingWebView : ShadowWebView() {
    var destroyed = false
    @org.robolectric.annotation.RealObject private lateinit var real: WebView

    @org.robolectric.annotation.Implementation
    override fun loadDataWithBaseURL(baseUrl: String?, data: String, mimeType: String?, encoding: String?, historyUrl: String?) {
        last = real
    }

    @org.robolectric.annotation.Implementation
    override fun destroy() { destroyed = true }

    companion object { var last: WebView? = null }
}
