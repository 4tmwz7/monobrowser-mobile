package com.voluene.monobrowser.ui_tests

import android.content.ComponentName
import android.net.Uri
import android.os.Binder
import android.os.DeadObjectException
import android.os.Parcel
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.voluene.monobrowser.MonoApp
import com.voluene.monobrowser.download.DownloadStatus
import com.voluene.monobrowser.download.OwnDownload
import com.voluene.monobrowser.pdf.PdfActivity
import com.voluene.monobrowser.pdf.PdfService
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** The viewer when its drawing process dies: a stand-in takes the place of the service. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w400dp-h860dp-xhdpi")
class PdfRecoveryTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val app = ApplicationProvider.getApplicationContext<MonoApp>()
    private val name = ComponentName(app, PdfService::class.java)
    @Volatile private var opened = 0
    @Volatile private var diesOnOpen = false

    private val document = object : Binder() {
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            reply?.writeInt(PdfService.BROKEN)
            return true
        }
    }
    private val service = object : Binder() {
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code != PdfService.OPEN) return true
            opened++
            if (diesOnOpen) throw DeadObjectException()
            reply!!.writeInt(PdfService.OK)
            reply.writeIntArray(IntArray(24) { if (it % 2 == 0) 595 else 842 })
            reply.writeStrongBinder(document)
            return true
        }
    }

    @Before fun aDownloadedPdf() {
        shadowOf(app).setComponentNameAndServiceForBindService(name, service)
        val file = File(app.cacheDir, "a.pdf").apply { writeText("%PDF") }
        val row = OwnDownload(-1, "https://example.org/a.pdf", "a.pdf", "application/pdf", uri = Uri.fromFile(file).toString(), status = DownloadStatus.DONE, done = 4, total = 4)
        File(app.filesDir, "downloads-own.json").writeText(Json.encodeToString(ListSerializer(OwnDownload.serializer()), listOf(row)))
        File(app.filesDir, "downloads.json").writeText("[-1]")
    }

    private fun shown(text: String) = compose.waitUntil(10_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }

    private fun die() {
        compose.runOnUiThread { shadowOf(app).boundServiceConnections.last().onServiceDisconnected(name) }
        compose.waitForIdle()
    }

    @Test fun theDocumentComesBackAtTheSamePageButNotForEver() {
        ActivityScenario.launch<PdfActivity>(PdfActivity.intent(app, -1)).use {
            shown("1 / 12")
            compose.onNodeWithText("1 / 12").performClick()
            compose.onNode(hasSetTextAction()).performTextInput("7")
            compose.onNodeWithText("Go").performClick()
            shown("7 / 12")
            die()
            compose.waitUntil(10_000) { opened == 2 }
            shown("7 / 12")
            die() // again, right away
            shown("This PDF could not be opened.")
            assertEquals(2, opened)
            compose.onNodeWithText("Try again").performClick()
            shown("1 / 12")
            assertEquals(3, opened)
        }
    }

    @Test fun inTheBackgroundItWaitsForTheReader() {
        ActivityScenario.launch<PdfActivity>(PdfActivity.intent(app, -1)).use { scenario ->
            shown("1 / 12")
            scenario.moveToState(Lifecycle.State.CREATED)
            die()
            assertEquals(1, opened)
            scenario.moveToState(Lifecycle.State.RESUMED)
            compose.waitUntil(10_000) { opened == 2 }
            shown("1 / 12")
        }
    }

    @Test fun aFileThatKillsTheProcessIsTriedTwice() {
        diesOnOpen = true
        ActivityScenario.launch<PdfActivity>(PdfActivity.intent(app, -1)).use {
            shown("This PDF could not be opened.")
            assertEquals(2, opened)
        }
    }
}
