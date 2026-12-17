package dev.mosaicboard.runtime

/**
 * Runtime-owned key-value state with type checking and per-key subscriptions.
 * Only keys defined by UI bindings can be read or written; an unknown key is an
 * error, never silently created.
 */
class StateStore {

    private val values = LinkedHashMap<String, Any>()
    private val types = LinkedHashMap<String, String>()
    private val subscribers = LinkedHashMap<String, MutableList<(Any?, Any?, String) -> Unit>>()

    private fun checkValue(key: String, value: Any?): String {
        val type = when (value) {
            is String -> "string"
            is Boolean -> "boolean"
            is Int, is Long -> "number"
            is Double -> if (value.isFinite()) "number" else null
            is Float -> if (value.isFinite()) "number" else null
            else -> null
        }
        if (type == null) {
            throw MosaicException(
                ErrorCodes.UI_STATE_TYPE_MISMATCH,
                "State '$key' only accepts string, number or boolean values, got ${describeValue(value)}",
                details = mapOf("stateKey" to key, "value" to value),
            )
        }
        return type
    }

    private fun describeValue(value: Any?): String = when (value) {
        null -> "null"
        is Number -> "number ($value)"
        is String -> "string (${Json.quote(value)})"
        is Boolean -> "boolean ($value)"
        else -> value::class.java.simpleName
    }

    /**
     * Defines a state key. Re-defining an existing key with the same type keeps
     * the current value (used when navigating between screens).
     */
    fun define(key: String, initialValue: Any?): Any? {
        if (key.isEmpty()) {
            throw MosaicException(ErrorCodes.UI_STATE_TYPE_MISMATCH, "State key must be a non-empty string")
        }
        val type = checkValue(key, initialValue)
        if (values.containsKey(key)) {
            if (types[key] != type) {
                throw MosaicException(
                    ErrorCodes.UI_STATE_TYPE_MISMATCH,
                    "State '$key' is already defined as ${types[key]}, cannot redefine as $type",
                    details = mapOf("stateKey" to key, "expected" to types[key], "actual" to type),
                )
            }
            return values[key]
        }
        values[key] = initialValue ?: ""
        types[key] = type
        subscribers[key] = ArrayList()
        return initialValue
    }

    fun has(key: String): Boolean = values.containsKey(key)

    fun typeOf(key: String): String? = types[key]

    fun keys(): List<String> = values.keys.toList()

    fun get(key: String): Any {
        if (!values.containsKey(key)) {
            throw MosaicException(ErrorCodes.UI_STATE_NOT_FOUND, "State '$key' is not defined", details = mapOf("stateKey" to key))
        }
        return values[key] ?: ""
    }

    /**
     * Updates a key. Returns true when the value changed and subscribers ran.
     * Writing the same value is a no-op so no redraw is requested.
     */
    fun set(key: String, value: Any?): Boolean {
        if (!values.containsKey(key)) {
            throw MosaicException(ErrorCodes.UI_STATE_NOT_FOUND, "State '$key' is not defined", details = mapOf("stateKey" to key))
        }
        val type = checkValue(key, value)
        val expected = types[key]
        if (type != expected) {
            throw MosaicException(
                ErrorCodes.UI_STATE_TYPE_MISMATCH,
                "State '$key' expects $expected, got ${describeValue(value)}",
                details = mapOf("stateKey" to key, "expected" to expected, "actual" to type),
            )
        }
        val normalized = normalize(value)
        val previous = values[key]
        if (previous == normalized && previous?.javaClass == normalized?.javaClass) return false
        values[key] = normalized ?: ""
        var firstError: Throwable? = null
        for (listener in subscribers[key].orEmpty().toList()) {
            try {
                listener(normalized, previous, key)
            } catch (err: Throwable) {
                if (firstError == null) firstError = err
            }
        }
        if (firstError != null) throw firstError
        return true
    }

    /** Subscribes to changes for one key; returns an unsubscribe function. */
    fun subscribe(key: String, listener: (Any?, Any?, String) -> Unit): () -> Unit {
        if (!values.containsKey(key)) {
            throw MosaicException(ErrorCodes.UI_STATE_NOT_FOUND, "State '$key' is not defined", details = mapOf("stateKey" to key))
        }
        val listeners = subscribers.getValue(key)
        listeners.add(listener)
        return { listeners.remove(listener) }
    }

    fun snapshot(): Map<String, Any> = LinkedHashMap(values)

    private fun normalize(value: Any?): Any? = when (value) {
        is Int -> value.toDouble()
        is Long -> value.toDouble()
        is Float -> value.toDouble()
        else -> value
    }
}

/** String form handed to Wren (which only sees text). */
fun stateString(value: Any?): String = when (value) {
    null -> ""
    is String -> value
    is Boolean -> if (value) "true" else "false"
    is Double -> numberToString(value)
    is Number -> numberToString(value.toDouble())
    else -> value.toString()
}
