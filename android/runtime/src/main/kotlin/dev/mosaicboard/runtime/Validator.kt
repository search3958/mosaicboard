package dev.mosaicboard.runtime

/**
 * Validates the UI tree against the component and attribute set.
 *
 * Unknown components/attributes are hard errors: the language stays small on
 * purpose and unhandled markup must never be silently ignored. There is no
 * `radius` attribute on any component — every corner and tone comes from the
 * platform design system — and a typo like `raduis` fails here.
 *
 * The same rules apply to dynamic fragments added through the DOM API.
 */
object Validator {

    private val IDENTIFIER = Regex("^[A-Za-z_][A-Za-z0-9_-]*$")
    private val HANDLER_NAME = Regex("^[A-Za-z_][A-Za-z0-9_]*$")
    private val DIMENSION = Regex("^\\d+(\\.\\d+)?$")
    private val NUMBER = Regex("^-?\\d+(\\.\\d+)?$")
    private val POSITIVE_INTEGER = Regex("^[1-9]\\d*$")
    private val BOOLEAN = Regex("^(true|false)$")
    private val SCREEN_NAME = Regex("^[A-Za-z_][A-Za-z0-9_-]*$")
    private val HEX_COLOR = Regex("^#(?:[0-9a-fA-F]{3}|[0-9a-fA-F]{6})$")

    private val DIMENSION_ATTRS = setOf("width", "height", "padding", "spacing", "size")
    private val NUMERIC_ATTRS = setOf("min", "max", "value", "step")
    private val BOOLEAN_ATTRS = setOf("checked", "selected", "indeterminate", "open", "sortable", "disabled")
    private val COLOR_ATTRS = setOf("primary")
    private val BACK_MODES = setOf("auto", "true", "false")
    private val BUTTON_VARIANTS = setOf("filled", "tonal", "outlined", "text", "elevated")
    private val PROGRESS_VARIANTS = setOf("circular", "linear")
    private val BUTTON_SIZES = setOf("xs", "s", "m", "l", "xl")
    private val TRANSITIONS = setOf("smooth", "fullscreen", "instant")
    private val CARET_MODES = setOf("native", "smooth")
    private val BUBBLE_SIDES = setOf("sent", "received")

    private class Context(val file: String) {
        val seenIds = LinkedHashMap<String, UiElement>()
        var counter = 0
    }

    private fun attrError(
        code: String,
        message: String,
        node: UiElement,
        attrName: String,
    ): MosaicException {
        val loc = node.attrLocations[attrName] ?: node.location
        return MosaicException(
            code,
            message,
            file = loc.file,
            line = loc.line,
            column = loc.column,
            element = elementLabel(node),
            attribute = attrName,
        )
    }

    private fun invalidAttr(node: UiElement, attrName: String, message: String): MosaicException =
        attrError(ErrorCodes.UI_INVALID_ATTRIBUTE_VALUE, message, node, attrName)

    // --- attribute values ---------------------------------------------------------------

