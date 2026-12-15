package com.voluene.monobrowser.widget

import com.voluene.monobrowser.data.TopSite
import com.voluene.monobrowser.download.DownloadItem
import com.voluene.monobrowser.download.DownloadStatus
import com.voluene.monobrowser.reader.ReadAloudState
import com.voluene.monobrowser.reader.SavedArticleInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WidgetTextTest {
    @Test fun shortenCollapsesWhitespaceAndCutsWithAnEllipsis() {
        assertEquals("a b c", WidgetText.shorten("  a \n b\tc ", 10))
        assertEquals("abcd…", WidgetText.shorten("abcdefgh", 5))
        assertEquals("abcde", WidgetText.shorten("abcde", 5))
        assertEquals("", WidgetText.shorten("abc", 0))
    }

    @Test fun monogramIsTheFirstLetterOrDigit() {
        assertEquals("R", WidgetText.monogram("rust-lang.org"))
        assertEquals("Ł", WidgetText.monogram("  łódź"))
        assertEquals("1", WidgetText.monogram("(1) inbox"))
        assertEquals("•", WidgetText.monogram("---"))
        assertEquals("•", WidgetText.monogram(""))
    }

    @Test fun joinMetaSkipsBlankParts() {
        assertEquals("a · c", WidgetText.joinMeta("a", "", "c"))
        assertEquals("", WidgetText.joinMeta("", " "))
    }

    @Test fun hostOfStripsWww() {
        assertEquals("example.com", WidgetText.hostOf("https://www.Example.com/a?b=1"))
        assertEquals("not a url", WidgetText.hostOf("not a url"))
    }
}

class WidgetSizingTest {
    @Test fun rowsFitTheHeightWithinTheBounds() {
        assertEquals(3, WidgetSizing.rows(heightDp = 160, headerDp = 42, rowDp = 36, min = 1, max = 5, fallback = 3))
        assertEquals(5, WidgetSizing.rows(heightDp = 400, headerDp = 42, rowDp = 36, min = 1, max = 5))
        assertEquals(1, WidgetSizing.rows(heightDp = 60, headerDp = 42, rowDp = 36, min = 1, max = 5))
    }

    @Test fun unknownSizeUsesTheFallback() {
        assertEquals(3, WidgetSizing.rows(0, 52, 38, 1, 5, fallback = 3))
        assertEquals(5, WidgetSizing.rows(-1, 52, 38, 1, 5)) // default fallback = max
        assertEquals(5, WidgetSizing.rows(0, 52, 38, 1, 5, fallback = 9)) // clamped
    }
}

class ReadingRowsTest {
    private fun article(n: Int, title: String = "Title $n", site: String = "site$n.org", minutes: Int = n) =
        SavedArticleInfo("id$n", "https://$site/a", title, site, minutes, savedAt = 100L - n)

    @Test fun showsTheNewestRowsAndTheTotal() {
        val items = (1..8).map { article(it) }
        val model = ReadingRows.build(items, rows = 3)
        assertEquals(8, model.total)
        assertEquals(listOf("id1", "id2", "id3"), model.rows.map { it.id })
        assertEquals("S", model.rows.first().monogram)
    }

    @Test fun rowCountIsBoundedByTheMaximum() {
        val items = (1..9).map { article(it) }
        assertEquals(ReadingRows.MAX_ROWS, ReadingRows.build(items, rows = 50).rows.size)
        assertEquals(0, ReadingRows.build(items, rows = -2).rows.size)
    }

    @Test fun aMissingTitleFallsBackToTheSiteThenTheHost() {
        val noTitle = ReadingRows.build(listOf(article(1, title = "")), 1).rows.single()
        assertEquals("site1.org", noTitle.title)
        val nothing = ReadingRows.build(listOf(SavedArticleInfo("x", "https://www.host.net/p", "", "", 2, 1)), 1).rows.single()
        assertEquals("host.net", nothing.title)
        assertEquals("host.net", nothing.site)
    }

    @Test fun longTitlesAreCut() {
        val row = ReadingRows.build(listOf(article(1, title = "x".repeat(300))), 1).rows.single()
        assertEquals(90, row.title.length)
        assertTrue(row.title.endsWith("…"))
    }

