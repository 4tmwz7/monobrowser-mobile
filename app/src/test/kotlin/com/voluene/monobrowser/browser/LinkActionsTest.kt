package com.voluene.monobrowser.browser

import com.voluene.monobrowser.settings.LinkLongPress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LinkActionsTest {
    @Test fun webLinks() {
        assertTrue(LinkActions.isWebLink("https://example.com/a"))
        assertTrue(LinkActions.isWebLink(" http://example.com "))
        assertFalse(LinkActions.isWebLink("mailto:a@b.c"))
        assertFalse(LinkActions.isWebLink("javascript:alert(1)"))
        assertFalse(LinkActions.isWebLink(null))
    }

    @Test fun longPressFollowsTheSettingForWebLinks() {
        assertEquals(LongPressOutcome.GLANCE, LinkActions.onLongPress("https://a.example/", LinkLongPress.GLANCE))
        assertEquals(LongPressOutcome.MENU, LinkActions.onLongPress("https://a.example/", LinkLongPress.MENU))
    }

    @Test fun nonWebLinksAlwaysGetTheMenuAndBlankLinksNothing() {
        assertEquals(LongPressOutcome.MENU, LinkActions.onLongPress("mailto:a@b.c", LinkLongPress.GLANCE))
        assertEquals(LongPressOutcome.MENU, LinkActions.onLongPress("tel:123", LinkLongPress.GLANCE))
        assertEquals(LongPressOutcome.NONE, LinkActions.onLongPress("", LinkLongPress.GLANCE))
        assertEquals(LongPressOutcome.NONE, LinkActions.onLongPress(null, LinkLongPress.MENU))
        assertEquals(LongPressOutcome.NONE, LinkActions.onLongPress("   ", LinkLongPress.GLANCE))
    }

    @Test fun menuForWebLink() {
        assertEquals(
            listOf(LinkMenuAction.OPEN_TAB, LinkMenuAction.OPEN_BACKGROUND, LinkMenuAction.OPEN_SPLIT, LinkMenuAction.OPEN_PRIVATE, LinkMenuAction.GLANCE, LinkMenuAction.COPY, LinkMenuAction.SHARE),
            LinkActions.menu("https://a.example/", sourceIsPrivate = false),
        )
    }

    @Test fun privateSourceHasNoPrivateEntry() {
        val menu = LinkActions.menu("https://a.example/", sourceIsPrivate = true)
        assertFalse(LinkMenuAction.OPEN_PRIVATE in menu)
        assertTrue(LinkMenuAction.OPEN_TAB in menu)
    }

    @Test fun splitEntryIsOnlyForWebLinks() {
        assertTrue(LinkMenuAction.OPEN_SPLIT in LinkActions.menu("https://a.example/", sourceIsPrivate = true)) // a private source splits too
        assertFalse(LinkMenuAction.OPEN_SPLIT in LinkActions.menu("mailto:a@b.c", sourceIsPrivate = false))
        assertTrue(LinkMenuAction.OPEN_SPLIT in LinkActions.imageMenu("https://a.example/", "https://a.example/i.png", sourceIsPrivate = false))
        assertFalse(LinkMenuAction.OPEN_SPLIT in LinkActions.imageMenu(null, "https://a.example/i.png", sourceIsPrivate = false))
    }

    @Test fun nonWebLinkMenuIsCopyAndShareOnly() {
        assertEquals(listOf(LinkMenuAction.COPY, LinkMenuAction.SHARE), LinkActions.menu("mailto:a@b.c", false))
    }

    @Test fun privateSourceAlwaysOpensPrivateTabs() {
        assertTrue(LinkActions.opensPrivate(sourceIsPrivate = true, explicitPrivate = false))
        assertTrue(LinkActions.opensPrivate(sourceIsPrivate = false, explicitPrivate = true))
        assertFalse(LinkActions.opensPrivate(sourceIsPrivate = false, explicitPrivate = false))
    }

    @Test fun plainImageMenuDependsOnTheSource() {
        assertEquals(
            listOf(LinkMenuAction.SAVE_IMAGE, LinkMenuAction.OPEN_IMAGE_TAB, LinkMenuAction.OPEN_IMAGE_BACKGROUND, LinkMenuAction.SHARE_IMAGE, LinkMenuAction.COPY_IMAGE),
            LinkActions.imageMenu(null, "https://img.example/a.jpg", sourceIsPrivate = false),
        )
        // data: and blob: images can only be saved.
        assertEquals(listOf(LinkMenuAction.SAVE_IMAGE), LinkActions.imageMenu(null, "data:image/png;base64,AAAA", false))
        assertEquals(listOf(LinkMenuAction.SAVE_IMAGE), LinkActions.imageMenu(null, "blob:https://x.example/123", false))
        assertTrue(LinkActions.imageMenu(null, "javascript:alert(1)", false).isEmpty())
        assertFalse(LinkActions.isSavableImage("data:text/html,hi"))
    }

    @Test fun imageLinkKeepsTheLinkActionsFirst() {
        val menu = LinkActions.imageMenu("https://example.com/article", "https://img.example/a.jpg", sourceIsPrivate = true)
        assertEquals(LinkActions.menu("https://example.com/article", true), menu.take(LinkActions.menu("https://example.com/article", true).size))
        assertTrue(LinkMenuAction.SAVE_IMAGE in menu)
        assertFalse(LinkMenuAction.OPEN_PRIVATE in menu)
        val state = LinkMenuState("https://example.com/article", 1, false, imageUrl = "https://img.example/a.jpg")
        assertEquals(LinkActions.imageMenu("https://example.com/article", "https://img.example/a.jpg", false), state.actions)
        assertEquals("https://example.com/article", state.header)
        val image = LinkMenuState("", 1, false, imageUrl = "data:image/png;base64," + "A".repeat(500))
        assertEquals(listOf(LinkMenuAction.SAVE_IMAGE), image.actions)
        assertTrue(image.header.length <= 201)
    }

    @Test fun picturesWithoutUsableSourceGetNoMenu() {
        listOf("content://media/external/images/1", "file:///sdcard/a.png", "javascript:alert(1)", "about:blank", "", "  ", null)
            .forEach { assertNull(it.toString(), LinkActions.usableImage(it)) }
        assertEquals("https://img.example/a.jpg", LinkActions.usableImage(" https://img.example/a.jpg "))
        assertEquals("data:image/png;base64,AAAA", LinkActions.usableImage("data:image/png;base64,AAAA"))
        assertEquals("blob:https://x.example/1", LinkActions.usableImage("blob:https://x.example/1"))
    }
}
