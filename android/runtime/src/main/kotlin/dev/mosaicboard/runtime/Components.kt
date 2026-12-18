package dev.mosaicboard.runtime

/** Expected state type for components that support `bind`. */
val BIND_TYPES: Map<String, String> = linkedMapOf(
    "text" to "string",
    "badge" to "string",
    "input" to "string",
    "textarea" to "string",
    "radio-group" to "string",
    "select" to "string",
    "checkbox" to "boolean",
    "switch" to "boolean",
    "slider" to "number",
    "progress" to "number",
    "list-item" to "string",
    "tabs" to "string",
    "accordion-item" to "boolean",
    "sidebar" to "boolean",
    "bottom-sheet" to "boolean",
    "bottom-nav" to "string",
    "list" to "string",
    "chat-bubble" to "string",
)

/** Components whose value can be read/written via UI.get / UI.set. */
val VALUE_BEARING: Set<String> = setOf(
    "text", "badge", "button", "chip", "input", "textarea", "checkbox", "switch",
    "radio-group", "select", "slider", "progress", "list-item", "tabs",
    "accordion-item", "sidebar", "bottom-sheet", "bottom-nav", "list",
    "chat-bubble",
)

/** Components whose visibility is an expand/collapse state (UI.show / UI.hide). */
val COLLAPSIBLE: Set<String> = setOf("accordion-item", "sidebar", "bottom-sheet")

/** One component of the UI language and the attributes it accepts. */
class ComponentSchema(
    val tag: String,
    val kind: String,
    val allowsText: Boolean = false,
    val childrenOnly: List<String>? = null,
    val required: List<String> = emptyList(),
    val attrs: List<String> = emptyList(),
    val rootOnly: Boolean = false,
)

object Components {
    val DEFAULT_TRANSITION = "smooth"

    private fun schema(
        tag: String,
        kind: String,
        allowsText: Boolean = false,
        childrenOnly: List<String>? = null,
        required: List<String> = emptyList(),
        attrs: List<String> = emptyList(),
        rootOnly: Boolean = false,
    ) = ComponentSchema(tag, kind, allowsText, childrenOnly, required, attrs, rootOnly)

