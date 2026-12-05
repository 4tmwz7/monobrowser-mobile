package com.voluene.monobrowser.ui_tests

import android.app.Notification
import android.media.session.MediaSession
import androidx.test.core.app.ApplicationProvider
import com.voluene.monobrowser.MonoApp
import com.voluene.monobrowser.ReadAloudService
import com.voluene.monobrowser.reader.BlockKind
import com.voluene.monobrowser.reader.ReaderArticle
import com.voluene.monobrowser.reader.ReaderBlock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/** Read aloud is published as media playback: what the lock screen, Now Bar and a paired watch show. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ReadAloudServiceTest {
    @Test fun mediaNotificationAndSession() {
        val app = ApplicationProvider.getApplicationContext<MonoApp>()
        val article = ReaderArticle(
            "Why monochrome interfaces age well", "example.com", "", "https://example.com/a",
            List(4) { ReaderBlock(BlockKind.PARAGRAPH, "Paragraph $it.") },
        )
        app.readAloud.play(article, 0, private = false)
        val controller = Robolectric.buildService(ReadAloudService::class.java).create().startCommand(0, 1)
        ShadowLooper.idleMainLooper()

        val notification = shadowOf(controller.get()).lastForegroundNotification
        assertNotNull(notification)
        assertEquals("Why monochrome interfaces age well", notification.extras.getString(Notification.EXTRA_TITLE))
        assertEquals("example.com", notification.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
        val token = notification.extras.getParcelable(Notification.EXTRA_MEDIA_SESSION, MediaSession.Token::class.java)
        assertNotNull("MediaStyle carries the session (Now Bar / watch read it)", token)
        // (Robolectric's MediaController does not connect to the session, so its metadata is not checked here.)
        assertEquals(4, notification.actions.size)

        app.readAloud.stop()
        ShadowLooper.idleMainLooper()
        assertTrue("stops with the reading", shadowOf(controller.get()).isStoppedBySelf)
    }

    @Test fun privateArticleNeverReachesTheNotification() {
        val app = ApplicationProvider.getApplicationContext<MonoApp>()
        val article = ReaderArticle(
            "Private Article Title", "secret-site.example", "", "https://secret-site.example/a",
            List(2) { ReaderBlock(BlockKind.PARAGRAPH, "Paragraph $it.") },
        )
        app.readAloud.play(article, 0, private = true)
        val controller = Robolectric.buildService(ReadAloudService::class.java).create().startCommand(0, 1)
        ShadowLooper.idleMainLooper()

        val notification = shadowOf(controller.get()).lastForegroundNotification
        assertNotNull(notification)
        val marker = app.getString(com.voluene.monobrowser.R.string.tab_private_marker)
        assertEquals(marker, notification.extras.getString(Notification.EXTRA_TITLE))
        assertEquals("", notification.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty())
        assertEquals(Notification.VISIBILITY_PRIVATE, notification.visibility)
        val public = notification.publicVersion
        assertNotNull(public)
        assertEquals(marker, public.extras.getString(Notification.EXTRA_TITLE))
        assertEquals("", public.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty())
        assertEquals("", app.readAloud.state.value.title)
        assertEquals("", app.readAloud.state.value.site)

        // Locked private tabs: a private article does not start (or resume) meanwhile.
        app.readAloud.privateLocked = true
        app.readAloud.pause()
        app.readAloud.resume()
        ShadowLooper.idleMainLooper()
        assertTrue(!app.readAloud.state.value.speaking)
        app.readAloud.privateLocked = false

        app.readAloud.stop()
        ShadowLooper.idleMainLooper()
        assertTrue(shadowOf(controller.get()).isStoppedBySelf)
    }
}
