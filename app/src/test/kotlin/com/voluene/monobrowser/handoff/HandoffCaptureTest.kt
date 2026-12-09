package com.voluene.monobrowser.handoff

import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HandoffCaptureTest {
    /** What `evaluateJavascript` calls back with: the script's string result as a JSON string literal. */
    private fun wrapped(inner: String): String = Json.encodeToString(String.serializer(), inner)

    private val page = """{"scroll":{"fraction":0.42,"anchor":{"id":"intro","offset":12.5}},""" +
        """"forms":[{"i":0,"id":"q","name":"query","type":"text","value":"hello","checked":null},""" +
        """{"i":1,"id":null,"name":null,"type":"checkbox","value":"on","checked":true},""" +
        """{"i":2,"id":"pw","name":"password","type":"password","value":"secret","checked":null}],""" +
        """"media":[{"i":0,"tag":"video","src":"https://example.com/v.mp4","t":61.5,"d":300,"paused":true}]}"""

    // ---- unwrap ----

    @Test fun unwrapReadsTheDoubleEncodedResult() {
        val obj = HandoffCapture.unwrap(wrapped(page))!!
        assertTrue("scroll" in obj && "forms" in obj && "media" in obj)
    }

    @Test fun unwrapGivesNullForAnythingElse() {
        assertNull(HandoffCapture.unwrap(null))
        assertNull(HandoffCapture.unwrap(""))
        assertNull(HandoffCapture.unwrap("null"))
        assertNull(HandoffCapture.unwrap("42"))
        assertNull(HandoffCapture.unwrap(page)) // the object itself, not a string literal
        assertNull(HandoffCapture.unwrap(wrapped("not json")))
        assertNull(HandoffCapture.unwrap(wrapped("[1,2]")))
        assertNull(HandoffCapture.unwrap("\"unterminated"))
    }

    // ---- build ----

    @Test fun aTabWithFormsKeepsTheValuesButNeverPasswords() {
        val tab = HandoffCapture.build(wrapped(page), "https://example.com/a", "Example", "Work", withForms = true)!!
        assertEquals("https://example.com/a", tab.url)
        assertEquals("Example", tab.title)
        assertEquals("Work", tab.ws)
        assertEquals(0.42, tab.scroll!!.fraction, 1e-9)
        assertEquals("intro", tab.scroll!!.anchorId)
        assertEquals(listOf("hello", "on"), tab.forms.map { it.value })
        assertTrue("password fields are dropped", tab.forms.none { it.type == "password" })
        assertEquals(61.5, tab.media.single().t, 1e-9)
    }

    @Test fun withoutFormsNoValueLeaves() {
        val tab = HandoffCapture.build(wrapped(page), "https://example.com/a", "Example", null, withForms = false)!!
        assertTrue(tab.forms.isEmpty())
        assertNull(tab.ws)
        assertNotNull(tab.scroll)
        assertEquals(1, tab.media.size)
    }

    @Test fun aFailedScriptStillGivesThePlainTab() {
        val tab = HandoffCapture.build(null, "https://example.com/", "T", "W", withForms = true)!!
        assertEquals("https://example.com/", tab.url)
        assertNull(tab.scroll)
        assertTrue(tab.forms.isEmpty() && tab.media.isEmpty())
    }

    @Test fun onlyHttpPagesMayBeHandedOff() {
        for (url in listOf("", "about:blank", "file:///sdcard/x.html", "javascript:alert(1)", "monobrowser://settings", "https://", "ftp://example.com/", "https:///no-host", "https://exa\u0001mple.com/")) {
            assertNull(url, HandoffCapture.build(wrapped(page), url, "T", null, withForms = true))
        }
        assertNotNull(HandoffCapture.build(null, "http://192.168.1.1:8080/", "T", null, withForms = false))
    }

    @Test fun aLongTitleIsCut() {
        val tab = HandoffCapture.build(null, "https://example.com/", "x".repeat(2000), null, withForms = false)!!
        assertEquals(Limits.TITLE, tab.title.length)
    }

    @Test fun withoutFormsDropsOnlyTheForms() {
        val tab = HandoffCapture.build(wrapped(page), "https://example.com/a", "E", null, withForms = true)!!
        val plain = HandoffCapture.withoutForms(tab)
        assertTrue(plain.forms.isEmpty())
        assertEquals(tab.copy(forms = emptyList()), plain)
    }

    // ---- form labels ----

    @Test fun formLabelsNameTheFieldsNeverTheValues() {
        val forms = listOf(
            PageForm(0, "q", "query", "text", "hello", null),
            PageForm(1, "email", null, "email", "me@example.com", null),
            PageForm(2, null, null, "checkbox", "on", true),
            PageForm(3, null, "query", "text", "again", null),
        )
        val labels = HandoffCapture.formLabels(forms)
        assertEquals(listOf("query", "email", "checkbox"), labels)
        assertTrue(labels.none { it == "hello" || it == "me@example.com" })
    }

    @Test fun isOpenableFollowsTheProtocolRule() {
        assertTrue(HandoffCapture.isOpenable(HandoffTab("https://example.com/", "T")))
        assertFalse(HandoffCapture.isOpenable(HandoffTab("javascript:alert(1)", "T")))
    }

    // ---- menus ----

    private fun peer(id: String, name: String, state: PeerState) = PeerView(id, name, "android", state, emptyList(), null)
    private val online = peer("a", "Phone", PeerState.ONLINE)
    private val found = peer("b", "Laptop", PeerState.FOUND)
    private val offline = peer("c", "Old tablet", PeerState.OFFLINE)

    @Test fun targetsAreReachableDevicesOnlineFirstThenByName() {
        val zed = peer("d", "Zed", PeerState.ONLINE)
        val ann = peer("e", "ann", PeerState.FOUND)
        assertEquals(listOf("a", "d", "e", "b"), HandoffMenu.targets(listOf(found, offline, zed, ann, online)).map { it.id })
        assertEquals(emptyList<PeerView>(), HandoffMenu.targets(listOf(offline)))
    }

    private fun actions(entries: List<DevicesEntry>) = entries.map { it.action }

    @Test fun whenTheFeatureIsOffTheOnlyRowLeadsToSettings() {
        val rows = HandoffMenu.entries(enabled = false, privateTab = false, tabShareable = true, targets = listOf(online), sessionActive = false)
        assertEquals(listOf(DevicesEntry(DevicesAction.SETTINGS)), rows)
    }

    @Test fun oneDeviceIsNamedInEveryRow() {
        val rows = HandoffMenu.entries(true, privateTab = false, tabShareable = true, targets = listOf(online), sessionActive = false)
        assertEquals(listOf(DevicesAction.SEND, DevicesAction.CONTINUE, DevicesAction.SHARE, DevicesAction.PAIR), actions(rows))
        assertEquals(listOf("a", "a", "a", null), rows.map { it.deviceId })
        assertEquals("Phone", rows.first().deviceName)
    }

    @Test fun severalDevicesMeanAPicker() {
        val rows = HandoffMenu.entries(true, false, true, listOf(online, found), false)
        assertEquals(listOf(DevicesAction.SEND, DevicesAction.CONTINUE, DevicesAction.SHARE, DevicesAction.PAIR), actions(rows))
        assertTrue(rows.take(3).all { it.deviceId == null && it.deviceName == null })
    }

    @Test fun noReachableDeviceLeavesOnlyPairing() {
        assertEquals(listOf(DevicesAction.PAIR), actions(HandoffMenu.entries(true, false, true, emptyList(), false)))
    }

    @Test fun aPrivateTabOffersNothingThatMovesIt() {
        val rows = HandoffMenu.entries(true, privateTab = true, tabShareable = true, targets = listOf(online), sessionActive = false)
        assertEquals(listOf(DevicesAction.PAIR), actions(rows))
    }

    @Test fun aPageThatIsNotHttpCannotBeSentButOthersWork() {
        val rows = HandoffMenu.entries(true, privateTab = false, tabShareable = false, targets = listOf(online), sessionActive = false)
        assertEquals(listOf(DevicesAction.CONTINUE, DevicesAction.SHARE, DevicesAction.PAIR), actions(rows))
    }

    @Test fun anActiveSessionOffersStopInsteadOfShare() {
        val rows = HandoffMenu.entries(true, false, true, listOf(online), sessionActive = true)
        assertEquals(listOf(DevicesAction.SEND, DevicesAction.CONTINUE, DevicesAction.STOP, DevicesAction.PAIR), actions(rows))
        // Stopping stays possible from a private tab.
        assertEquals(listOf(DevicesAction.STOP, DevicesAction.PAIR), actions(HandoffMenu.entries(true, true, false, listOf(online), true)))
    }

    @Test fun theMenuOfOneTabOnlySends() {
        assertEquals(
            listOf(DevicesEntry(DevicesAction.SEND, "a", "Phone")),
            HandoffMenu.tabEntries(true, privateTab = false, tabShareable = true, targets = listOf(online)),
        )
        assertEquals(listOf(DevicesEntry(DevicesAction.SETTINGS)), HandoffMenu.tabEntries(false, false, true, listOf(online)))
        assertEquals(emptyList<DevicesEntry>(), HandoffMenu.tabEntries(true, privateTab = true, tabShareable = true, targets = listOf(online)))
        assertEquals(emptyList<DevicesEntry>(), HandoffMenu.tabEntries(false, privateTab = true, tabShareable = true, targets = listOf(online)))
        assertEquals(emptyList<DevicesEntry>(), HandoffMenu.tabEntries(true, false, tabShareable = false, targets = listOf(online)))
        assertEquals(emptyList<DevicesEntry>(), HandoffMenu.tabEntries(true, false, true, emptyList()))
    }

    // ---- mirror workspace name ----

    @Test fun theMirrorWorkspaceIsNamedAfterWorkspaceAndDevice() {
        assertEquals("Research · Phone", HandoffNames.mirrorName("Research", "Phone"))
        assertEquals("Space · Phone", HandoffNames.mirrorName("  ", "Phone"))
    }

    @Test fun aLongMirrorNameStaysWithinTheLimit() {
        val name = HandoffNames.mirrorName("w".repeat(80), "Kitchen tablet")
        assertTrue(name.length <= 40)
        assertTrue(name.endsWith(" · Kitchen tablet"))
        assertTrue(HandoffNames.mirrorName("Work", "d".repeat(80)).length <= 40)
    }
}
