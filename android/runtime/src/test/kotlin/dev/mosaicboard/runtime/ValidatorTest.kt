package dev.mosaicboard.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ValidatorTest {

    private fun parse(ui: String): UiElement = Validator.validateUiTree(UiParser.parse(ui, "app/main.ui"), "app/main.ui")

    private fun expectError(code: String, ui: String, fragment: String? = null): MosaicException {
        return try {
            parse(ui)
            fail("expected $code")
            error("unreachable")
        } catch (err: MosaicException) {
            assertEquals(code, err.code)
            if (fragment != null) assertTrue("message should mention $fragment: ${err.message}", err.message.contains(fragment))
            err
        }
    }

    @Test
    fun acceptsAValidDocumentAndAnnotatesRuntimeFields() {
        val root = parse(
            """
            <window title="Counter">
              <column padding="4" spacing="8">
                <text id="count" bind="count" size="20">0</text>
                <button id="plus" on-click="increment">+</button>
                <checkbox id="flag" bind="flag" checked="true">Flag</checkbox>
              </column>
            </window>
            """.trimIndent(),
        )
        val column = root.childElements.single()
        val text = column.childElements[0]
        assertEquals("count", text.id)
        assertEquals("count", text.bind)
        assertEquals("leaf", text.kind)
        assertTrue(text.uid.startsWith("e"))
        val checkbox = column.childElements[2]
        assertTrue(checkbox.attrs["checked"] == "true")
    }

    @Test
    fun radiusIsNotPartOfTheLanguage() {
        // Corners come from the platform design system: no component accepts a
        // radius attribute, so a typo like `raduis` fails the build too.
        expectError(ErrorCodes.UI_UNKNOWN_ATTRIBUTE, """<window><button radius="12">x</button></window>""", "radius")
        expectError(ErrorCodes.UI_UNKNOWN_ATTRIBUTE, """<window><button raduis="12">x</button></window>""", "raduis")
        expectError(ErrorCodes.UI_UNKNOWN_ATTRIBUTE, """<window><card radius="8"></card></window>""")
    }

    @Test
    fun unknownComponentsAndAttributesFail() {
        expectError(ErrorCodes.UI_UNKNOWN_COMPONENT, "<window><sparkle/></window>", "sparkle")
        expectError(ErrorCodes.UI_UNKNOWN_ATTRIBUTE, "<window><text color=\"red\">x</text></window>", "color")
    }

    @Test
    fun validatesAttributeValueShapes() {
        expectError(ErrorCodes.UI_INVALID_ATTRIBUTE_VALUE, "<window><button size=\"huge\">x</button></window>")
        expectError(ErrorCodes.UI_INVALID_ATTRIBUTE_VALUE, "<window><column padding=\"-4\"></column></window>")
        expectError(ErrorCodes.UI_INVALID_ATTRIBUTE_VALUE, "<window><button variant=\"ghost\">x</button></window>")
        expectError(ErrorCodes.UI_INVALID_ATTRIBUTE_VALUE, "<window><icon name=\"nope\"/></window>", "bundled 0f8 symbols")
        expectError(ErrorCodes.UI_INVALID_ATTRIBUTE_VALUE, "<window><text id=\"1bad\">x</text></window>")
        expectError(ErrorCodes.UI_INVALID_CHILD, "<window><window title=\"x\"></window></window>")
    }

    @Test
    fun sliderAndProgressCrossAttributeRules() {
        expectError(ErrorCodes.UI_INVALID_ATTRIBUTE_VALUE, "<window><slider min=\"10\" max=\"5\"/></window>", "greater than 'min'")
        expectError(ErrorCodes.UI_INVALID_ATTRIBUTE_VALUE, "<window><slider step=\"0\"/></window>", "greater than 0")
        expectError(ErrorCodes.UI_INVALID_ATTRIBUTE_VALUE, "<window><progress max=\"0\"/></window>")
    }

    @Test
    fun parentChildRulesAreEnforced() {
        expectError(ErrorCodes.UI_INVALID_CHILD, "<window><list-item value=\"a\">x</list-item></window>", "inside <list>")
        expectError(ErrorCodes.UI_INVALID_CHILD, "<window><tabs><option value=\"a\">x</option></tabs></window>", "only accepts <tab>")
        expectError(ErrorCodes.UI_INVALID_CHILD, "<window><list></list></window>", "at least one")
        expectError(ErrorCodes.UI_INVALID_CHILD, "<window><text>a<text>b</text></text></window>", "cannot contain child elements")
        expectError(ErrorCodes.UI_INVALID_CHILD, "<window><column>stray text</column></window>", "cannot contain text")
    }

    @Test
    fun duplicateIdsAndValuesAreRejected() {
        expectError(ErrorCodes.UI_DUPLICATE_ID, "<window><text id=\"a\">1</text><text id=\"a\">2</text></window>", "Duplicate id 'a'")
        expectError(
            ErrorCodes.UI_INVALID_ATTRIBUTE_VALUE,
            "<window><select><option value=\"x\">1</option><option value=\"x\">2</option></select></window>",
            "Duplicate value",
        )
    }

    @Test
    fun rootMustBeWindow() {
        expectError(ErrorCodes.UI_INVALID_ROOT, "<column></column>", "Root component must be <window>")
    }

    @Test
    fun fragmentsFollowDocumentRules() {
        val node = UiParser.parseFragment("<text id=\"n\">hi</text>").single() as UiElement
        Validator.validateUiFragment(node, "<dom>", "column", allowOrphans = false)
        try {
            // A leaf with no required parent is a valid detached fragment.
            Validator.validateUiFragment(UiParser.parseFragment("<text>x</text>").single() as UiElement, parentTag = null)
        } catch (err: MosaicException) {
            fail("text has no required parent: " + err.describe())
        }
        try {
            Validator.validateInsertion(parse("<window><list><list-item value=\"a\">a</list-item></list></window>").childElements.single(), node)
            fail("expected an insertion error")
        } catch (err: MosaicException) {
            assertEquals(ErrorCodes.UI_INVALID_CHILD, err.code)
        }
    }

    @Test
    fun attributeChangesAreValidatedWithTheDocumentRules() {
        val root = parse("<window><button id=\"b\" variant=\"filled\">x</button></window>")
        val button = root.childElements.single()
        Validator.validateAttrChange(button, "variant", "tonal")
        try {
            Validator.validateAttrChange(button, "radius", "8")
            fail("expected unknown attribute")
        } catch (err: MosaicException) {
            assertEquals(ErrorCodes.UI_UNKNOWN_ATTRIBUTE, err.code)
        }
    }

    @Test
    fun listOrderKeysUseValueThenLabel() {
        val root = parse(
            "<window><list><list-item value=\"a\">A</list-item><list-item>Bravo</list-item></list></window>",
        )
        assertEquals(listOf("a", "Bravo"), listOrderKeys(root.childElements.single()))
    }
}
