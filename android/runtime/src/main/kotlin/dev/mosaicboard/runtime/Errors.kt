package dev.mosaicboard.runtime

/**
 * Structured error codes shared with the JavaScript runtime, the parser and the
 * Wren bridge. Keeping the strings identical means a message an app author sees
 * on Android matches the one the web runtime reports.
 */
object ErrorCodes {
    const val MANIFEST_NOT_FOUND = "MANIFEST_NOT_FOUND"
    const val MANIFEST_INVALID = "MANIFEST_INVALID"
    const val LOCALE_NOT_FOUND = "LOCALE_NOT_FOUND"
    const val LOCALE_INVALID = "LOCALE_INVALID"
    const val UI_FILE_NOT_FOUND = "UI_FILE_NOT_FOUND"
    const val WREN_FILE_NOT_FOUND = "WREN_FILE_NOT_FOUND"
    const val IO_ERROR = "IO_ERROR"

    const val UI_PARSE_ERROR = "UI_PARSE_ERROR"
    const val UI_UNKNOWN_COMPONENT = "UI_UNKNOWN_COMPONENT"
    const val UI_UNKNOWN_ATTRIBUTE = "UI_UNKNOWN_ATTRIBUTE"
    const val UI_INVALID_ATTRIBUTE_VALUE = "UI_INVALID_ATTRIBUTE_VALUE"
    const val UI_MISSING_ATTRIBUTE = "UI_MISSING_ATTRIBUTE"
    const val UI_DUPLICATE_ID = "UI_DUPLICATE_ID"
    const val UI_INVALID_ROOT = "UI_INVALID_ROOT"
    const val UI_INVALID_CHILD = "UI_INVALID_CHILD"

    const val WREN_LOAD_ERROR = "WREN_LOAD_ERROR"
    const val WREN_COMPILE_ERROR = "WREN_COMPILE_ERROR"
    const val WREN_RUNTIME_ERROR = "WREN_RUNTIME_ERROR"
    const val WREN_APP_NOT_FOUND = "WREN_APP_NOT_FOUND"
    const val WREN_APP_INSTANTIATION_ERROR = "WREN_APP_INSTANTIATION_ERROR"
    const val UI_EVENT_HANDLER_NOT_FOUND = "UI_EVENT_HANDLER_NOT_FOUND"
    const val UI_EVENT_DUPLICATE = "UI_EVENT_DUPLICATE"

    const val UI_ELEMENT_NOT_FOUND = "UI_ELEMENT_NOT_FOUND"
    const val UI_STATE_NOT_FOUND = "UI_STATE_NOT_FOUND"
    const val UI_STATE_TYPE_MISMATCH = "UI_STATE_TYPE_MISMATCH"
    const val UI_ELEMENT_NOT_VALUE_BEARING = "UI_ELEMENT_NOT_VALUE_BEARING"
    const val UI_SCREEN_NOT_FOUND = "UI_SCREEN_NOT_FOUND"
    const val UI_NAVIGATE_FAILED = "UI_NAVIGATE_FAILED"
    const val UI_HISTORY_EMPTY = "UI_HISTORY_EMPTY"
    const val UI_EMBED_CYCLE = "UI_EMBED_CYCLE"
    const val UI_EMBED_DEPTH = "UI_EMBED_DEPTH"
    const val UI_API_ERROR = "UI_API_ERROR"
    const val HTTP_ERROR = "HTTP_ERROR"

    const val RENDER_ERROR = "RENDER_ERROR"
    const val RUNTIME_NOT_STARTED = "RUNTIME_NOT_STARTED"
}

/** A mosaicboard error with the same context fields as the web runtime. */
class MosaicException(
    val code: String,
    override val message: String,
    var file: String? = null,
    var line: Int? = null,
    var column: Int? = null,
    var element: String? = null,
    var attribute: String? = null,
    var details: Map<String, Any?> = emptyMap(),
    cause: Throwable? = null,
) : Exception(message, cause) {

    /** One-line, human readable form used for logs and renderer error banners. */
    fun describe(): String {
        val where = buildString {
            if (file != null) append(file)
            if (line != null) append(':').append(line)
            if (column != null) append(':').append(column)
        }
        val target = if (element != null) " $element" else ""
        val suffix = if (where.isEmpty()) "" else " ($where)"
        return "$code: $message$target$suffix"
    }
}

/** Wraps any throwable as a MosaicException, keeping an existing code. */
fun Throwable.asMosaic(code: String, fallbackMessage: String): MosaicException = when (this) {
    is MosaicException -> this
    else -> MosaicException(code, message ?: fallbackMessage, cause = this)
}
