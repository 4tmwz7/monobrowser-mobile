package com.voluene.monobrowser.media

import org.junit.Assert.assertEquals
import org.junit.Test

/** What the notification, its public version and the media session show of a page. */
class MediaInfoTest {
    @Test fun privatePageTitleAndSiteNeverReachSystemSurfaces() {
        val private = MediaInfo("Private Article Title", "secret-site.example", playing = true, private = true)
        assertEquals("Private", private.shownTitle("Private", fallback = "Read aloud"))
        assertEquals("", private.shownSubtitle)
        // Blank private title: still only the marker.
        assertEquals("Private", private.copy(title = "").shownTitle("Private", "Read aloud"))
    }

    @Test fun normalPageShowsItsTitleAndSite() {
        val normal = MediaInfo("Article", "example.com", playing = true)
        assertEquals("Article", normal.shownTitle("Private", "Read aloud"))
        assertEquals("example.com", normal.shownSubtitle)
        assertEquals("Read aloud", normal.copy(title = "").shownTitle("Private", "Read aloud"))
    }
}
