package com.voluene.monobrowser.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DataSaverTest {
    @Test fun whatCountsAsMobileData() {
        assertTrue(DataSaver.isMobileData(cellular = true, wifi = false, notMetered = false))
        assertTrue("an unlimited plan is still mobile data", DataSaver.isMobileData(cellular = true, wifi = false, notMetered = true))
        assertTrue("a phone hotspot", DataSaver.isMobileData(cellular = false, wifi = true, notMetered = false))
        assertFalse(DataSaver.isMobileData(cellular = false, wifi = true, notMetered = true))
        assertFalse("a VPN over Wi-Fi and cellular", DataSaver.isMobileData(cellular = true, wifi = true, notMetered = true))
    }

    @Test fun theModeAndTheNetworkDecide() {
        for (mobile in listOf(false, true)) {
            assertFalse(DataSaver.isActive(DataSaverMode.OFF, mobile))
            assertEquals(mobile, DataSaver.isActive(DataSaverMode.MOBILE, mobile))
            assertTrue(DataSaver.isActive(DataSaverMode.ALWAYS, mobile))
        }
    }

    @Test fun aHandoffKeepsTheNewNetwork() {
        val state = DefaultNetworkState<String>()
        state.onNetwork("wifi", false)
        state.onNetwork("cellular", true)
        state.onLost("wifi") // the old one, reported late
        assertTrue(state.mobileData)
        state.onLost("cellular")
        assertFalse(state.mobileData)
    }

    @Test fun aNewNetworkKeepsTheAnswerUntilItsCapabilitiesArrive() {
        val state = DefaultNetworkState<String>()
        state.onNetwork("cellular", true)
        state.onNetwork("cellular2")
        assertTrue(state.mobileData)
        state.onLost("cellular")
        assertTrue(state.mobileData)
        state.onNetwork("wifi", false)
        assertFalse(state.mobileData)
        state.onNetwork(null)
        assertFalse(state.mobileData)
    }

    @Test fun theAutoplayGuardLeavesNoMarkInThePage() {
        assertFalse(DataSaver.AUTOPLAY_GUARD.contains("__mono"))
        assertFalse(Regex("(window|v)\\.\\w+\\s*=[^=]").containsMatchIn(DataSaver.AUTOPLAY_GUARD))
    }

    @Test fun loadImagesLiftsTheBlockForThatSiteOnly() {
        val site = DataSaver.site("www.example.com")
        assertEquals("example.com", site)
        assertTrue(DataSaver.blocksImages(true, null, site))
        assertFalse(DataSaver.blocksImages(true, DataSaver.site("example.com"), site))
        assertTrue(DataSaver.blocksImages(true, site, DataSaver.site("other.org")))
        assertFalse(DataSaver.blocksImages(false, null, site))
    }

    @Test fun theSettingIsOffByDefaultAndSurvivesTheCodec() {
        assertEquals(DataSaverMode.OFF, SettingsCodec.decode("{}")!!.dataSaver)
        assertEquals(DataSaverMode.OFF, SettingsCodec.decode("""{"dataSaver":"SOMETHING_NEW"}""")!!.dataSaver)
        val stored = SettingsCodec.encode(AppSettings(dataSaver = DataSaverMode.MOBILE))
        assertEquals(DataSaverMode.MOBILE, SettingsCodec.decode(stored)!!.dataSaver)
    }
}
