package dev.mosaicboard.runtime

/**
 * Hand-written parser for the mosaicboard UI markup language.
 *
 * Grammar (informal):
 *   document  := comment* element comment*
 *   element   := '<' name attribute* ('/>' | '>' content* '</' name '>')
 *   attribute := name '=' ('"' value '"' | "'" value "'")
 *   content   := element | comment | text
 *
 * Renderers never read .ui files: they render the tree this parser produces.
 */
object UiParser {

    private val NAMED_ENTITIES = mapOf(
        "amp" to "&",
        "lt" to "<",
        "gt" to ">",
        "quot" to "\"",
        "apos" to "'",
    )

    private val ENTITY = Regex("&(#x[0-9a-fA-F]+|#[0-9]+|[A-Za-z]+);")

    fun decodeEntities(text: String): String = ENTITY.replace(text) { match ->
        val body = match.groupValues[1]
        if (body.startsWith("#")) {
            val code = if (body.length > 1 && (body[1] == 'x' || body[1] == 'X')) {
                body.substring(2).toIntOrNull(16)
            } else {
                body.substring(1).toIntOrNull(10)
            }
            if (code != null && code in 0..0x10FFFF) {
                try {
                    String(Character.toChars(code))
                } catch (_: IllegalArgumentException) {
                    match.value
                }
            } else {
                match.value
            }
        } else {
            NAMED_ENTITIES[body] ?: match.value
        }
    }

    /** Parses a .ui document into a UI tree. */
    fun parse(source: String, file: String = "<ui>"): UiElement = Cursor(source, file).parseDocument()

    /** Parses a fragment of sibling elements/text nodes (used by the DOM API). */
    fun parseFragment(source: String, file: String = "<fragment>"): List<UiNode> = Cursor(source, file).parseFragment()

    private class Cursor(source: String, val file: String) {
        // Normalise line endings so line/column numbers match what editors show.
        val src: String = source.replace("\r\n", "\n").replace('\r', '\n')
        var index = 0
        var line = 1
        var column = 1

        fun eof() = index >= src.length
        fun peek(offset: Int = 0): Char? = if (index + offset < src.length) src[index + offset] else null
        fun startsWith(text: String) = src.startsWith(text, index)
        fun loc() = SourceLocation(file, line, column)

        fun advance(): Char {
            val ch = src[index]
            index++
            if (ch == '\n') {
                line++
                column = 1
            } else {
                column++
            }
            return ch
        }

        fun fail(message: String, at: SourceLocation = loc(), element: String? = null, attribute: String? = null): Nothing {
            throw MosaicException(
                ErrorCodes.UI_PARSE_ERROR,
                message,
                file = at.file,
                line = at.line,
                column = at.column,
                element = element,
                attribute = attribute,
            )
        }

        fun skipWhitespace() {
            while (!eof() && peek() in setOf(' ', '\t', '\n', '\r')) advance()
        }

        fun skipComment() {
            val start = loc()
            repeat(4) { advance() }
            while (!eof() && !startsWith("-->")) advance()
            if (eof()) fail("Unterminated comment: expected \"-->\"", start)
            repeat(3) { advance() }
        }

        fun skipWhitespaceAndComments() {
            while (true) {
                skipWhitespace()
                if (startsWith("<!--")) skipComment() else return
            }
        }

        fun readName(kind: String): String? {
            val first = peek() ?: return null
            if (!first.isLetter() || first.code > 127) return null
            val out = StringBuilder()
            out.append(advance())
            while (!eof()) {
                val ch = peek()!!
                if (!(ch.isLetterOrDigit() || ch == '_' || ch == '-') || ch.code > 127) break
                out.append(advance())
            }
            return out.toString()
        }

        fun parseDocument(): UiElement {
            skipWhitespaceAndComments()
            if (eof()) fail("UI document is empty: expected a <window> root element")
            if (peek() == '<' && peek(1) == '/') fail("Unexpected closing tag before any element was opened")
            val root = parseElement()
            skipWhitespaceAndComments()
            if (!eof()) {
                val at = loc()
                if (peek() == '<' && peek(1) != '!') {
                    fail("Multiple root elements are not allowed: unexpected content after <${root.tag}>", at, element = "<${root.tag}>")
                }
                fail("Unexpected content after root element <${root.tag}>", at, element = "<${root.tag}>")
            }
            return root
        }