    val ALL: Map<String, ComponentSchema> = listOf(
        // Layout -----------------------------------------------------------------
        schema("window", "container", attrs = listOf("title", "primary", "back", "transition"), rootOnly = true),
        schema("column", "container", attrs = listOf("id", "width", "height", "padding", "spacing")),
        schema("row", "container", attrs = listOf("id", "width", "height", "padding", "spacing")),
        schema("scroll", "container", attrs = listOf("id", "width", "height", "padding", "spacing")),
        schema("frame", "container", attrs = listOf("id", "width", "height", "padding")),
        schema("card", "container", attrs = listOf("id", "width", "height", "padding", "spacing")),
        schema("grid", "container", attrs = listOf("id", "width", "height", "padding", "spacing", "columns")),
        schema("divider", "leaf", attrs = listOf("id", "width", "height")),
        schema("embed", "leaf", required = listOf("screen"), attrs = listOf("id", "screen", "width", "height")),
        schema("space", "leaf", attrs = listOf("id", "width", "height")),

        // Display ----------------------------------------------------------------
        schema("text", "leaf", allowsText = true, attrs = listOf("id", "bind", "size", "width", "height")),
        schema("badge", "leaf", allowsText = true, attrs = listOf("id", "bind", "size", "width", "height")),
        schema("image", "leaf", required = listOf("src"), attrs = listOf("id", "src", "width", "height")),

        // Actions / inputs -------------------------------------------------------
        schema(
            "button", "leaf", allowsText = true,
            attrs = listOf(
                "id", "on-click", "to", "toggle", "variant", "size", "icon", "icon-end",
                "disabled", "selected", "transition", "width", "height",
            ),
        ),
        schema(
            "button-group", "container", childrenOnly = listOf("button"),
            attrs = listOf("id", "width", "height", "padding", "spacing"),
        ),
        schema("chip", "leaf", allowsText = true, attrs = listOf("id", "on-click", "size", "icon", "selected", "width", "height")),
        schema(
            "input", "leaf",
            attrs = listOf("id", "bind", "placeholder", "size", "width", "height", "on-change", "caret"),
        ),
        schema(
            "textarea", "leaf", allowsText = true,
            attrs = listOf("id", "bind", "placeholder", "rows", "size", "width", "height", "on-change", "caret"),
        ),
        schema("checkbox", "leaf", allowsText = true, attrs = listOf("id", "bind", "checked", "size", "width", "height", "on-change")),
        schema("switch", "leaf", allowsText = true, attrs = listOf("id", "bind", "checked", "size", "width", "height", "on-change")),
        schema(
            "radio-group", "container", childrenOnly = listOf("radio"),
            attrs = listOf("id", "bind", "width", "height", "padding", "spacing", "on-change"),
        ),
        schema("radio", "leaf", allowsText = true, required = listOf("value"), attrs = listOf("value", "checked", "size")),
        schema(
            "slider", "leaf",
            attrs = listOf("id", "bind", "value", "min", "max", "step", "width", "height", "on-change"),
        ),
        schema(
            "select", "container", childrenOnly = listOf("option"),
            attrs = listOf("id", "bind", "size", "width", "height", "on-change"),
        ),
        schema("option", "leaf", allowsText = true, required = listOf("value"), attrs = listOf("value", "selected")),

        // Feedback ---------------------------------------------------------------
        schema(
            "progress", "leaf",
            attrs = listOf("id", "bind", "value", "max", "indeterminate", "variant", "width", "height"),
        ),

        // Material 3 Expressive widgets ------------------------------------------
        schema(
            "list", "container", childrenOnly = listOf("list-item"),
            attrs = listOf("id", "bind", "sortable", "on-change", "width", "height", "padding"),
        ),
        schema(
            "list-item", "container", allowsText = true,
            attrs = listOf(
                "id", "bind", "value", "icon", "on-click", "to", "toggle", "transition",
                "size", "width", "height",
            ),
        ),
        schema("accordion", "container", childrenOnly = listOf("accordion-item"), attrs = listOf("id", "width", "height", "padding")),
        schema(
            "accordion-item", "container", required = listOf("title"),
            attrs = listOf("id", "bind", "title", "open", "on-change"),
        ),
        schema(
            "sidebar", "container",
            attrs = listOf("id", "bind", "open", "width", "padding", "spacing", "on-change"),
        ),
        schema("fab", "container", allowsText = true, attrs = listOf("id", "on-click", "to", "icon", "transition", "size", "width", "height")),
        schema("fab-action", "leaf", required = listOf("label"), attrs = listOf("id", "label", "icon", "on-click", "to", "transition")),
        schema("tabs", "container", childrenOnly = listOf("tab"), attrs = listOf("id", "bind", "size", "width", "on-change")),
        schema("tab", "leaf", allowsText = true, required = listOf("value"), attrs = listOf("value", "panel", "icon")),

        // Sheets, bars and conversational UI -------------------------------------
        schema(
            "bottom-sheet", "container",
            attrs = listOf("id", "bind", "open", "title", "width", "padding", "spacing", "on-change"),
        ),
        schema(
            "bottom-nav", "container", childrenOnly = listOf("bottom-nav-item"),
            attrs = listOf("id", "bind", "width", "on-change"),
        ),
        schema(
            "bottom-nav-item", "leaf", allowsText = true,
            required = listOf("value", "label"),
            attrs = listOf("id", "value", "label", "icon", "to", "on-click", "transition"),
        ),
        schema("toolbar", "container", allowsText = true, attrs = listOf("id", "title", "width", "padding", "spacing")),
        schema(
            "chat-bubble", "container", allowsText = true,
            attrs = listOf("id", "bind", "side", "time", "author", "width"),
        ),

        // Icons ------------------------------------------------------------------
        schema("icon", "leaf", required = listOf("name"), attrs = listOf("name", "size", "width", "height")),
    ).associateBy { it.tag }