    @Test fun metaJoinsSiteMinutesAndOffline() {
        val row = ReadingRows.build(listOf(article(1)), 1).rows.single()
        assertEquals("site1.org · 1 min · offline", ReadingRows.meta(row, "1 min", "offline"))
    }

    @Test fun emptyListHasNoRows() {
        val model = ReadingRows.build(emptyList(), 3)
        assertEquals(0, model.total)
        assertTrue(model.rows.isEmpty())
    }
}

class TileCellsTest {
    private fun site(host: String, title: String = "", pinned: Boolean = false) = TopSite("https://$host/", title, host, pinned)

    @Test fun lastCellIsAdd() {
        val cells = TileCells.build(listOf(site("a.com"), site("b.com")), capacity = 8)
        assertEquals(3, cells.size)
        assertEquals(TileCells.Cell.Add, cells.last())
    }

    @Test fun sitesBeyondTheCapacityAreDropped() {
        val sites = (1..12).map { site("s$it.com") }
        val cells = TileCells.build(sites, capacity = 8)
        assertEquals(8, cells.size)
        assertEquals(7, cells.count { it is TileCells.Cell.Site })
        assertEquals(TileCells.Cell.Add, cells.last())
        assertEquals("https://s1.com/", (cells.first() as TileCells.Cell.Site).url)
    }

    @Test fun duplicateHostsShowOnce() {
        val cells = TileCells.build(listOf(site("a.com"), site("a.com"), site("b.com")), 8)
        assertEquals(listOf("a.com", "b.com"), cells.filterIsInstance<TileCells.Cell.Site>().map { it.host })
    }

    @Test fun labelPrefersAShortTitleElseTheSiteName() {
        val cells = TileCells.build(listOf(site("news.ycombinator.com", "Hacker News"), site("github.com", "x".repeat(40))), 8)
        val labels = cells.filterIsInstance<TileCells.Cell.Site>().map { it.label }
        assertEquals("Hacker News", labels[0])
        assertEquals("Github", labels[1])
    }

    @Test fun capacityOneIsOnlyAdd() {
        assertEquals(listOf(TileCells.Cell.Add), TileCells.build(listOf(site("a.com")), 1))
        assertTrue(TileCells.build(listOf(site("a.com")), 0).isEmpty())
    }

    @Test fun pinnedFlagAndMonogramAreKept() {
        val cell = TileCells.build(listOf(site("rust-lang.org", pinned = true)), 4).first() as TileCells.Cell.Site
        assertTrue(cell.pinned)
        assertEquals("R", cell.monogram)
    }

    @Test fun rowsFollowTheHeight() {
        assertEquals(2, TileCells.rowsFor(0)) // unknown
        assertEquals(1, TileCells.rowsFor(70))
        assertEquals(2, TileCells.rowsFor(160))
        assertEquals(TileCells.MAX_ROWS, TileCells.rowsFor(500))
    }
}

class NoteCardTest {
    @Test fun titleBodyAndTags() {
        val card = NoteCard.build("n-1", "# Holiday ideas\n- three days in the mountains\n- book a place\n#travel #todo", 1234L)!!
        assertEquals("Holiday ideas", card.title)
        assertEquals("- three days in the mountains\n- book a place\n#travel #todo", card.body)
        assertEquals(listOf("travel", "todo"), card.tags)
        assertEquals(1234L, card.modified)
    }

    @Test fun blankNoteIsNoCard() {
        assertNull(NoteCard.build("n-1", "  \n\n", 1L))
    }

    @Test fun bodyIsCutAndLimitedToFiveLines() {
        val text = "Title\n" + (1..9).joinToString("\n") { "line $it" }
        assertEquals(5, NoteCard.body(text).lines().size)
        val long = "Title\n" + "w ".repeat(200)
        val body = NoteCard.body(long)
        assertEquals(NoteCard.BODY_CHARS, body.length)
        assertTrue(body.endsWith("…"))
    }

    @Test fun aSingleLineNoteHasNoBody() {
        val card = NoteCard.build("n", "Only a title", 1L)!!
        assertEquals("Only a title", card.title)
        assertEquals("", card.body)
    }
}