    private fun validateAttributeValue(node: UiElement, schema: ComponentSchema, name: String, value: String) {
        if (!schema.attrs.contains(name)) {
            throw attrError(
                ErrorCodes.UI_UNKNOWN_ATTRIBUTE,
                "Unknown attribute '$name' on <${node.tag}>",
                node,
                name,
            )
        }
        when {
            name == "id" || name == "bind" -> {
                if (!IDENTIFIER.matches(value)) {
                    throw invalidAttr(
                        node, name,
                        "Attribute '$name' on <${node.tag}> must be an identifier (letters, digits, '_' or '-'), got \"$value\"",
                    )
                }
            }
            name == "on-click" || name == "on-change" -> {
                if (!HANDLER_NAME.matches(value)) {
                    throw invalidAttr(
                        node, name,
                        "Attribute '$name' on <${node.tag}> must be a Wren method name, got \"$value\"",
                    )
                }
            }
            name == "size" && node.tag == "button" -> {
                if (!BUTTON_SIZES.contains(value)) {
                    throw invalidAttr(
                        node, name,
                        "Attribute 'size' on <button> must be \"xs\", \"s\", \"m\", \"l\" or \"xl\", got \"$value\"",
                    )
                }
            }
            DIMENSION_ATTRS.contains(name) -> {
                if (!DIMENSION.matches(value)) {
                    throw invalidAttr(
                        node, name,
                        "Attribute '$name' on <${node.tag}> must be a non-negative number, got \"$value\"",
                    )
                }
            }
            NUMERIC_ATTRS.contains(name) && (node.tag == "slider" || node.tag == "progress") -> {
                if (!NUMBER.matches(value)) {
                    throw invalidAttr(
                        node, name,
                        "Attribute '$name' on <${node.tag}> must be a number, got \"$value\"",
                    )
                }
            }
            name == "columns" || name == "rows" -> {
                if (!POSITIVE_INTEGER.matches(value)) {
                    throw invalidAttr(
                        node, name,
                        "Attribute '$name' on <${node.tag}> must be a positive integer, got \"$value\"",
                    )
                }
            }
            BOOLEAN_ATTRS.contains(name) -> {
                if (!BOOLEAN.matches(value)) {
                    throw invalidAttr(
                        node, name,
                        "Attribute '$name' on <${node.tag}> must be \"true\" or \"false\", got \"$value\"",
                    )
                }
            }
            COLOR_ATTRS.contains(name) -> {
                if (!HEX_COLOR.matches(value)) {
                    throw invalidAttr(
                        node, name,
                        "Attribute '$name' on <${node.tag}> must be a hex colour (#RGB or #RRGGBB), got \"$value\"",
                    )
                }
            }
            name == "back" -> {
                if (!BACK_MODES.contains(value)) {
                    throw invalidAttr(
                        node, name,
                        "Attribute 'back' on <${node.tag}> must be \"auto\", \"true\" or \"false\", got \"$value\"",
                    )
                }
            }
            name == "variant" && node.tag == "progress" -> {
                if (!PROGRESS_VARIANTS.contains(value)) {
                    throw invalidAttr(
                        node, name,
                        "Attribute 'variant' on <progress> must be \"circular\" or \"linear\", got \"$value\"",
                    )
                }
            }
            name == "variant" -> {
                if (!BUTTON_VARIANTS.contains(value)) {
                    throw invalidAttr(
                        node, name,
                        "Attribute 'variant' on <${node.tag}> must be \"filled\", \"tonal\", \"outlined\", \"text\" or \"elevated\", got \"$value\"",
                    )
                }
            }
            name == "transition" -> {
                if (!TRANSITIONS.contains(value)) {
                    throw invalidAttr(
                        node, name,
                        "Attribute 'transition' on <${node.tag}> must be \"smooth\", \"fullscreen\" or \"instant\", got \"$value\"",
                    )
                }
            }
            name == "caret" -> {
                if (!CARET_MODES.contains(value)) {
                    throw invalidAttr(
                        node, name,
                        "Attribute 'caret' on <${node.tag}> must be \"native\" or \"smooth\", got \"$value\"",
                    )
                }
            }
            name == "side" -> {
                if (!BUBBLE_SIDES.contains(value)) {
                    throw invalidAttr(
                        node, name,
                        "Attribute 'side' on <${node.tag}> must be \"sent\" or \"received\", got \"$value\"",
                    )
                }
            }
            name == "name" && node.tag == "icon" -> {
                if (!Icons.isIconName(value)) {
                    throw invalidAttr(
                        node, name,
                        "Attribute 'name' on <icon> must be one of the ${Icons.NAMES.size} bundled 0f8 symbols, got \"$value\"",
                    )
                }
            }
            name == "icon" || name == "icon-end" -> {
                if (!Icons.isIconName(value)) {
                    throw invalidAttr(
                        node, name,
                        "Attribute '$name' on <${node.tag}> must name a bundled 0f8 symbol, got \"$value\"",
                    )
                }
            }
            name == "to" -> {
                if (!SCREEN_NAME.matches(value)) {
                    throw invalidAttr(
                        node, name,
                        "Attribute 'to' on <${node.tag}> must be a screen name, got \"$value\"",
                    )
                }
            }
            name == "toggle" || name == "panel" -> {
                if (!IDENTIFIER.matches(value)) {
                    throw invalidAttr(
                        node, name,
                        "Attribute '$name' on <${node.tag}> must be an element id, got \"$value\"",
                    )
                }
            }
            name == "title" || name == "label" || name == "author" ||
                (name == "value" && node.tag == "list-item") -> {
                if (value.trim().isEmpty()) {
                    throw invalidAttr(node, name, "Attribute '$name' on <${node.tag}> must not be empty")
                }
            }
            name == "src" || name == "screen" -> {
                if (value.trim().isEmpty()) {
                    throw invalidAttr(node, name, "Attribute '$name' on <${node.tag}> must not be empty")
                }
            }
        }
    }

