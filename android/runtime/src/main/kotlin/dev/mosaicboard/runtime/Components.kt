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
fun listOrderKeys(listNode: UiElement): List<String> = listNode.childElements
    .filter { it.tag == "list-item" }
    .mapIndexed { index, item -> item.attrs["value"] ?: textContent(item).ifEmpty { "item-${index + 1}" } }
