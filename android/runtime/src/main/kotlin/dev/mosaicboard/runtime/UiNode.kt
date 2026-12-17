package dev.mosaicboard.runtime

/** Source position carried by every parsed node and attribute. */
data class SourceLocation(val file: String, val line: Int, val column: Int)

/** A node of the UI tree: either an element or a run of text. */
sealed class UiNode {
    abstract var parent: UiElement?
    abstract val location: SourceLocation
}

/** Text content inside a component that allows it. */
class UiText(var value: String, override val location: SourceLocation) : UiNode() {
    override var parent: UiElement? = null
}

/**
 * One element of the UI tree. The runtime annotates it with uid, id, bind,
 * handler and the current value, exactly like the web runtime annotates the
 * object it parsed.
 */
class UiElement(
    val tag: String,
    val attrs: MutableMap<String, String>,
    val attrLocations: MutableMap<String, SourceLocation>,
    val children: MutableList<UiNode>,
    override val location: SourceLocation,
) : UiNode() {
    override var parent: UiElement? = null

    var uid: String = ""
    var id: String? = null
    var bind: String? = null
    var handler: String? = null
    var changeHandler: String? = null
    var to: String? = null
    var toggle: String? = null
    var visible: Boolean = true
    var transition: String? = null
    var selected: Boolean = false
    var disabled: Boolean = false
    var value: Any = ""
    var kind: String = "container"
    var embeddedScreen: String? = null
    var embeddedFile: String? = null

    // Localisation bookkeeping: original strings containing @string/ refs.
    var i18nOriginAttrs: MutableMap<String, String>? = null
    var i18nOriginText: MutableList<Pair<UiText, String>>? = null

    val childElements: List<UiElement>
        get() = children.filterIsInstance<UiElement>()

    fun attr(name: String): String? = attrs[name]

    fun attrOr(name: String, fallback: String): String = attrs[name] ?: fallback

    /** Depth-first walk over this element and its descendants. */
    fun walk(visitor: (UiElement) -> Unit) {
        visitor(this)
        for (child in children) {
            if (child is UiElement) child.walk(visitor)
        }
    }
}

/** `<button id="plus">` style label used in error messages. */
fun elementLabel(node: UiElement): String {
    var label = "<${node.tag}"
    val id = node.attrs["id"]
    val click = node.attrs["on-click"]
    val change = node.attrs["on-change"]
    when {
        id != null -> label += " id=\"$id\""
        click != null -> label += " on-click=\"$click\""
        change != null -> label += " on-change=\"$change\""
    }
    return "$label>"
}

/** Concatenated direct text content of a node, trimmed. */
fun textContent(node: UiElement): String {
    val out = StringBuilder()
    for (child in node.children) {
        if (child is UiText) out.append(child.value)
    }
    return out.toString().trim()
}

/** Concatenated text of a node and all of its descendants, trimmed. */
fun subtreeText(node: UiElement): String {
    val out = StringBuilder()
    fun visit(current: UiElement) {
        for (child in current.children) {
            when (child) {
                is UiText -> out.append(child.value)
                is UiElement -> visit(child)
            }
        }
    }
    visit(node)
    return out.toString().trim()
}

fun walkElements(root: UiElement, visitor: (UiElement) -> Unit) = root.walk(visitor)

/** Replaces the text children of a leaf with a single text node. */
fun UiElement.setTextContent(value: String) {
    children.removeAll { it is UiText }
    children.add(UiText(value, location))
}

fun UiElement.detach() {
    val owner = parent ?: return
    owner.children.removeAll { it === this }
    parent = null
}

fun UiElement.appendChild(node: UiNode) {
    node.parent = this
    children.add(node)
}