    /** Components that may only appear inside a specific parent. */
    val REQUIRED_PARENT: Map<String, String> = mapOf(
        "list-item" to "list",
        "accordion-item" to "accordion",
        "tab" to "tabs",
        "fab-action" to "fab",
        "radio" to "radio-group",
        "bottom-nav-item" to "bottom-nav",
        "option" to "select",
    )

    val VALUE_LIST_PARENTS: Map<String, String> = mapOf(
        "bottom-nav" to "bottom-nav-item",
        "tabs" to "tab",
        "select" to "option",
        "radio-group" to "radio",
    )

    fun get(tag: String): ComponentSchema? = ALL[tag]
}

/**
 * Identity of each row of a sortable <list>, in document order.
 * A row's own `value` attribute is its key; without one the trimmed label is.
 */
fun listOrderKeys(listNode: UiElement): List<String> = listRows(listNode).mapIndexed { index, item ->
    listRowKey(item, index)
}

/** The rows of a list, in document order. */
fun listRows(listNode: UiElement): List<UiElement> = listNode.childElements.filter { it.tag == "list-item" }

/** One row's key: its `value`, else its trimmed label (Web `_rowKey()`). */
fun listRowKey(item: UiElement, index: Int): String =
    item.attrs["value"] ?: textContent(item).ifEmpty { "item-${index + 1}" }

/**
 * The rows of a list in the order the list's value asks for — port of the Web
 * renderer's `_applyListOrder()`: a bound value of comma-separated row keys puts
 * the rows in that order (restored from Storage, written by `UI.set`…).
 *
 * The value is only applied when it names every row exactly once; anything else
 * (unknown key, missing row, duplicated key) keeps the document order, so a stale
 * value can never lose a row.
 */
fun orderedListItems(listNode: UiElement): List<UiElement> {
    val rows = listRows(listNode)
    val value = listNode.value as? String ?: return rows
    val keys = value.split(',').map { it.trim() }.filter { it.isNotEmpty() }
    if (keys.isEmpty() || keys.size != rows.size) return rows
    val byKey = LinkedHashMap<String, UiElement>()
    rows.forEachIndexed { index, row -> byKey[listRowKey(row, index)] = row }
    val ordered = ArrayList<UiElement>(rows.size)
    for (key in keys) {
        val row = byKey.remove(key) ?: return rows
        ordered.add(row)
    }
    return if (byKey.isEmpty()) ordered else rows
}

/** The value of a sortable list whose rows are [items]: the row keys, comma separated. */
fun listOrderValue(items: List<UiElement>): String = items.mapIndexed { index, item -> listRowKey(item, index) }.joinToString(",")

/** Key order after moving the row at [from] to [to] (Web `insertBefore`). */
fun movedKeys(keys: List<String>, from: Int, to: Int): List<String> {
    if (from == to || from !in keys.indices || to !in keys.indices) return keys
    val next = keys.toMutableList()
    val key = next.removeAt(from)
    next.add(to, key)
    return next
}

/**
 * Where a dragged row lands: start from row [index], walk the rows under the
 * finger's travel [offset] (positive = down) and stop on the row whose middle the
 * row has passed. Row heights come from the laid-out list, so rows may differ.
 */
fun dragTargetIndex(index: Int, offset: Float, heights: List<Float>): Int {
    if (heights.isEmpty() || index !in heights.indices) return index
    var target = index
    var rest = offset
    if (offset > 0f) {
        while (target < heights.lastIndex) {
            val step = (heights[target] + heights[target + 1]) / 2f
            if (rest < step) break
            rest -= step
            target += 1
        }
    } else if (offset < 0f) {
        while (target > 0) {
            val step = (heights[target] + heights[target - 1]) / 2f
            if (-rest < step) break
            rest += step
            target -= 1
        }
    }
    return target
}
