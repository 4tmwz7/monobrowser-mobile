package com.voluene.monobrowser.settings

import org.junit.Assert.assertEquals
import org.junit.Test

class SettingsLinksTest {
    private fun resolve(target: SettingsTarget) = SettingsLinks.resolve(target)

    @Test fun aCategoryOpensAsItIs() {
        assertEquals(SettingsDestination(SettingsCategory.ADBLOCK), resolve(SettingsTarget.AD_BLOCKING))
        assertEquals(SettingsDestination(SettingsCategory.DEVICES), resolve(SettingsTarget.DEVICES))
    }

    @Test fun aRowOpensItsCategoryAndIsHighlighted() {
        assertEquals(
            SettingsDestination(SettingsCategory.PAGES, highlight = SettingsItem.READER_FONT),
            resolve(SettingsTarget.of(SettingsItem.READER_FONT)),
        )
        // The item decides, whatever category came with it.
        assertEquals(SettingsCategory.PERFORMANCE, resolve(SettingsTarget(SettingsCategory.ABOUT, SettingsItem.PAGE_COST)).category)
    }

    @Test fun aSubPageRowOpensTheSubPage() {
        assertEquals(
            SettingsDestination(SettingsCategory.PRIVACY, SettingsItem.PRIVATE_TABS, SettingsItem.PRIVATE_SECURE),
            resolve(SettingsTarget.of(SettingsItem.PRIVATE_SECURE)),
        )
        assertEquals(SettingsItem.IDENTITY, resolve(SettingsTarget.of(SettingsItem.IDENTITY_KEEP)).subPage)
        // The row that opens a sub-page is itself on the category page.
        assertEquals(null, resolve(SettingsTarget.of(SettingsItem.IDENTITY)).subPage)
    }

    @Test fun pairingOpensThePairingPage() {
        assertEquals(SettingsDestination(SettingsCategory.DEVICES, pairing = true), resolve(SettingsTarget.PAIRING))
        assertEquals(SettingsItem.DEVICES_PAIR, resolve(SettingsTarget.of(SettingsItem.DEVICES_PAIR)).highlight)
    }
}
