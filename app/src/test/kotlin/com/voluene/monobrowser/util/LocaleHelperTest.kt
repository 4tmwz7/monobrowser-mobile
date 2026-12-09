package com.voluene.monobrowser.util

import com.voluene.monobrowser.settings.AppLanguage
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test

class LocaleHelperTest {
    private val system = Locale.forLanguageTag("de-DE")

    @Test
    fun chosenLanguageWinsOverTheSystemOne() {
        assertEquals("pl", LocaleHelper.localeFor(AppLanguage.PL, system).language)
        assertEquals("en", LocaleHelper.localeFor(AppLanguage.EN, system).language)
    }

    @Test
    fun systemLanguageFollowsTheSystemLocale() {
        // Switching from Polish back to "System" in a running process must give the system locale, not the old Polish one.
        assertEquals(system, LocaleHelper.localeFor(AppLanguage.SYSTEM, system))
    }

    @Test
    fun everyLanguageOptionHasALocale() {
        AppLanguage.entries.forEach { assertEquals(it.tag ?: system.toLanguageTag(), LocaleHelper.localeFor(it, system).toLanguageTag()) }
    }
}
