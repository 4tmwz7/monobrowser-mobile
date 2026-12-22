package com.voluene.monobrowser.ui_tests

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import com.voluene.monobrowser.browser.FindState
import com.voluene.monobrowser.browser.Tab
import com.voluene.monobrowser.data.BookmarkData
import com.voluene.monobrowser.data.BookmarkOps
import com.voluene.monobrowser.data.Workspace
import com.voluene.monobrowser.data.WorkspaceOps
import com.voluene.monobrowser.ui.bookmarks.BookmarksScreen
import com.voluene.monobrowser.ui.browser.AddressBar
import com.voluene.monobrowser.ui.browser.AnimatedFindBar
import com.voluene.monobrowser.ui.common.PicturedCount
import com.voluene.monobrowser.ui.common.Reveal
import com.voluene.monobrowser.ui.common.motionItem
import com.voluene.monobrowser.ui.tabs.WorkspaceBar
import com.voluene.monobrowser.ui.tabs.WorkspaceUiState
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

/** The app's small motions, frame by frame (`build/screenshots/film_*.png`), and what must hold before, during and after them. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w400dp-h860dp-xhdpi")
class MotionTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun picture(): Bitmap {
        lateinit var bitmap: Bitmap
        compose.runOnUiThread {
            val view = compose.activity.window.decorView.rootView
            bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888).also { view.draw(Canvas(it)) }
        }
        return bitmap
    }

    /** Frames every [stepMs] after [action], of the rows [top]..[bottom] (dp), one under another. */
    private fun film(name: String, top: Int, bottom: Int, frames: Int = 6, stepMs: Long = 48, action: () -> Unit) {
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        val shots = mutableListOf(picture())
        compose.runOnUiThread(action)
        repeat(frames) { compose.mainClock.advanceTimeBy(stepMs); shots += picture() }
        val h = (bottom - top) * 2
        val w = shots[0].width
        val strip = Bitmap.createBitmap(w, (h + 8) * shots.size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(strip).apply { drawColor(0xFFFF3B30.toInt()) }
        shots.forEachIndexed { i, b -> canvas.drawBitmap(b, Rect(0, top * 2, w, bottom * 2), Rect(0, i * (h + 8), w, i * (h + 8) + h), null) }
        val dir = File(System.getProperty("screenshots.dir") ?: "build/screenshots").apply { mkdirs() }
        File(dir, "film_$name.png").outputStream().use { strip.compress(Bitmap.CompressFormat.PNG, 100, it) }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
    }

    private fun bookmarks(): BookmarkData {
        var d = BookmarkData()
        d = BookmarkOps.addFolder(d, "Work", null).first
        val work = d.folders.first().id
        listOf("GitHub", "Kotlin", "Wikipedia", "Onet").forEach { d = BookmarkOps.addBookmark(d, "https://${it.lowercase()}.com/", it, null, 1L) }
        listOf("Tracker", "Wiki").forEach { d = BookmarkOps.addBookmark(d, "https://${it.lowercase()}.work/", it, work, 1L) }
        return d
    }

    @Test fun bookmarksGlideAndFoldersSlide() {
        var data by mutableStateOf(bookmarks())
        compose.setContent {
            MonoTheme { BookmarksScreen(data, { null }, { data = it(data) }, { _, _ -> }, { Result.failure(Exception()) }, { "" }, {}) }
        }
        val kotlin = data.bookmarks.first { it.title == "Kotlin" }.id
        film("row_removed", 110, 400) { data = BookmarkOps.removeBookmark(data, kotlin) }
        compose.onAllNodesWithText("Kotlin").assertCountEquals(0)
        compose.onNodeWithText("Onet").assertIsDisplayed()

        compose.mainClock.autoAdvance = false
        compose.onNodeWithText("Work").performClick()
        film("folder_open", 110, 330) {}
        compose.onNodeWithText("Tracker").assertIsDisplayed()
        compose.onAllNodesWithText("GitHub").assertCountEquals(0)

        // The open folder is deleted (a sync): back to the top level, nothing of the folder stays.
        film("folder_deleted", 110, 330) { data = BookmarkOps.deleteFolder(data, data.folders.first().id) }
        compose.onAllNodesWithText("Tracker").assertCountEquals(0)
        compose.onNodeWithText("GitHub").assertIsDisplayed()
    }

    /** Motion switched on together with the change (history, downloads and notes do that): rows only ever move up into the gap. */
    @Test fun rowsCloseTheGapWhenMotionIsSwitchedOnWithTheChange() {
        var rows by mutableStateOf(emptyList<String>())
        var glide by mutableStateOf(false)
        compose.setContent {
            MonoTheme {
                LazyColumn(Modifier.fillMaxSize()) {
                    items(rows, key = { it }) { androidx.compose.material3.Text(it, motionItem(glide).fillMaxWidth().height(60.dp)) }
                }
            }
        }
        compose.runOnUiThread { rows = List(20) { "row$it" } }
        compose.waitForIdle()
        fun top(row: String) = compose.onNodeWithText(row).getUnclippedBoundsInRoot().top.value
        assertEquals(120f, top("row2"), 1f)
        compose.mainClock.autoAdvance = false
        compose.runOnUiThread { glide = true; rows = rows - "row1" }
        val seen = mutableListOf<Float>()
        repeat(30) { compose.mainClock.advanceTimeByFrame(); seen += top("row2") }
        assertTrue("row2 left its way: $seen", seen.all { it in 59f..121f })
        assertTrue("row2 jumped: $seen", seen.any { it in 70f..110f })
        assertEquals(60f, seen.last(), 1f)
        // Typing: the hits are in place right away.
        compose.runOnUiThread { glide = false; rows = listOf("row7", "row9") }
        val typed = List(8) { compose.mainClock.advanceTimeByFrame(); top("row9") }
        assertTrue("row9 glided: $typed", typed.all { it == 480f || it == 60f })
        assertTrue("row9 late: $typed", typed.indexOf(60f) in 0..2)
    }

    @Test fun workspaceFillSlides() {
        val list = listOf(WorkspaceOps.main(), Workspace("w", "Work", "★"), Workspace("h", "Home and garden", "♥"))
        var current by mutableStateOf("main")
        compose.setContent {
            MonoTheme {
                Box(Modifier.fillMaxSize().padding(top = 20.dp)) {
                    WorkspaceBar(WorkspaceUiState(list, current, mapOf("main" to "Main", "w" to "Work", "h" to "Home and garden"), mapOf("main" to 3, "w" to 1, "h" to 12)), {}, {}, {})
                }
            }
        }
        film("workspace", 20, 80) { current = "h" }
        film("workspace_back", 20, 80) { current = "w" }
    }

    @Test fun counterRollsAndLoadLineRunsOut() {
        var count by mutableIntStateOf(9)
        var tab by mutableStateOf(Tab(1, url = "https://example.com/", progress = 0))
        var progress by mutableIntStateOf(20)
        compose.setContent {
            MonoTheme {
                Column(Modifier.fillMaxSize()) {
                    Box(Modifier.weight(1f).fillMaxWidth())
                    AddressBar(
                        tab = tab, tabCount = count, toolbarTop = false, onOpenPalette = {}, onAddressLongPress = {}, onSiteInfo = {}, onHistory = {},
                        onBack = {}, onForward = {}, onReloadOrStop = {}, onMenu = {}, onTabs = {}, onNewTab = {}, onSwipeTab = {}, loadProgress = { progress },
                    )
                }
            }
        }
        film("count_up", 805, 860) { count = 10 }
        film("count_down", 805, 860) { count = 8 }
        film("load_step", 805, 860) { progress = 70 }
        film("load_done", 805, 860, frames = 8) { progress = 100; tab = tab.copy(progress = 100) }
        film("load_other_tab", 805, 860, frames = 2, stepMs = 16) { progress = 50; tab = Tab(2, url = "https://example.org/", progress = 0) }
        compose.onNodeWithText("8").assertIsDisplayed()
    }

    @Test fun findBarRisesAndForgetsItsText() {
        var state by mutableStateOf<FindState?>(null)
        val typed = mutableListOf<String>()
        compose.setContent {
            MonoTheme {
                Box(Modifier.fillMaxSize()) {
                    AnimatedFindBar(state, { typed += it; state = state?.copy(query = it) }, {}, { state = null }, Modifier.align(Alignment.BottomStart).padding(8.dp))
                }
            }
        }
        film("find_open", 780, 860) { state = FindState() }
        compose.onNode(hasSetTextAction()).performTextInput("mono")
        assertEquals("mono", typed.last())
        film("find_close", 780, 860) { state = null }
        compose.onNode(hasSetTextAction()).assertDoesNotExist()

        // Reopened while it still leaves: empty, and typing works.
        compose.runOnUiThread { state = FindState("mono") }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        compose.runOnUiThread { state = null }
        compose.mainClock.advanceTimeBy(48)
        compose.runOnUiThread { state = FindState() }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        compose.onNode(hasSetTextAction()).performTextInput("x")
        assertEquals("x", typed.last())
    }

    @Test fun dependentRowUnfolds() {
        var on by mutableStateOf(false)
        compose.setContent {
            MonoTheme {
                Column(Modifier.fillMaxSize()) {
                    androidx.compose.material3.Text("Engine")
                    Reveal(on) { androidx.compose.material3.Text("Address", Modifier.padding(16.dp)) }
                    androidx.compose.material3.Text("After")
                }
            }
        }
        compose.onAllNodesWithText("Address").assertCountEquals(0)
        film("reveal", 0, 100) { on = true }
        compose.onNodeWithText("Address").assertIsDisplayed()
        compose.runOnUiThread { on = false }
        compose.waitForIdle()
        compose.onAllNodesWithText("Address").assertCountEquals(0)
    }

    @Test fun pictureHandsItsCountOver() {
        val pictured = PicturedCount()
        assertFalse(pictured.covers(4))
        pictured.show(4)
        assertTrue(pictured.covers(4))
        assertFalse(pictured.covers(5))
        pictured.gone()
        assertTrue(pictured.covers(4))
        android.os.SystemClock.sleep(500)
        assertFalse(pictured.covers(4))
    }
}
