package com.voluene.monobrowser.ui_tests

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import com.voluene.monobrowser.notes.NotesRepository
import com.voluene.monobrowser.notes.NotesStore
import com.voluene.monobrowser.settings.ThemeMode
import com.voluene.monobrowser.settings.UiStyle
import com.voluene.monobrowser.ui.notes.NotesScreen
import com.voluene.monobrowser.ui.theme.MonoTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** The notes list and editor driven on the JVM. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w400dp-h860dp-xhdpi")
class NotesUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    @get:Rule val temp = TemporaryFolder()

    private fun repository() =
        NotesRepository(NotesStore(File(temp.root, "notes")), CoroutineScope(Dispatchers.Unconfined), Dispatchers.Unconfined, debounceMs = 1)

    private fun show(repo: NotesRepository, initialId: String? = null, style: UiStyle = UiStyle.MONO, dark: Boolean = false) {
        compose.setContent {
            MonoTheme(mode = if (dark) ThemeMode.DARK else ThemeMode.LIGHT, uiStyle = style) {
                NotesScreen(repo, initialId, onOpenUrl = {}, onClose = {}, currentPage = "Example" to "https://example.com/")
            }
        }
    }

    /** The editor's text field (the list's search field stays composed underneath the editor). */
    private fun editor() = compose.onNode(hasSetTextAction() and !hasText("Search notes"))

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

    @Test fun swipeDeletesAndUndoKeepsTheNote() {
        val repo = repository()
        repo.create("# Alpha\nfirst")
        repo.create("# Beta\nsecond #work")
        show(repo)
        compose.onNodeWithText("Alpha").performTouchInput { swipeLeft() }
        compose.waitForIdle()
        assertEquals(listOf("Beta"), repo.notes.value.map { it.title })
        compose.onNodeWithText("Undo").performClick()
        compose.waitForIdle()
        // The restored row must not come back already swiped away (and delete itself again).
        compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()
        assertEquals(setOf("Alpha", "Beta"), repo.notes.value.map { it.title }.toSet())
        compose.onNodeWithText("Alpha").assertExists()
        save("notes-list")
    }

    @Test fun enterContinuesTheListAndUndoTakesItBack() {
        val repo = repository()
        val id = repo.create("")
        show(repo, id)
        val field = editor()
        field.performTextInput("- milk")
        field.performTextInput("\n")
        compose.waitForIdle()
        assertEquals("- milk\n- ", repo.read(id))
        field.performTextInput("eggs")
        field.performTextInput("\n")
        field.performTextInput("\n") // an empty item ends the list
        compose.waitForIdle()
        assertEquals("- milk\n- eggs\n", repo.read(id))
        compose.onNodeWithContentDescription("Undo").performClick()
        compose.waitForIdle()
        assertEquals("- milk\n- eggs\n- ", repo.read(id))
        compose.onNodeWithContentDescription("Redo").performClick()
        compose.waitForIdle()
        assertEquals("- milk\n- eggs\n", repo.read(id))
    }

    @Test fun toolbarFormatsAndThePreviewTogglesTasks() {
        val repo = repository()
        val id = repo.create("")
        show(repo, id)
        compose.onNodeWithContentDescription("Checklist").performClick()
        editor().performTextInput("bread")
        compose.onNodeWithContentDescription("Bold").performClick()
        compose.waitForIdle()
        assertEquals("- [ ] **bread**", repo.read(id))
        compose.onNodeWithText("Preview").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("bread").performClick()
        compose.waitForIdle()
        assertEquals("- [x] **bread**", repo.read(id))
    }

    private val sample = "# Shopping\n\nBuy **fresh** things, *today* #home\n\n- [x] milk\n- [ ] bread with `code`\n\n> a quote\n\n[link](https://example.com/)\n"

    private fun editorShot(name: String, style: UiStyle, dark: Boolean) {
        val repo = repository()
        val id = repo.create(sample)
        show(repo, id, style, dark)
        save(name)
    }

    @Test fun editorMono() = editorShot("notes-editor-mono", UiStyle.MONO, dark = false)

    @Test fun editorMaterialDark() = editorShot("notes-editor-material-dark", UiStyle.MATERIAL, dark = true)

    @Test fun editorMenuAndFind() {
        val repo = repository()
        val id = repo.create(sample)
        show(repo, id)
        compose.onAllNodesWithContentDescription("More")[1].performClick() // [0] is the list's
        compose.onNodeWithText("Insert link to this page").assertExists()
        save("notes-editor-menu")
        compose.onNodeWithText("Find in note").performClick()
        // The find field, above the note's own field.
        compose.onNode(hasSetTextAction() and hasText("Find…")).performTextInput("milk")
        compose.waitForIdle()
        compose.onNodeWithText("1 of 1").assertExists()
        save("notes-editor-find")
    }
}
