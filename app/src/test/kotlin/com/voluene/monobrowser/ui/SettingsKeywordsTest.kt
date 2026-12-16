package com.voluene.monobrowser.ui

import com.voluene.monobrowser.settings.SettingsCategory
import com.voluene.monobrowser.settings.SettingsItem
import com.voluene.monobrowser.settings.SettingsStructure
import com.voluene.monobrowser.ui.settings.settingMatches
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/** The search keywords of the settings rows (`settings_kw_<item>`, Polish and English in one untranslated string). */
class SettingsKeywordsTest {
    private val keywords: Map<String, String> = run {
        val file = listOf(File("src/main/res/values"), File("app/src/main/res/values")).first { it.isDirectory }
            .resolve("strings_settings2.xml")
        val nodes = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file).documentElement.getElementsByTagName("string")
        (0 until nodes.length).map { nodes.item(it) as org.w3c.dom.Element }
            .filter { it.getAttribute("name").startsWith("settings_kw_") }
            .associate { it.getAttribute("name").removePrefix("settings_kw_") to it.textContent }
    }

    private fun hits(query: String): Set<SettingsItem> =
        SettingsItem.entries.filter { settingMatches(query, "", null, keywords.getValue(it.name.lowercase())) }.toSet()

    private fun assertFinds(query: String, vararg items: SettingsItem) {
        val found = hits(query)
        assertTrue("\"$query\" does not find ${items.toSet() - found}", found.containsAll(items.toList()))
    }

    @Test fun everyItemHasKeywords() {
        assertEquals(SettingsItem.entries.map { it.name.lowercase() }.toSet(), keywords.keys)
        keywords.forEach { (name, words) -> assertTrue("$name has no keywords", words.isNotBlank()) }
    }

    @Test fun synonyms() {
        assertFinds("reklamy", SettingsItem.ADBLOCK, SettingsItem.EXCEPTIONS)
        assertFinds("ads", SettingsItem.ADBLOCK)
        assertFinds("dark", SettingsItem.MODE, SettingsItem.DARKEN_PAGES, SettingsItem.PAGE_THEME)
        assertFinds("ciemny", SettingsItem.MODE, SettingsItem.DARKEN_PAGES, SettingsItem.PAGE_THEME)
        assertFinds("ciasteczka", SettingsItem.CLEAR_DATA, SettingsItem.CLEAR_ON_EXIT)
        assertFinds("cookies", SettingsItem.CLEAR_DATA, SettingsItem.IDENTITY)
        assertFinds("czcionka", SettingsItem.TEXT_SIZE, SettingsItem.READER_FONT, SettingsItem.READER_SERIF)
        assertFinds("font", SettingsItem.TEXT_SIZE, SettingsItem.READER_FONT)
    }

    @Test fun passwordsAndPasskeysAreFound() {
        listOf("hasła", "password", "passkey", "klucz dostępu", "autouzupełnianie", "autofill", "bitwarden")
            .forEach { assertFinds(it, SettingsItem.PASSWORDS) }
    }

    @Test fun theColoursControlIsFoundByWhatItReplaced() {
        listOf("paleta kolorów", "color palette", "motyw kolorystyczny", "color theme", "kolory", "custom")
            .forEach { assertFinds(it, SettingsItem.PALETTE) }
    }

    @Test fun oldRowTitlesFindTheCards() {
        listOf("Check for updates", "Sprawdź aktualizacje", "Current version", "Ostatnie sprawdzenie")
            .forEach { assertFinds(it, SettingsItem.UPDATE_CARD) }
        listOf("Update lists now", "Aktualizuj listy teraz", "Last update", "Stan").forEach { assertFinds(it, SettingsItem.ADBLOCK_CARD) }
    }

    @Test fun oldCategoryNamesFindTheRowsThatMoved() {
        val fromTabs = arrayOf(
            SettingsItem.LINK_LONG_PRESS, SettingsItem.GESTURES, SettingsItem.GESTURE_TIPS, SettingsItem.PAGE_COST,
            SettingsItem.PAGE_COST_MEASURE, SettingsItem.THROTTLE_BACKGROUND,
        )
        assertFinds("Karty i gesty", *fromTabs)
        assertFinds("Tabs and gestures", *fromTabs)
        assertFinds("tabs & gestures", *fromTabs)
        val fromPrivacy = arrayOf(SettingsItem.ADBLOCK, SettingsItem.ADBLOCK_CARD, SettingsItem.PAGE_COST_RESET)
        assertFinds("Prywatność i blokowanie", *fromPrivacy)
        assertFinds("privacy and blocking", *fromPrivacy)
        val fromStartPage = SettingsStructure.blocks(SettingsCategory.GENERAL).last().items.toTypedArray()
        assertFinds("Strona startowa", *fromStartPage)
        assertFinds("start page", *fromStartPage)
        assertFinds("Wygląd", SettingsItem.TOOLBAR_POSITION, SettingsItem.BAR_LAYOUT, SettingsItem.MENU_LAYOUT)
        assertFinds("appearance", SettingsItem.TOOLBAR_POSITION, SettingsItem.ALWAYS_SHOW_BAR)
    }
}