    private fun validateChildValueUniqueness(node: UiElement, children: List<UiNode> = node.children) {
        val childTag = Components.VALUE_LIST_PARENTS[node.tag] ?: return
        val seen = LinkedHashMap<String, Int>()
        for (child in children) {
            if (child !is UiElement || child.tag != childTag) continue
            val value = child.attrs["value"] ?: continue
            if (seen.containsKey(value)) {
                throw invalidAttr(
                    child,
                    "value",
                    "Duplicate value \"$value\" in <${node.tag}>: already used at line ${seen[value]}",
                )
            }
            seen[value] = child.location.line
        }
    }

    private fun validateCrossAttributes(node: UiElement, children: List<UiNode> = node.children) {
        if (node.tag == "slider") {
            val min = node.attrs["min"]?.toDoubleOrNull() ?: 0.0
            val max = node.attrs["max"]?.toDoubleOrNull() ?: 100.0
            if (min >= max) {
                throw invalidAttr(
                    node,
                    if (node.attrs.containsKey("max")) "max" else "min",
                    "Attribute 'max' on <slider> must be greater than 'min' (${numberToString(min)})",
                )
            }
            val step = node.attrs["step"]?.toDoubleOrNull()
            if (step != null && step <= 0) {
                throw invalidAttr(node, "step", "Attribute 'step' on <slider> must be greater than 0")
            }
        }
        if (node.tag == "progress") {
            val max = node.attrs["max"]?.toDoubleOrNull()
            if (max != null && max <= 0) {
                throw invalidAttr(node, "max", "Attribute 'max' on <progress> must be greater than 0")
            }
        }
        validateChildValueUniqueness(node, children)
    }

    private fun validateRequiredAttributes(node: UiElement, schema: ComponentSchema) {
        for (required in schema.required) {
            if (!node.attrs.containsKey(required)) {
                throw attrError(
                    ErrorCodes.UI_MISSING_ATTRIBUTE,
                    "Component <${node.tag}> requires attribute '$required'",
                    node,
                    required,
                )
            }
        }
    }

    private fun orphanParentError(node: UiElement, parentTag: String?): MosaicException? {
        val requiredParent = Components.REQUIRED_PARENT[node.tag] ?: return null
        if (parentTag != requiredParent) {
            return MosaicException(
                ErrorCodes.UI_INVALID_CHILD,
                "Component <${node.tag}> can only be used inside <$requiredParent>",
                file = node.location.file,
                line = node.location.line,
                column = node.location.column,
                element = elementLabel(node),
            )
        }
        return null
    }

    private fun childrenOnlyLabel(schema: ComponentSchema) =
        schema.childrenOnly!!.joinToString(" / ") { "<$it>" }

