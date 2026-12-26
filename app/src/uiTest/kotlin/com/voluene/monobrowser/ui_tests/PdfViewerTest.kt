package com.voluene.monobrowser.ui_tests

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.onAllNodesWithText
import androidx.test.core.app.ApplicationProvider
import com.voluene.monobrowser.MonoApp
import com.voluene.monobrowser.download.DownloadRepository
import com.voluene.monobrowser.download.DownloadStatus
import com.voluene.monobrowser.download.OwnDownload
import com.voluene.monobrowser.ui.downloads.DownloadsScreen
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import com.voluene.monobrowser.pdf.PageSize
import com.voluene.monobrowser.pdf.PdfPages
import com.voluene.monobrowser.pdf.PdfScreen
import com.voluene.monobrowser.pdf.PdfState
import com.voluene.monobrowser.pdf.PdfView
import com.voluene.monobrowser.ui.theme.MonoTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

/** The PDF viewer with pages drawn by the test (the system's PDF library is not there under Robolectric). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w400dp-h860dp-xhdpi")
class PdfViewerTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val asked = CopyOnWriteArrayList<Int>()

    private val pages = object : PdfPages {
        override val sizes = List(12) { PageSize(595, 842) }
        override suspend fun render(page: Int, width: Int, height: Int, scaleX: Float, scaleY: Float, left: Float, top: Float): Bitmap {
            asked += page
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            canvas.drawColor(Color.WHITE)
            canvas.translate(-left, -top)
            canvas.scale(scaleX, scaleY)
            val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 40f }
            canvas.drawText("Page ${page + 1}", 60f, 100f, ink)
            ink.color = Color.LTGRAY
            repeat(20) { canvas.drawRect(60f, 150f + it * 30, 535f - (it % 4) * 40, 160f + it * 30, ink) }
            return bitmap
        }
    }

    private fun save(name: String) {
        compose.waitForIdle()
        var bitmap: Bitmap? = null
        compose.runOnUiThread {
            val view = compose.activity.window.decorView.rootView
            bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888).also { view.draw(Canvas(it)) }
        }
        val dir = File(System.getProperty("screenshots.dir") ?: "build/screenshots").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { bitmap!!.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun readsPagesAndGoesToOne() {
        compose.setContent { MonoTheme { PdfScreen("Umowa najmu 2026.pdf", PdfState.Ready(pages), {}, {}, {}, {}) } }
        compose.waitUntil(5_000) { 0 in asked && 1 in asked }
        compose.onNodeWithText("1 / 12").assertIsDisplayed()
        save("pdf-first")
        compose.onNodeWithText("1 / 12").performClick()
        compose.onNode(hasSetTextAction()).performTextInput("7")
        compose.onNodeWithText("Go").performClick()
        compose.onNodeWithText("7 / 12").assertIsDisplayed()
        compose.waitUntil(5_000) { 6 in asked }
        // What was not near the screen was never drawn.
        assertFalse(3 in asked)
        save("pdf-seventh")
    }

    @Test fun theCounterNamesThePageGoneToUntilScrolled() {
        // Short pages: the one in the middle of the screen is not the one at its top.
        val short = object : PdfPages by pages { override val sizes = List(12) { PageSize(595, 200) } }
        compose.setContent { MonoTheme { PdfScreen("a.pdf", PdfState.Ready(short), {}, {}, {}, {}) } }
        compose.waitForIdle()
        fun find(view: View): PdfView? = view as? PdfView ?: (view as? ViewGroup)?.let { group -> (0 until group.childCount).firstNotNullOfOrNull { find(group.getChildAt(it)) } }
        lateinit var view: PdfView
        compose.runOnUiThread { view = find(compose.activity.window.decorView)!!; view.goTo(2) }
        compose.onNodeWithText("3 / 12").assertIsDisplayed()
        compose.runOnUiThread { view.performAccessibilityAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD, null) }
        compose.onNodeWithText("3 / 12").assertDoesNotExist()
    }

    @Test fun asksForAPassword() {
        var state by mutableStateOf<PdfState>(PdfState.Locked(wrong = false))
        val given = ArrayList<String>()
        var closed = false
        compose.setContent { MonoTheme { PdfScreen("a.pdf", state, { given += it }, {}, {}, { closed = true }, passwords = true) } }
        compose.onNode(hasSetTextAction()).performTextInput("tajne")
        // Shown as dots (and marked for the keyboard and the screen reader as a password).
        compose.onNode(hasSetTextAction()).assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Password))
        compose.onNodeWithText("Open").performClick()
        compose.runOnIdle {
            assertEquals(listOf("tajne"), given)
            assertFalse(closed)
            state = PdfState.Loading
        }
        compose.runOnIdle { state = PdfState.Locked(wrong = true) }
        compose.onNodeWithText("Wrong password").assertIsDisplayed()
        compose.onNodeWithText("Cancel").performClick()
        compose.runOnIdle { assertTrue(closed) }
    }

    @Test fun aBrokenFileOffersAnotherApp() {
        var elsewhere = false
        var again = false
        compose.setContent { MonoTheme { PdfScreen("a.pdf", PdfState.Broken, {}, {}, { elsewhere = true }, {}, onRetry = { again = true }) } }
        save("pdf-broken")
        compose.onNodeWithText("Open in another app").performClick()
        assertTrue(elsewhere)
        compose.onNodeWithText("Try again").performClick()
        assertTrue(again)
    }

    @Test fun downloadsOfferPauseAndResume() {
        val app = ApplicationProvider.getApplicationContext<MonoApp>()
        fun row(id: Long, name: String, status: DownloadStatus, done: Long) =
            OwnDownload(id, "https://example.org/$name", name, "application/pdf", uri = "content://none/$id", status = status, done = done, total = 100)
        val rows = listOf(
            row(-4, "film.mp4", DownloadStatus.RUNNING, 40), row(-3, "raport.pdf", DownloadStatus.PAUSED, 65),
            row(-2, "mapa.zip", DownloadStatus.FAILED, 10), row(-1, "umowa.pdf", DownloadStatus.DONE, 100),
        )
        File(app.filesDir, "downloads-own.json").writeText(Json.encodeToString(ListSerializer(OwnDownload.serializer()), rows))
        File(app.filesDir, "downloads.json").writeText("[-4,-3,-2,-1]")
        compose.setContent { MonoTheme { DownloadsScreen(DownloadRepository(app), app.updater, {}, {}) } }
        compose.waitUntil(5_000) { compose.onAllNodesWithText("film.mp4").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Pause").assertIsDisplayed()
        compose.onNodeWithText("Resume").assertIsDisplayed()
        compose.onNodeWithText("Try again").assertIsDisplayed()
        save("downloads-pause")
        compose.onNodeWithText("Pause").performClick()
        // An own download without a running transfer: the list still says it is paused now.
        compose.waitUntil(5_000) { app.downloadEngine!!.item(-4)?.status == DownloadStatus.PAUSED }
    }
}
