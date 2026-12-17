package dev.mosaicboard.runtime

/**
 * Persistent key/value storage for mosaicboard apps.
 *
 * Values are typed: a kind ('string' | 'number' | 'bool') is stored with the
 * value, so `Storage.get` returns a faithful string to Wren while the host can
 * keep the original type. Each app is namespaced by its manifest name so two
 * mosaicboard apps never see each other's keys.
 */
object StorageApi {
    const val PREFIX = "mosaicboard"
    const val MAX_KEY_LENGTH = 128

    /** Derives the per-app namespace from the manifest (name, else fallback). */
    fun namespace(manifestName: String?, fallback: String = "app"): String {
        val source = manifestName?.trim()?.takeIf { it.isNotEmpty() } ?: fallback
        val slug = source.lowercase()
            .replace(Regex("[^a-z0-9._-]+"), "-")
            .trim('-')
        return if (slug.isEmpty()) fallback else slug.take(64)
    }

    fun normalizeKey(key: String?, api: String = "get"): String {
        if (key == null || key.isEmpty() || key.length > MAX_KEY_LENGTH) throw invalidKey(api)
        if (key.any { it.code < 0x20 || it.code == 0x7F }) throw invalidKey(api)
        return key
    }

    private fun invalidKey(api: String) = MosaicException(
        ErrorCodes.UI_API_ERROR,
        "Storage.$api: key must be a non-empty string without control characters (max $MAX_KEY_LENGTH)",
    )

    fun coerceValue(rawValue: String, kind: String?): Any = when (kind) {
        "string" -> rawValue
        "number" -> rawValue.toDoubleOrNull()?.takeIf { it.isFinite() }
            ?: throw MosaicException(ErrorCodes.UI_API_ERROR, "Storage.set: invalid number value '$rawValue'")
        "bool" -> rawValue == "true" || rawValue == "1"
        else -> throw MosaicException(ErrorCodes.UI_API_ERROR, "Storage.set: unsupported value kind '$kind'")
    }

    fun stringForm(kind: String, value: Any): String = when (kind) {
        "bool" -> if (value == true) "true" else "false"
        "number" -> numberToString((value as? Number)?.toDouble() ?: 0.0)
        else -> value.toString()
    }
}

/** The host's key/value backend (SharedPreferences on Android, memory in tests). */
interface StorageBackend {
    fun getItem(key: String): String?
    fun setItem(key: String, value: String)
    fun removeItem(key: String)
    fun keys(): List<String>
}

/** In-memory backend: same semantics as SharedPreferences, nothing persisted. */
class MemoryStorageBackend(initial: Map<String, String> = emptyMap()) : StorageBackend {
    private val map = LinkedHashMap(initial)
    override fun getItem(key: String): String? = map[key]
    override fun setItem(key: String, value: String) { map[key] = value }
    override fun removeItem(key: String) { map.remove(key) }
    override fun keys(): List<String> = map.keys.toList()
}

class StorageStore(
    private val namespace: String,
    private val backend: StorageBackend,
) {
    private val prefix = "${StorageApi.PREFIX}.$namespace."

    private class Entry(val kind: String, val value: Any)

    fun set(key: String, rawValue: String, kind: String?) {
        val name = StorageApi.normalizeKey(key, "set")
        val value = StorageApi.coerceValue(rawValue, kind)
        val entry = Entry(kind ?: "string", value)
        backend.setItem(prefix + name, Json.stringify(mapOf("k" to entry.kind, "v" to entry.value)))
    }

    fun get(key: String): String? {
        val name = StorageApi.normalizeKey(key, "get")
        val entry = decode(backend.getItem(prefix + name)) ?: return null
        return StorageApi.stringForm(entry.kind, entry.value)
    }

    fun remove(key: String) {
        val name = StorageApi.normalizeKey(key, "remove")
        backend.removeItem(prefix + name)
    }

    fun clear() {
        for (key in backend.keys()) {
            if (key.startsWith(prefix)) backend.removeItem(key)
        }
    }

    private fun decode(text: String?): Entry? {
        if (text == null) return null
        return try {
            val parsed = Json.parse(text) as? Map<*, *> ?: return null
            val kind = parsed["k"] as? String ?: return null
            if (kind != "string" && kind != "number" && kind != "bool") return null
            val value = when (kind) {
                "string" -> parsed["v"] as? String ?: return null
                "number" -> (parsed["v"] as? Number)?.toDouble() ?: return null
                else -> parsed["v"] as? Boolean ?: return null
            }
            Entry(kind, value)
        } catch (_: Exception) {
            null
        }
    }
}

/** SharedPreferences-backed storage: one preference file, values namespaced. */
class PreferencesStorageBackend(private val prefs: android.content.SharedPreferences) : StorageBackend {
    override fun getItem(key: String): String? = prefs.getString(key, null)
    override fun setItem(key: String, value: String) { prefs.edit().putString(key, value).apply() }
    override fun removeItem(key: String) { prefs.edit().remove(key).apply() }
    override fun keys(): List<String> = prefs.all.keys.toList()
}