    private fun visitNode(
        ctx: Context,
        node: UiElement,
        depth: Int,
        parentNode: UiElement?,
        topParentTag: String?,
        fragmentMode: Boolean,
    ) {
        node.parent = parentNode
        if (node.uid.isEmpty()) node.uid = "e${++ctx.counter}"
        val schema = Components.get(node.tag) ?: throw MosaicException(
            ErrorCodes.UI_UNKNOWN_COMPONENT,
            "Unknown component <${node.tag}>",
            file = node.location.file,
            line = node.location.line,
            column = node.location.column,
            element = elementLabel(node),
        )

        if (schema.rootOnly) {
            if (depth > 0 || fragmentMode) {
                throw MosaicException(
                    ErrorCodes.UI_INVALID_CHILD,
                    "Component <${node.tag}> can only be used as the root element",
                    file = node.location.file,
                    line = node.location.line,
                    column = node.location.column,
                    element = elementLabel(node),
                )
            }
        }

        val parentTag = parentNode?.tag ?: topParentTag
        orphanParentError(node, parentTag)?.let { throw it }

        for ((name, value) in node.attrs) validateAttributeValue(node, schema, name, value)
        validateCrossAttributes(node)
        validateRequiredAttributes(node, schema)

        for (child in node.children) {
            val childLoc = child.location
            if (child is UiText) {
                if (!schema.allowsText) {
                    val raw = child.value
                    val preview = if (raw.length > 24) "${raw.substring(0, 24)}…" else raw
                    throw MosaicException(
                        ErrorCodes.UI_INVALID_CHILD,
                        "Component <${node.tag}> cannot contain text directly: \"$preview\"",
                        file = childLoc.file,
                        line = childLoc.line,
                        column = childLoc.column,
                        element = elementLabel(node),
                    )
                }
            } else if (child is UiElement) {
                if (schema.kind == "leaf") {
                    throw MosaicException(
                        ErrorCodes.UI_INVALID_CHILD,
                        "Component <${node.tag}> cannot contain child elements (<${child.tag}>)",
                        file = childLoc.file,
                        line = childLoc.line,
                        column = childLoc.column,
                        element = elementLabel(node),
                    )
                }
                if (schema.childrenOnly != null && !schema.childrenOnly.contains(child.tag)) {
                    throw MosaicException(
                        ErrorCodes.UI_INVALID_CHILD,
                        "Component <${node.tag}> only accepts ${childrenOnlyLabel(schema)} children, found <${child.tag}>",
                        file = childLoc.file,
                        line = childLoc.line,
                        column = childLoc.column,
                        element = elementLabel(node),
                    )
                }
                visitNode(ctx, child, depth + 1, node, topParentTag, false)
            }
        }

        if (schema.childrenOnly != null && node.childElements.isEmpty()) {
            throw MosaicException(
                ErrorCodes.UI_INVALID_CHILD,
                "Component <${node.tag}> requires at least one ${childrenOnlyLabel(schema)} child",
                file = node.location.file,
                line = node.location.line,
                column = node.location.column,
                element = elementLabel(node),
            )
        }

        if (node.uid.isEmpty()) node.uid = "e${++ctx.counter}"
        node.id = node.attrs["id"]
        node.bind = node.attrs["bind"]
        node.handler = node.attrs["on-click"]
        node.changeHandler = node.attrs["on-change"]
        node.to = node.attrs["to"]
        node.toggle = node.attrs["toggle"]
        node.visible = !COLLAPSIBLE.contains(node.tag) || node.attrs["open"] == "true"
        node.transition = node.attrs["transition"]
        node.selected = node.attrs["selected"] == "true"
        node.disabled = node.attrs["disabled"] == "true"
        node.value = ""
        node.kind = schema.kind

        val id = node.id
        if (id != null) {
            val existing = ctx.seenIds[id]
            if (existing != null) {
                val loc = node.attrLocations["id"] ?: node.location
                val prevLoc = existing.attrLocations["id"] ?: existing.location
                throw MosaicException(
                    ErrorCodes.UI_DUPLICATE_ID,
                    "Duplicate id '$id': already used by <${existing.tag}> at line ${prevLoc.line}, column ${prevLoc.column}",
                    file = loc.file,
                    line = loc.line,
                    column = loc.column,
                    element = elementLabel(node),
                    attribute = "id",
                )
            }
            ctx.seenIds[id] = node
        }
    }

    /** Validates a parsed UI tree and annotates nodes with runtime fields. */
    fun validateUiTree(root: UiElement, file: String = "<ui>"): UiElement {
        if (root.tag != "window") {
            throw MosaicException(
                ErrorCodes.UI_INVALID_ROOT,
                "Root component must be <window>, found <${root.tag}>",
                file = root.location.file.ifEmpty { file },
                line = root.location.line,
                column = root.location.column,
                element = elementLabel(root),
            )
        }
        val ctx = Context(file)
        visitNode(ctx, root, 0, null, null, false)
        return root
    }

    /**
     * Validates one dynamically parsed element. `allowOrphans` lets DOM.create
     * build a detached node whose parent is checked again when it is inserted.
     */
    fun validateUiFragment(
        root: UiElement,
        file: String = "<fragment>",
        parentTag: String? = null,
        allowOrphans: Boolean = false,
    ): UiElement {
        if (root.tag == "window") {
            throw MosaicException(
                ErrorCodes.UI_INVALID_CHILD,
                "Component <window> can only be used as the root element",
                file = root.location.file.ifEmpty { file },
                line = root.location.line,
                column = root.location.column,
                element = elementLabel(root),
            )
        }
        val ctx = Context(file)
        if (allowOrphans) {
            visitNode(ctx, root, 0, null, Components.REQUIRED_PARENT[root.tag], true)
        } else {
            visitNode(ctx, root, 0, null, parentTag, true)
        }
        return root
    }

