package com.voluene.monobrowser.ui_tests

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextClearance
import androidx.test.core.app.ApplicationProvider
import com.voluene.monobrowser.browser.TabManager
import com.voluene.monobrowser.ui.browser.BrowserScreen
import com.voluene.monobrowser.ui.theme.MonoTheme
import org.junit.Rule
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w400dp-h860dp-xhdpi")
class AppSmokeTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun save(name: String) {
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(600)
        var bitmap: Bitmap? = null
        compose.runOnUiThread {
            val view = compose.activity.window.decorView.rootView
            bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888).also { view.draw(Canvas(it)) }
        }
        val dir = File(System.getProperty("screenshots.dir") ?: "build/screenshots").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { bitmap!!.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun tour() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        lateinit var manager: TabManager
        compose.runOnUiThread {
            manager = TabManager(app).also { it.onFirstFrame() } // no Activity here: WebViews may be created right away
            manager.updateSettings { it.copy(onboardingDone = true) }
            manager.editBookmarks { data ->
                var d = data
                listOf("https://github.com/" to "GitHub", "https://kotlinlang.org/" to "Kotlin", "https://pl.wikipedia.org/" to "Wikipedia").forEach { (u, t) ->
                    d = com.voluene.monobrowser.data.BookmarkOps.addBookmark(d, u, t, null, 1L)
                }
                d
            }
        }
        compose.setContent {
            val settings by manager.settings.collectAsState()
            MonoTheme(settings.themeId, settings.themeMode, settings.customTheme, settings.cornerRounding, settings.uiStyle) { BrowserScreen(manager) }
        }
        fun open(label: String, shot: String) {
            compose.onNodeWithContentDescription("Menu").performClick()
            compose.waitForIdle(); compose.mainClock.advanceTimeBy(600)
            // Tiles past the first two rows are behind "More".
            if (compose.onAllNodesWithText(label).fetchSemanticsNodes().isEmpty()) {
                compose.onNodeWithText("More").performClick()
                compose.waitForIdle(); compose.mainClock.advanceTimeBy(600)
                if (shot == "tour_downloads") save("menu_more")
            }
            compose.onNodeWithText(label).performClick()
            save(shot)
            compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
            compose.waitForIdle(); compose.mainClock.advanceTimeBy(600)
        }
        open("Settings", "tour_settings")
        open("History", "tour_history")
        open("Bookmarks", "tour_bookmarks")
        open("Downloads", "tour_downloads")
        open("Notes", "tour_notes")
        compose.onNodeWithText("Search or enter address", useUnmergedTree = true).let { }
        compose.onAllNodesWithText("Search or enter address")[0].performClick()
        save("tour_palette")
    }

    @Test fun widgetColdStartOpensTheAddressField() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        lateinit var manager: TabManager
        compose.runOnUiThread {
            manager = TabManager(app).also { it.onFirstFrame() } // no Activity here: WebViews may be created right away
            manager.updateSettings { it.copy(onboardingDone = true) }
            // What MainActivity does for the widget's intent, before any UI exists.
            manager.openNewTab(isPrivate = false, focusAddress = true)
        }
        compose.setContent { MonoTheme { BrowserScreen(manager) } }
        save("widget_cold_start")
        compose.onNodeWithText(androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>().getString(com.voluene.monobrowser.R.string.palette_hint)).assertExists()
    }

    @Test fun settingsSearch() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        lateinit var manager: TabManager
        compose.runOnUiThread { manager = TabManager(app).also { it.onFirstFrame() }; manager.updateSettings { it.copy(onboardingDone = true) } }
        compose.setContent { MonoTheme { BrowserScreen(manager) } }
        compose.onNodeWithContentDescription("Menu").performClick()
        compose.waitForIdle(); compose.mainClock.advanceTimeBy(600)
        compose.onNodeWithText("Settings").performClick()
        compose.waitForIdle(); compose.mainClock.advanceTimeBy(600)
        compose.onNodeWithText("Search settings").performTextInput("dark")
        save("settings_search")
        compose.onNodeWithText("Darken sites without a dark theme").assertExists()
        org.junit.Assert.assertTrue(compose.onAllNodesWithText("Search engine").fetchSemanticsNodes().isEmpty())
        compose.onNodeWithText("dark").performTextClearance()
        compose.onNodeWithText("Search settings").performTextInput("sync")
        save("settings_sync")
        compose.onNodeWithText("Set up sync").assertExists()
    }

    @Test fun readingList() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        lateinit var manager: TabManager
        compose.runOnUiThread {
            manager = TabManager(app).also { it.onFirstFrame() } // no Activity here: WebViews may be created right away
            manager.updateSettings { it.copy(onboardingDone = true) }
        }
        val para = "Lorem ipsum dolor sit amet, consectetur adipiscing elit, sed do eiusmod tempor incididunt ut labore et dolore magna aliqua."
        val article = com.voluene.monobrowser.reader.ReaderArticle(
            "Saved article title", "example.com", "", "https://example.com/saved",
            List(6) { com.voluene.monobrowser.reader.ReaderBlock(com.voluene.monobrowser.reader.BlockKind.PARAGRAPH, para) },
        )
        manager.readingList.save(article)
        val deadline = System.currentTimeMillis() + 5000
        while (manager.readingList.items.value.isEmpty() && System.currentTimeMillis() < deadline) Thread.sleep(50)
        org.junit.Assert.assertEquals(1, manager.readingList.items.value.size)
        compose.setContent {
            val settings by manager.settings.collectAsState()
            MonoTheme(settings.themeId, settings.themeMode, settings.customTheme, settings.cornerRounding, settings.uiStyle) { BrowserScreen(manager) }
        }
        save("reading_start")
        compose.onNodeWithText("Saved article title").performClick()
        val until = System.currentTimeMillis() + 5000
        while (compose.onAllNodesWithText("1 min read").fetchSemanticsNodes().isEmpty() && System.currentTimeMillis() < until) {
            Thread.sleep(50); compose.waitForIdle()
        }
        save("reading_offline")
        compose.onNodeWithText("1 min read").assertExists()
    }

    /** Cold start → open a page → new tab → switch back → the shown tab's renderer dies → "Reload page" recovers it. */
    @Test fun coldStartTabsAndRendererRecovery() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        lateinit var manager: TabManager
        compose.runOnUiThread {
            manager = TabManager(app).also { it.onFirstFrame() }
            manager.updateSettings { it.copy(onboardingDone = true) }
        }
        compose.setContent {
            val settings by manager.settings.collectAsState()
            MonoTheme(settings.themeId, settings.themeMode, settings.customTheme, settings.cornerRounding, settings.uiStyle) { BrowserScreen(manager) }
        }
        // Session restore is asynchronous: wait until the start tab exists.
        val until = System.currentTimeMillis() + 5000
        while (manager.tabs.value.isEmpty() && System.currentTimeMillis() < until) { Thread.sleep(50); compose.waitForIdle() }
        val first = manager.activeTabId.value
        org.junit.Assert.assertTrue("a tab after cold start", manager.tabs.value.any { it.id == first })
        compose.runOnUiThread { manager.navigate(first, "https://example.com/") }
        compose.waitForIdle()
        org.junit.Assert.assertNotNull(manager.webViewFor(first))
        var second = 0L
        compose.runOnUiThread { second = manager.newTab(url = "https://example.org/") }
        compose.waitForIdle()
        org.junit.Assert.assertEquals(second, manager.activeTabId.value)
        compose.runOnUiThread { manager.switchTo(first) }
        compose.waitForIdle()
        org.junit.Assert.assertEquals(first, manager.activeTabId.value)
        // The renderer of the shown tab dies: the app lives on and shows the reload pane instead of the page.
        compose.runOnUiThread { manager.onRendererGone(first, didCrash = true) }
        save("renderer_gone")
        org.junit.Assert.assertEquals(com.voluene.monobrowser.browser.PageGone.CRASHED, manager.tabs.value.first { it.id == first }.pageGone)
        val reload = app.getString(com.voluene.monobrowser.R.string.page_gone_reload)
        compose.onNodeWithText(reload).assertExists().performClick()
        compose.waitForIdle()
        org.junit.Assert.assertEquals(com.voluene.monobrowser.browser.PageGone.NONE, manager.tabs.value.first { it.id == first }.pageGone)
        org.junit.Assert.assertNotNull("reload creates a fresh WebView", manager.webViewFor(first))
        save("renderer_recovered")
    }

    @Test fun browse() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        lateinit var manager: TabManager
        compose.runOnUiThread {
            manager = TabManager(app).also { it.onFirstFrame() } // no Activity here: WebViews may be created right away
            // The tab counter is on the bar only when chosen (a swipe on the bar opens the tabs otherwise).
            manager.updateSettings { it.copy(onboardingDone = true, tabsButtonChosen = true) }
        }
        compose.setContent {
            val settings by manager.settings.collectAsState()
            MonoTheme(settings.themeId, settings.themeMode, settings.customTheme, settings.cornerRounding, settings.uiStyle) { BrowserScreen(manager) }
        }
        save("app_start")
        compose.onNodeWithContentDescription("Menu").performClick()
        save("app_menu")
        compose.onNodeWithText("Settings").performClick()
        save("app_settings")
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        save("app_after_back")
        compose.onNodeWithText("1").performClick()
        save("app_tabs")
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }

        fun isLight(): Boolean {
            var light = true
            compose.runOnUiThread {
                val webView = manager.webViewFor(manager.activeTabId.value)!!
                val value = android.util.TypedValue()
                webView.context.theme.resolveAttribute(android.R.attr.isLightTheme, value, true)
                light = value.data != 0
            }
            return light
        }
        org.junit.Assert.assertTrue("light page theme -> light web context", isLight())
        // The page theme is independent of the browser theme: a dark browser keeps light pages.
        compose.runOnUiThread { manager.updateSettings { it.copy(themeMode = com.voluene.monobrowser.settings.ThemeMode.DARK, pageThemeMode = com.voluene.monobrowser.settings.ThemeMode.LIGHT) } }
        save("app_dark")
        org.junit.Assert.assertTrue("dark app, light page theme -> light web context", isLight())
        compose.runOnUiThread { manager.updateSettings { it.copy(pageThemeMode = com.voluene.monobrowser.settings.ThemeMode.DARK) } }
        save("app_dark_webdark")
        org.junit.Assert.assertFalse("dark page theme -> dark web context", isLight())
        // Memory pressure and background / foreground must not break the visible tab.
        compose.runOnUiThread { manager.newTab(url = "https://example.com/"); manager.onLowMemory(); manager.onAppVisible(false); manager.onAppVisible(true) }
        save("app_after_low_memory")
        org.junit.Assert.assertNotNull(manager.webViewFor(manager.activeTabId.value))
    }
}
