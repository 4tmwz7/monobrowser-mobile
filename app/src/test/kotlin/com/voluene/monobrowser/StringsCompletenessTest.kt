package com.voluene.monobrowser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/** Every text of the app exists in English and Polish (nothing hard-coded, nothing missing in one language). */
class StringsCompletenessTest {
    /** Every `strings*.xml` of a resource directory (each feature keeps its texts in its own file, e.g. `strings_style.xml`). */
    private fun resFiles(dir: String): List<File> {
        // Unit tests run in the module directory; tolerate the repository root as well.
        val base = listOf(File("src/main/res/$dir"), File("app/src/main/res/$dir")).first { it.isDirectory }
        return base.listFiles { f -> f.isFile && f.name.startsWith("strings") && f.name.endsWith(".xml") }!!.sortedBy { it.name }
    }

    private class Entry(val name: String, val text: String, val translatable: Boolean)

    private fun read(dir: String): Map<String, Entry> {
        val result = LinkedHashMap<String, Entry>()
        for (file in resFiles(dir)) {
            val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
            val nodes = doc.documentElement.getElementsByTagName("string")
            for (i in 0 until nodes.length) {
                val e = nodes.item(i) as org.w3c.dom.Element
                val name = e.getAttribute("name")
                assertTrue("string $name is defined twice (also in ${file.name})", name !in result)
                result[name] = Entry(name, e.textContent, e.getAttribute("translatable") != "false")
            }
        }
        return result
    }

    private val english = read("values")
    private val polish = read("values-pl")

    private fun handoffKeys(map: Map<String, Entry>) =
        map.keys.filter { it.startsWith("handoff_") || it == "menu_devices" || it.startsWith("settings_cat_devices") }.toSortedSet()

    @Test fun bothLanguagesHaveTheSameKeys() {
        val translatable = english.filterValues { it.translatable }.keys
        assertEquals("missing in Polish: " + (translatable - polish.keys), emptySet<String>(), translatable - polish.keys)
        assertEquals("only in Polish: " + (polish.keys - english.keys), emptySet<String>(), polish.keys - english.keys)
    }

    @Test fun theDevicesTextsExistInBothLanguages() {
        val keys = handoffKeys(english)
        assertTrue("expected the devices strings, found ${keys.size}", keys.size > 60)
        assertEquals(keys, handoffKeys(polish))
        assertTrue(keys.containsAll(listOf("settings_cat_devices", "menu_devices", "handoff_enable_hint", "handoff_send_to", "handoff_continue_from", "handoff_share_with", "handoff_stop_shared", "handoff_pair")))
    }

    @Test fun placeholdersAgreeBetweenTheLanguages() {
        val placeholder = Regex("%(\\d+)\\\$[sd]")
        english.forEach { (name, entry) ->
            val other = polish[name] ?: return@forEach
            val a = placeholder.findAll(entry.text).map { it.value }.toSortedSet()
            val b = placeholder.findAll(other.text).map { it.value }.toSortedSet()
            assertEquals("placeholders of $name differ", a, b)
        }
    }

    @Test fun theLanOnlyPromiseIsStatedInBothLanguages() {
        assertTrue(english.getValue("handoff_enable_hint").text.contains("no account"))
        assertTrue(english.getValue("handoff_enable_hint").text.contains("no relay server"))
        assertTrue(polish.getValue("handoff_enable_hint").text.contains("bez konta"))
    }
}