    /** Checks whether `child` may be added to `parentNode`. */
    fun validateInsertion(parentNode: UiElement, child: UiNode, file: String = "<fragment>") {
        val schema = Components.get(parentNode.tag)
            ?: throw MosaicException(ErrorCodes.UI_UNKNOWN_COMPONENT, "Unknown component <${parentNode.tag}>", file = file)
        if (child is UiText) {
            if (!schema.allowsText) {
                val raw = child.value
                val preview = if (raw.length > 24) "${raw.substring(0, 24)}…" else raw
                throw MosaicException(
                    ErrorCodes.UI_INVALID_CHILD,
                    "Component <${parentNode.tag}> cannot contain text directly: \"$preview\"",
                    file = child.location.file,
                    line = child.location.line,
                    column = child.location.column,
                    element = elementLabel(parentNode),
                )
            }
            return
        }
        child as UiElement
        if (child.tag == "window") {
            throw MosaicException(
                ErrorCodes.UI_INVALID_CHILD,
                "Component <window> can only be used as the root element",
                file = file,
                element = elementLabel(child),
            )
        }
        if (schema.kind == "leaf") {
            throw MosaicException(
                ErrorCodes.UI_INVALID_CHILD,
                "Component <${parentNode.tag}> cannot contain child elements (<${child.tag}>)",
                file = file,
                element = elementLabel(parentNode),
            )
        }
        if (schema.childrenOnly != null && !schema.childrenOnly.contains(child.tag)) {
            throw MosaicException(
                ErrorCodes.UI_INVALID_CHILD,
                "Component <${parentNode.tag}> only accepts ${childrenOnlyLabel(schema)} children, found <${child.tag}>",
                file = file,
                element = elementLabel(parentNode),
            )
        }
        val orphan = orphanParentError(child, parentNode.tag)
        if (orphan != null) {
            if (orphan.file == null) orphan.file = file
            throw orphan
        }
    }

    /** Re-validates parent-level constraints after children were added/removed. */
    fun validateParentChildren(parentNode: UiElement, children: List<UiNode> = parentNode.children, file: String = "<fragment>") {
        val schema = Components.get(parentNode.tag)
            ?: throw MosaicException(ErrorCodes.UI_UNKNOWN_COMPONENT, "Unknown component <${parentNode.tag}>", file = file)
        if (schema.childrenOnly != null && children.none { it is UiElement }) {
            throw MosaicException(
                ErrorCodes.UI_INVALID_CHILD,
                "Component <${parentNode.tag}> requires at least one ${childrenOnlyLabel(schema)} child",
                file = parentNode.location.file.ifEmpty { file },
                line = parentNode.location.line,
                column = parentNode.location.column,
                element = elementLabel(parentNode),
            )
        }
        validateChildValueUniqueness(parentNode, children)
    }

    /** Validates a DOM.setAttr change against the component rules. */
    fun validateAttrChange(node: UiElement, name: String, value: String, file: String = "<dom>") {
        val schema = Components.get(node.tag)
            ?: throw MosaicException(ErrorCodes.UI_UNKNOWN_COMPONENT, "Unknown component <${node.tag}>", file = file)
        validateAttributeValue(node, schema, name, value)
        val candidate = copyWithAttrs(node, node.attrs + (name to value))
        validateCrossAttributes(candidate, node.children)
        validateRequiredAttributes(candidate, schema)
    }

    /** Validates a DOM.removeAttr change. */
    fun validateAttrRemoval(node: UiElement, name: String, file: String = "<dom>") {
        val schema = Components.get(node.tag)
            ?: throw MosaicException(ErrorCodes.UI_UNKNOWN_COMPONENT, "Unknown component <${node.tag}>", file = file)
        if (!schema.attrs.contains(name)) {
            throw attrError(ErrorCodes.UI_UNKNOWN_ATTRIBUTE, "Unknown attribute '$name' on <${node.tag}>", node, name)
        }
        val attrs = LinkedHashMap(node.attrs)
        attrs.remove(name)
        val candidate = copyWithAttrs(node, attrs)
        validateCrossAttributes(candidate, node.children)
        validateRequiredAttributes(candidate, schema)
    }

    private fun copyWithAttrs(node: UiElement, attrs: Map<String, String>): UiElement {
        val copy = UiElement(node.tag, LinkedHashMap(attrs), LinkedHashMap(node.attrLocations), ArrayList(node.children), node.location)
        copy.attrLocations.putAll(node.attrLocations)
        return copy
    }
}
