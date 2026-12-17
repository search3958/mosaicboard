package dev.mosaicboard.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class I18nTest {

    private fun catalog() = I18nCatalog(
        defaultLocale = "en",
        resources = mapOf(
            "en" to mapOf("greeting" to "Hello", "only.en" to "English only", "nested.key" to "Nested"),
            "ja" to mapOf("greeting" to "こんにちは", "nested.key" to "ネスト"),
        ),
        preferred = listOf("ja-JP", "en"),
    )

    @Test
    fun detectsThePreferredLanguage() {
        assertEquals("ja", catalog().locale)
    }

    @Test
    fun fallsBackToTheDefaultLocaleThenTheKey() {
        val i18n = catalog()
        assertEquals("こんにちは", i18n.t("greeting"))
        assertEquals("English only", i18n.t("only.en"))
        assertEquals("missing.key", i18n.t("missing.key"))
        assertTrue(i18n.has("greeting"))
        assertFalse(i18n.has("missing.key"))
    }

    @Test
    fun embedsStringReferencesInsideSentences() {
        val i18n = catalog()
        assertEquals("こんにちは, Sena!", i18n.translate("@string/greeting, Sena!"))
        assertEquals("@string/unknown stays", i18n.translate("@string/unknown stays"))
    }

    @Test
    fun switchingLocaleRelocalisesAndUnknownLocalesFail() {
        val i18n = catalog()
        assertEquals("en", i18n.setLocale("en"))
        assertEquals("ja", i18n.setLocale("ja-JP"))
        try {
            i18n.setLocale("de")
            org.junit.Assert.fail("expected unknown locale to fail")
        } catch (err: MosaicException) {
            assertEquals(ErrorCodes.UI_API_ERROR, err.code)
            assertTrue(err.message.contains("unknown locale 'de'"))
        }
    }

    @Test
    fun localeResourcesMustBeFlatStringMaps() {
        try {
            I18n.validateLocaleResource(mapOf("a" to 1), "locales/ja.json", "ja")
            org.junit.Assert.fail("expected a locale validation error")
        } catch (err: MosaicException) {
            assertEquals(ErrorCodes.LOCALE_INVALID, err.code)
            assertTrue(err.message.contains("must be a string"))
        }
        val ok = I18n.validateLocaleResource(mapOf("app.title" to "Counter"), "locales/en.json", "en")
        assertEquals("Counter", ok["app.title"])
    }

    @Test
    fun localeTagsAreValidated() {
        assertTrue(I18n.isLocaleTag("ja"))
        assertTrue(I18n.isLocaleTag("ja-JP"))
        assertFalse(I18n.isLocaleTag("japanese language"))
        assertEquals("ja-jp", I18n.normalizeLocale(" ja_JP "))
    }
}
