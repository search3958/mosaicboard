package dev.mosaicboard.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ParserTest {

    @Test
    fun parsesElementsAttributesAndText() {
        val root = UiParser.parse(
            """
            <window title="Counter">
              <column padding="4" spacing="8">
                <text id="count" bind="count" size="20">0</text>
                <button id="plus" on-click="increment">+</button>
              </column>
            </window>
            """.trimIndent(),
            "app/main.ui",
        )
        assertEquals("window", root.tag)
        assertEquals("Counter", root.attrs["title"])
        val column = root.childElements.single()
        assertEquals("column", column.tag)
        assertEquals("4", column.attrs["padding"])
        assertEquals(2, column.childElements.size)
        assertEquals("0", textContent(column.childElements[0]))
        assertEquals("+", textContent(column.childElements[1]))
        assertEquals("app/main.ui", root.location.file)
        assertEquals(3, column.childElements[0].location.line)
    }

    @Test
    fun decodesEntitiesAndTrimsText() {
        val root = UiParser.parse("<window title=\"A &amp; B\"><text> 5 &lt; 7 &#65; </text></window>")
        assertEquals("A & B", root.attrs["title"])
        assertEquals("5 < 7 A", textContent(root.childElements.single()))
    }

    @Test
    fun rejectsMismatchedClosingTagWithPosition() {
        try {
            UiParser.parse("<window><column></row></window>")
            fail("expected a parse error")
        } catch (err: MosaicException) {
            assertEquals(ErrorCodes.UI_PARSE_ERROR, err.code)
            assertTrue(err.message.contains("Mismatched closing tag </row>"))
            assertEquals(1, err.line)
        }
    }

    @Test
    fun rejectsDuplicateAttribute() {
        try {
            UiParser.parse("<window><text id=\"a\" id=\"b\">x</text></window>")
            fail("expected a parse error")
        } catch (err: MosaicException) {
            assertEquals(ErrorCodes.UI_PARSE_ERROR, err.code)
            assertTrue(err.message.contains("Duplicate attribute 'id'"))
        }
    }

    @Test
    fun rejectsMultipleRootsAndEmptyDocuments() {
        for (source in listOf("", "<window/><window/>", "<window></window> trailing")) {
            try {
                UiParser.parse(source)
                fail("expected a parse error for: $source")
            } catch (err: MosaicException) {
                assertEquals(ErrorCodes.UI_PARSE_ERROR, err.code)
            }
        }
    }

    @Test
    fun parsesFragmentsForTheDomApi() {
        val nodes = UiParser.parseFragment("<text id=\"a\">A</text><text id=\"b\">B</text>")
        assertEquals(2, nodes.size)
        assertTrue(nodes.all { it is UiElement })
    }

    @Test
    fun commentsAreIgnored() {
        val root = UiParser.parse("<!-- head --><window><!-- inside --><text>x</text></window>")
        assertEquals(1, root.childElements.size)
        assertFalse(root.children.isEmpty())
    }
}
