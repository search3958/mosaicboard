package dev.mosaicboard.runtime

/**
 * Resource-based localisation: Android-style string resources for mosaicboard.
 *
 * An app declares its languages in manifest.json:
 *   "defaultLocale": "en",
 *   "locales": { "en": "locales/en.json", "ja": "locales/ja.json" }
 * UI markup refers to a string with `@string/key`; Wren uses I18n.t(key).
 */
object I18n {
    private val LOCALE_TAG = Regex("^[A-Za-z]{2,3}(?:-[A-Za-z0-9]{2,8})*$")
    private val STRING_REF = Regex("@string/([A-Za-z0-9_.-]+)")

    fun isLocaleTag(value: String?): Boolean = value != null && LOCALE_TAG.matches(value.trim())

    fun normalizeLocale(tag: String?): String =
        tag?.trim()?.replace('_', '-')?.lowercase() ?: ""

    /**
     * Picks the best available locale for the user's preferred language list.
     * An exact match wins over a base-language match (ja-JP -> ja), then the
     * fallback, then the first available locale.
     */
    fun detectLocale(available: List<String>, preferred: List<String>, fallback: String? = null): String {
        if (available.isEmpty()) return normalizeLocale(fallback).ifEmpty { "en" }
        val byNormalized = LinkedHashMap<String, String>()
        for (locale in available) byNormalized[normalizeLocale(locale)] = locale
        for (tag in preferred) {
            val normalized = normalizeLocale(tag)
            if (normalized.isEmpty()) continue
            byNormalized[normalized]?.let { return it }
            val base = normalized.substringBefore('-')
            byNormalized[base]?.let { return it }
            for ((key, original) in byNormalized) {
                if (key.substringBefore('-') == base) return original
            }
        }
        if (fallback != null) {
            byNormalized[normalizeLocale(fallback)]?.let { return it }
        }
        return available.first()
    }

    fun hasStringRefs(value: String?): Boolean = value != null && value.contains("@string/")

    /** Replaces every `@string/key` token using `lookup`; unknown keys stay as written. */
    fun resolveStringRefs(text: String, lookup: (String) -> String?): String {
        if (!text.contains("@string/")) return text
        return STRING_REF.replace(text) { match ->
            val key = match.groupValues[1]
            lookup(key) ?: match.value
        }
    }

    /** Validates an app's locale JSON resource: a flat object of string values. */
    fun validateLocaleResource(data: Any?, file: String = "locales", locale: String = ""): Map<String, String> {
        val where = if (locale.isNotEmpty()) "$file ($locale)" else file
        val obj = data as? Map<*, *>
            ?: throw MosaicException(ErrorCodes.LOCALE_INVALID, "$where: locale resource must be a flat JSON object of string values", file = file)
        val out = LinkedHashMap<String, String>()
        for ((rawKey, rawValue) in obj) {
            val key = rawKey?.toString() ?: ""
            if (key.trim().isEmpty()) {
                throw MosaicException(ErrorCodes.LOCALE_INVALID, "$where: locale keys must not be empty", file = file)
            }
            if (rawValue !is String) {
                throw MosaicException(ErrorCodes.LOCALE_INVALID, "$where: value for '$key' must be a string", file = file)
            }
            out[key] = rawValue
        }
        return out
    }
}

/** A loaded set of locale resources plus the active language. */
class I18nCatalog(
    defaultLocale: String = "en",
    resources: Map<String, Map<String, String>> = emptyMap(),
    preferred: List<String> = emptyList(),
) {
    val resources: Map<String, Map<String, String>> = resources.mapValues { LinkedHashMap(it.value) }
    val available: List<String> = this.resources.keys.toList()
    val defaultLocale: String
    var locale: String

    init {
        val requested = defaultLocale.trim().ifEmpty { "en" }
        this.defaultLocale = if (available.contains(requested)) requested else (available.firstOrNull() ?: requested)
        this.locale = if (available.isNotEmpty()) {
            I18n.detectLocale(available, preferred, this.defaultLocale)
        } else {
            this.defaultLocale
        }
    }

    private fun match(locale: String): String? {
        val normalized = I18n.normalizeLocale(locale)
        available.firstOrNull { I18n.normalizeLocale(it) == normalized }?.let { return it }
        val base = normalized.substringBefore('-')
        return available.firstOrNull { I18n.normalizeLocale(it).substringBefore('-') == base }
    }

    /** Switches the active language. Fails for a locale the app does not ship. */
    fun setLocale(locale: String): String {
        if (available.isEmpty()) {
            this.locale = I18n.normalizeLocale(locale).ifEmpty { this.locale }
            return this.locale
        }
        val matched = match(locale)
            ?: throw MosaicException(
                ErrorCodes.UI_API_ERROR,
                "unknown locale '$locale' (available: ${available.joinToString(", ")})",
            )
        this.locale = matched
        return this.locale
    }

    fun messages(locale: String = this.locale): Map<String, String> = resources[locale] ?: emptyMap()

    /** Looks up a key in the active locale, then the default locale, then the key. */
    fun t(key: String?): String {
        val name = key ?: ""
        if (name.isEmpty()) return ""
        resources[this.locale]?.get(name)?.let { return it }
        resources[this.defaultLocale]?.get(name)?.let { return it }
        return name
    }

    fun has(key: String?): Boolean {
        val name = key ?: ""
        return resources[this.locale]?.containsKey(name) == true ||
            resources[this.defaultLocale]?.containsKey(name) == true
    }

    /** Expands `@string/key` references in a UI string with the active locale. */
    fun translate(text: String): String = I18n.resolveStringRefs(text) { key ->
        resources[this.locale]?.get(key) ?: resources[this.defaultLocale]?.get(key)
    }
}