        fun parseFragment(): List<UiNode> {
            val nodes = ArrayList<UiNode>()
            while (true) {
                skipWhitespaceAndComments()
                if (eof()) break
                if (peek() == '<') {
                    if (peek(1) == '/') fail("Unexpected closing tag in UI fragment")
                    nodes.add(parseElement())
                } else {
                    val textLoc = loc()
                    val raw = StringBuilder()
                    while (!eof() && peek() != '<') raw.append(advance())
                    val value = decodeEntities(raw.toString()).trim()
                    if (value.isNotEmpty()) nodes.add(UiText(value, textLoc))
                }
            }
            return nodes
        }

        fun parseElement(): UiElement {
            val startLoc = loc()
            advance() // '<'

            val nameLoc = loc()
            val tag = readName("tag") ?: run {
                val found = if (eof()) "end of file" else "'${peek()}'"
                fail("Expected a component name after '<', found $found", nameLoc)
            }

            val attrs = LinkedHashMap<String, String>()
            val attrLocations = LinkedHashMap<String, SourceLocation>()
            var selfClosing = false

            while (true) {
                skipWhitespace()
                if (eof()) fail("Unexpected end of file inside start tag <$tag>", startLoc, element = "<$tag>")
                if (peek() == '/') {
                    advance()
                    if (peek() != '>') fail("Expected '>' after '/' in self-closing tag <$tag>", loc(), element = "<$tag>")
                    advance()
                    selfClosing = true
                    break
                }
                if (peek() == '>') {
                    advance()
                    break
                }

                val attrLoc = loc()
                val attrName = readName("attribute") ?: fail(
                    "Unexpected character '${peek()}' in start tag <$tag>",
                    attrLoc,
                    element = "<$tag>",
                )
                skipWhitespace()
                if (peek() != '=') {
                    fail(
                        "Attribute '$attrName' on <$tag> is missing '=' and a value",
                        attrLoc,
                        element = "<$tag>",
                        attribute = attrName,
                    )
                }
                advance() // '='
                skipWhitespace()
                val quote = peek()
                if (quote != '"' && quote != '\'') {
                    fail(
                        "Attribute '$attrName' on <$tag> must have a quoted value",
                        loc(),
                        element = "<$tag>",
                        attribute = attrName,
                    )
                }
                val valueLoc = loc()
                advance()
                val rawValue = StringBuilder()
                while (!eof() && peek() != quote) rawValue.append(advance())
                if (eof()) {
                    fail(
                        "Unterminated value for attribute '$attrName' on <$tag>",
                        valueLoc,
                        element = "<$tag>",
                        attribute = attrName,
                    )
                }
                advance()

                if (attrs.containsKey(attrName)) {
                    fail("Duplicate attribute '$attrName' on <$tag>", attrLoc, element = "<$tag>", attribute = attrName)
                }
                attrs[attrName] = decodeEntities(rawValue.toString())
                attrLocations[attrName] = attrLoc
            }

            val node = UiElement(tag, attrs, attrLocations, ArrayList(), startLoc)
            if (selfClosing) return node

            while (true) {
                if (eof()) fail("Unclosed tag <$tag>: expected </$tag> before end of file", startLoc, element = "<$tag>")
                if (peek() != '<') {
                    val textLoc = loc()
                    val raw = StringBuilder()
                    while (!eof() && peek() != '<') raw.append(advance())
                    val value = decodeEntities(raw.toString()).trim()
                    if (value.isNotEmpty()) node.children.add(UiText(value, textLoc).also { it.parent = node })
                    continue
                }
                if (startsWith("<!--")) {
                    skipComment()
                    continue
                }
                if (peek(1) == '/') {
                    val closeLoc = loc()
                    advance()
                    advance()
                    val closeNameLoc = loc()
                    val closeName = readName("tag")
                        ?: fail("Expected a component name in closing tag </$tag>", closeNameLoc, element = "<$tag>")
                    skipWhitespace()
                    if (peek() != '>') fail("Expected '>' in closing tag </$closeName>", loc(), element = "</$closeName>")
                    advance()
                    if (closeName != tag) {
                        fail(
                            "Mismatched closing tag </$closeName>: expected </$tag> (opened at line ${startLoc.line}, column ${startLoc.column})",
                            closeLoc,
                            element = "</$closeName>",
                        )
                    }
                    return node
                }
                node.children.add(parseElement().also { it.parent = node })
            }
        }
    }
}