class DownloadRowsTest {
    private fun item(id: Long, status: DownloadStatus, done: Long = 0, total: Long = 0, title: String = "file$id.zip") =
        DownloadItem(id, title, status, done, total, null)

    @Test fun runningDownloadsComeFirst() {
        val items = listOf(item(1, DownloadStatus.DONE), item(2, DownloadStatus.RUNNING, 50, 100), item(3, DownloadStatus.DONE), item(4, DownloadStatus.PAUSED, 10, 100))
        val model = DownloadRows.build(items, rows = 4)
        assertEquals(listOf(2L, 4L, 1L, 3L), model.rows.map { it.id })
        assertEquals(2, model.activeCount)
        assertEquals(4, model.total)
    }

    @Test fun rowsAreLimited() {
        val items = (1L..9L).map { item(it, DownloadStatus.DONE) }
        assertEquals(DownloadRows.MAX_ROWS, DownloadRows.build(items, 99).rows.size)
        assertEquals(2, DownloadRows.build(items, 2).rows.size)
    }

    @Test fun kindsAndProgress() {
        val rows = DownloadRows.build(
            listOf(
                item(1, DownloadStatus.RUNNING, 71, 100), item(2, DownloadStatus.PENDING), item(3, DownloadStatus.PAUSED, 1, 2),
                item(4, DownloadStatus.DONE, 5, 5), item(5, DownloadStatus.FAILED),
            ),
            rows = 4,
        ).rows
        assertEquals(71, rows[0].percent)
        assertTrue(DownloadRows.hasProgress(rows[0]))
        assertEquals(DownloadRows.Kind.PENDING, rows[1].kind)
        assertEquals(-1, rows[1].percent)
        assertTrue(DownloadRows.hasProgress(rows[2]))
        assertFalse(DownloadRows.hasProgress(rows[3]))
    }

    @Test fun blankTitleGetsAPlaceholderAndMonogramComesFromTheExtension() {
        val row = DownloadRows.build(listOf(item(1, DownloadStatus.DONE, title = "report.pdf"), item(2, DownloadStatus.DONE, title = "")), 2).rows
        assertEquals("P", row[0].monogram)
        assertEquals("?", row[1].title)
    }
}

class ReadAloudCardTest {
    private fun state(
        url: String? = "https://rust-lang.org/a", title: String = "Why Rust", site: String = "rust-lang.org", speaking: Boolean = true,
        finished: Boolean = false, private: Boolean = false, available: Boolean = true,
    ) = ReadAloudState(speaking = speaking, articleUrl = url, title = title, site = site, finished = finished, private = private, available = available)

    @Test fun playingArticle() {
        val card = ReadAloudCard.of(state())!!
        assertEquals("Why Rust", card.title)
        assertEquals("rust-lang.org", card.site)
        assertTrue(card.playing)
        assertTrue(ReadAloudCard.toggleIsPause(card))
    }

    @Test fun pausedArticleOffersPlay() {
        val card = ReadAloudCard.of(state(speaking = false))
        assertFalse(ReadAloudCard.toggleIsPause(card))
        assertFalse(ReadAloudCard.toggleIsPause(null))
    }

    @Test fun nothingLoadedFinishedOrUnavailableShowsNothing() {
        assertNull(ReadAloudCard.of(null))
        assertNull(ReadAloudCard.of(state(url = null)))
        assertNull(ReadAloudCard.of(state(finished = true)))
        assertNull(ReadAloudCard.of(state(available = false)))
    }

    @Test fun aPrivateArticleNeverReachesTheWidget() {
        assertNull(ReadAloudCard.of(state(private = true, title = "", site = "")))
        assertNull(ReadAloudCard.of(state(private = true)))
    }

    @Test fun blankTitleFallsBackToTheHost() {
        assertEquals("rust-lang.org", ReadAloudCard.of(state(title = ""))!!.title)
    }
}

/** Row counts at the launcher cell heights in use: 110 dp (nominal 2 cells) and the taller real portrait cells. */
class WidgetCellHeightTest {
    private fun download(id: Long, status: DownloadStatus, done: Long = 0, total: Long = 100) =
        DownloadItem(id, "f$id.zip", status, done, total, null)

