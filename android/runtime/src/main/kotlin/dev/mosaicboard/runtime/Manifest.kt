package dev.mosaicboard.runtime

/**
 * A parsed and validated manifest.json. It only carries app metadata, entry
 * points and runtime settings — never UI structure or program logic.
 */
class Manifest(
    val name: String,
    val version: String?,
    val description: String?,
    val uiEntry: String,
    val wrenEntry: String,
    val screens: Map<String, String>,
    val transition: String?,
    val defaultLocale: String?,
    val locales: Map<String, String>,
    val logLevel: String?,
    val appClass: String,
    val themePrimary: String?,
) {
    companion object {
        private val ALLOWED_FIELDS = setOf(
            "name", "version", "description", "entry", "runtime", "screens", "theme",
            "transition", "defaultLocale", "locales",
        )
        private val TRANSITION_MODES = setOf("smooth", "fullscreen", "instant")
        private val LOG_LEVELS = setOf("debug", "info", "warn", "error")
        private val HEX_COLOR = Regex("^#(?:[0-9a-fA-F]{3}|[0-9a-fA-F]{6})$")
        private val CLASS_NAME = Regex("^[A-Za-z_][A-Za-z0-9_]*$")

        fun parse(text: String, file: String = "manifest.json"): Manifest {
            val data = try {
                Json.parse(text)
            } catch (err: Json.JsonException) {
                throw MosaicException(
                    ErrorCodes.MANIFEST_INVALID,
                    "manifest.json is not valid JSON: ${err.message}",
                    file = file,
                    cause = err,
                )
            }
            return validate(data, file)
        }

        fun validate(data: Any?, file: String = "manifest.json"): Manifest {
            fun fail(message: String): Nothing =
                throw MosaicException(ErrorCodes.MANIFEST_INVALID, message, file = file)

            val manifest = data as? Map<*, *> ?: fail("manifest.json must contain a JSON object")
            for (key in manifest.keys) {
                if (key !is String || key !in ALLOWED_FIELDS) fail("Unknown manifest field '$key'")
            }
            val name = manifest["name"] as? String
            if (name == null || name.trim().isEmpty()) fail("Manifest field 'name' must be a non-empty string")
            val version = manifest["version"]
            if (version != null && version !is String) fail("Manifest field 'version' must be a string")
            val description = manifest["description"]
            if (description != null && description !is String) fail("Manifest field 'description' must be a string")

            val entry = manifest["entry"] as? Map<*, *>
                ?: fail("Manifest field 'entry' must be an object with 'ui' and 'wren' paths")
            for (key in entry.keys) {
                if (key != "ui" && key != "wren") fail("Unknown field 'entry.$key' in manifest.json")
            }
            fun entryPath(key: String): String {
                val value = entry[key] as? String
                if (value == null || value.trim().isEmpty()) fail("Manifest field 'entry.$key' must be a non-empty string")
                return value
            }
            val uiEntry = entryPath("ui")
            val wrenEntry = entryPath("wren")

            val screens = LinkedHashMap<String, String>()
            manifest["screens"]?.let { raw ->
                val map = raw as? Map<*, *> ?: fail("Manifest field 'screens' must be an object mapping screen names to UI paths")
                for ((rawName, rawPath) in map) {
                    val screenName = rawName?.toString() ?: ""
                    if (screenName == "main") fail("Manifest field 'screens' must not redefine the default screen 'main'")
                    val path = rawPath as? String
                    if (path == null || path.trim().isEmpty()) {
                        fail("Manifest field 'screens.$screenName' must be a non-empty string path")
                    }
                    screens[screenName] = path
                }
            }

            var logLevel: String? = null
            var appClass = "App"
            manifest["runtime"]?.let { raw ->
                val runtime = raw as? Map<*, *> ?: fail("Manifest field 'runtime' must be an object")
                for (key in runtime.keys) {
                    if (key != "logLevel" && key != "appClass") fail("Unknown field 'runtime.$key' in manifest.json")
                }
                val level = runtime["logLevel"]
                if (level != null) {
                    if (level !is String || level !in LOG_LEVELS) {
                        fail("Manifest field 'runtime.logLevel' must be one of debug, info, warn, error")
                    }
                    logLevel = level
                }
                val cls = runtime["appClass"]
                if (cls != null) {
                    if (cls !is String || !CLASS_NAME.matches(cls)) {
                        fail("Manifest field 'runtime.appClass' must be a valid Wren class name")
                    }
                    appClass = cls
                }
            }

            var themePrimary: String? = null
            manifest["theme"]?.let { raw ->
                val theme = raw as? Map<*, *> ?: fail("Manifest field 'theme' must be an object")
                for (key in theme.keys) {
                    if (key != "primary") fail("Unknown field 'theme.$key' in manifest.json")
                }
                val primary = theme["primary"]
                if (primary != null) {
                    if (primary !is String || !HEX_COLOR.matches(primary)) {
                        fail("Manifest field 'theme.primary' must be a hex colour (#RGB or #RRGGBB)")
                    }
                    themePrimary = primary
                }
            }

            val transition = manifest["transition"] as? String
            if (manifest["transition"] != null && (transition == null || transition !in TRANSITION_MODES)) {
                fail("Manifest field 'transition' must be \"smooth\", \"fullscreen\" or \"instant\"")
            }

            val defaultLocale = manifest["defaultLocale"] as? String
            if (manifest["defaultLocale"] != null && !I18n.isLocaleTag(defaultLocale)) {
                fail("Manifest field 'defaultLocale' must be a locale tag such as \"en\" or \"ja-JP\"")
            }

            val locales = LinkedHashMap<String, String>()
            manifest["locales"]?.let { raw ->
                val map = raw as? Map<*, *> ?: fail("Manifest field 'locales' must be an object mapping locale tags to JSON paths")
                if (map.isEmpty()) fail("Manifest field 'locales' must list at least one locale")
                for ((rawLocale, rawPath) in map) {
                    val locale = rawLocale?.toString() ?: ""
                    if (!I18n.isLocaleTag(locale)) fail("Manifest field 'locales' has an invalid locale tag '$locale'")
                    val path = rawPath as? String
                    if (path == null || path.trim().isEmpty()) fail("Manifest field 'locales.$locale' must be a non-empty string path")
                    locales[locale] = path
                }
                if (defaultLocale != null && !locales.containsKey(defaultLocale)) {
                    fail("Manifest field 'defaultLocale' ('$defaultLocale') must be one of the locales")
                }
            }

            return Manifest(
                name = name,
                version = version as? String,
                description = description as? String,
                uiEntry = uiEntry,
                wrenEntry = wrenEntry,
                screens = screens,
                transition = transition,
                defaultLocale = defaultLocale,
                locales = locales,
                logLevel = logLevel,
                appClass = appClass,
                themePrimary = themePrimary,
            )
        }
    }
}