    private fun rows(vararg statuses: DownloadStatus) =
        DownloadRows.build(statuses.mapIndexed { i, s -> download(i.toLong(), s) }, DownloadRows.MAX_ROWS).rows

    @Test fun readingListShowsThreeRowsFromTheUsualHeightOfTwoCells() {
        assertEquals(listOf(2, 3, 3, 4, 5), listOf(110, 142, 160, 180, 220).map { ReadingRows.fit(it) })
        assertEquals(3, ReadingRows.fit(0))
    }

    @Test fun downloadsCountTheProgressBarOnlyWhereThereIsOne() {
        val done = rows(DownloadStatus.DONE, DownloadStatus.DONE, DownloadStatus.DONE, DownloadStatus.DONE)
        assertEquals(listOf(2, 3, 3, 4, 4), listOf(110, 142, 160, 180, 220).map { DownloadRows.fit(it, done) })
        val running = rows(DownloadStatus.RUNNING, DownloadStatus.RUNNING, DownloadStatus.RUNNING)
        assertEquals(listOf(1, 2, 3, 3), listOf(110, 142, 160, 220).map { DownloadRows.fit(it, running) })
        assertEquals(0, DownloadRows.fit(160, emptyList()))
    }

    @Test fun tilesShowTwoRowsFromTheUsualHeightOfTwoCells() {
        assertEquals(listOf(1, 2, 2, 2, 3), listOf(110, 136, 160, 180, 220).map { TileCells.rowsFor(it) })
    }

    @Test fun noteShowsTitleBodyAndTags() {
        assertEquals(NoteCard.Fit(titleLines = 1, bodyLines = 2, tags = false), NoteCard.fit(110, hasTags = true))
        assertEquals(NoteCard.Fit(titleLines = 1, bodyLines = 3, tags = true), NoteCard.fit(150, hasTags = true))
        assertEquals(NoteCard.Fit(titleLines = 1, bodyLines = 4, tags = false), NoteCard.fit(150, hasTags = false))
        assertEquals(NoteCard.Fit(titleLines = 2, bodyLines = 7, tags = true), NoteCard.fit(220, hasTags = true))
        assertEquals(NoteCard.Fit(titleLines = 1, bodyLines = 3, tags = true), NoteCard.fit(0, hasTags = true))
    }

    @Test fun portraitIsTheNarrowTallSizeAndLandscapeTheWideLowOne() {
        val (portrait, landscape) = WidgetSizing.sizes(minWidth = 340, maxWidth = 600, minHeight = 110, maxHeight = 220)
        assertEquals(WidgetSizing.Size(340, 220), portrait)
        assertEquals(WidgetSizing.Size(600, 110), landscape)
        val (only, same) = WidgetSizing.sizes(minWidth = 340, maxWidth = 0, minHeight = 110, maxHeight = 0)
        assertEquals(only, same)
    }

    @Test fun narrowReadAloudDropsOptionalPartsSoTheRestFits() {
        for (width in 180..420 step 10) {
            val fit = ReadAloudCard.layout(width)
            // Widths of widget_readaloud.xml: padding, chip, the title's margin and the buttons shown.
            val buttons = 2 + listOf(fit.previous, fit.next).count { it }
            val used = 16 + (if (fit.chip) 36 else 0) + 10 + buttons * 36
            assertTrue("title at $width", width - used >= 60)
        }
        assertEquals(ReadAloudCard.Layout(chip = true, previous = true, next = true), ReadAloudCard.layout(360))
        assertEquals(ReadAloudCard.Layout(chip = false, previous = false, next = false), ReadAloudCard.layout(180))
    }

    @Test fun theDownloadsKeyChangesOnlyWithWhatTheWidgetShows() {
        fun key(done: Long, total: Long = 1000, status: DownloadStatus = DownloadStatus.RUNNING) =
            DownloadRows.changeKey(listOf(download(1, status, done, total)))
        assertEquals(key(100), key(105)) // same percent
        assertTrue(key(100) != key(110))
        assertTrue(key(100) != key(100, status = DownloadStatus.PAUSED))
        assertEquals(key(1_000, total = -1), key(2_000, total = -1)) // unknown size: in steps
        assertTrue(key(1_000, total = -1) != key(1_000_000, total = -1))
    }
}
