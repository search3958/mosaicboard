package dev.mosaicboard.runtime

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs

/**
 * The Android renderer's numbers against the stylesheet they were measured from.
 *
 * The brief for the Android build is "look like the Web build", so a design token is
 * only correct while `web/style.css` says the same thing. These tests read the CSS
 * (and the two JS modules whose timings are not in the CSS) straight from the
 * repository and compare them with [MosaicDesign], [MosaicShapes] and
 * [MosaicMotion]: a change on one side that is not mirrored on the other fails here
 * instead of showing up as a drift between the two renderers.
 */
class DesignParityTest {

    private val css: String by lazy { readRepoFile("web/style.css").readText() }
    private val caretJs: String by lazy { readRepoFile("renderer/web/caret.js").readText() }
    private val rendererJs: String by lazy { readRepoFile("renderer/web/web-renderer.js").readText() }

    private fun readRepoFile(relative: String): File {
        var dir: File? = File(System.getProperty("user.dir")).absoluteFile
        while (dir != null) {
            val candidate = File(dir, relative)
            if (candidate.isFile) return candidate
            dir = dir.parentFile
        }
        throw AssertionError("cannot find $relative above ${System.getProperty("user.dir")}")
    }

    /**
     * Every declaration block a selector has, without CSS comments.
     *
     * A property may live in a combined rule (`.mb-input,\n.mb-textarea`), in the
     * single-purpose rule further down, or in a reduced-motion override, so the
     * lookups below search all of them instead of guessing which one is "the" rule.
     */
    private fun blocks(selector: String): List<String> {
        val cleaned = css.replace(Regex("(?s)/\\*.*?\\*/"), "")
        val pattern = Regex("(?s)(?:^|\\n)\\s*" + Regex.escape(selector) + "\\s*\\{([^}]*)}")
        return pattern.findAll(cleaned).map { it.groupValues[1] }.toList().ifEmpty {
            throw AssertionError("no rule for '$selector' in web/style.css")
        }
    }

    private fun block(selector: String): String = blocks(selector).first()

    /** One declared value, e.g. `prop(".mb-card", "gap")` -> `12px`. */
    private fun prop(selector: String, name: String): String {
        val pattern = Regex("(?:^|;)\\s*" + Regex.escape(name) + "\\s*:\\s*([^;]+);")
        for (block in blocks(selector)) {
            val match = pattern.find(block) ?: continue
            return match.groupValues[1].trim()
        }
        throw AssertionError("no '$name' in '$selector'")
    }

    /** The first length of a declaration, in pixels (`12px` -> 12). */
    private fun px(selector: String, name: String): Float {
        val value = prop(selector, name)
        val match = Regex("(-?\\d+(?:\\.\\d+)?)px").find(value)
            ?: throw AssertionError("'$name: $value' of '$selector' is not a pixel length")
        return match.groupValues[1].toFloat()
    }

    /** The n-th length of a shorthand, e.g. the third of `8px 20px 40px`. */
    private fun pxAt(selector: String, name: String, index: Int): Float {
        val value = prop(selector, name)
        val lengths = Regex("-?\\d+(?:\\.\\d+)?").findAll(value).map { it.value.toFloat() }.toList()
        assertTrue("'$name: $value' of '$selector' has no length #$index", lengths.size > index)
        return lengths[index]
    }

    /** The first duration of a declaration, in milliseconds (`90ms`, `1.1s`). */
    private fun ms(selector: String, name: String): Float {
        val value = prop(selector, name)
        val match = Regex("(\\d+(?:\\.\\d+)?)(ms|s)\\b").find(value)
            ?: throw AssertionError("'$name: $value' of '$selector' is not a duration")
        val amount = match.groupValues[1].toFloat()
        return if (match.groupValues[2] == "s") amount * 1000f else amount
    }

    private fun em(selector: String, name: String): Float {
        val value = prop(selector, name)
        val match = Regex("(-?\\d+(?:\\.\\d+)?)em").find(value)
            ?: throw AssertionError("'$name: $value' of '$selector' is not an em value")
        return match.groupValues[1].toFloat()
    }

    private fun ratio(selector: String, name: String): Float {
        val value = prop(selector, name)
        return value.toFloatOrNull() ?: throw AssertionError("'$name: $value' of '$selector' is not a ratio")
    }

    private fun assertClose(expected: Float, actual: Float, what: String) {
        assertTrue("$what: the Android token is $expected but the CSS says $actual", abs(expected - actual) <= 1e-3f)
    }

    // --- type scale -----------------------------------------------------------------

    @Test
    fun bodyTypeMatchesTheStylesheet() {
        assertClose(MosaicDesign.BODY_SIZE, px("body", "font-size"), "body font-size")
        assertClose(MosaicDesign.BODY_LINE_HEIGHT, ratio("body", "line-height"), "body line-height")
        assertClose(MosaicDesign.BODY_TRACKING, em("body", "letter-spacing"), "body letter-spacing")
    }

    @Test
    fun windowTitleAndBarsMatchTheStylesheet() {
        assertClose(MosaicDesign.TITLE_SIZE, px(".mb-window-title", "font-size"), "window title size")
        assertClose(MosaicDesign.TITLE_TRACKING, em(".mb-window-title", "letter-spacing"), "window title tracking")
        assertClose(MosaicDesign.WINDOW_BAR_MIN, px(".mb-window-bar", "min-height"), "window bar height")
        assertClose(MosaicDesign.WINDOW_BAR_PADDING_V, pxAt(".mb-window-bar", "padding", 0), "window bar padding top")
        assertClose(MosaicDesign.WINDOW_BAR_PADDING_H, pxAt(".mb-window-bar", "padding", 1), "window bar padding left")
        assertClose(MosaicDesign.WINDOW_BACK, px(".mb-window-back", "width"), "back button size")
        assertClose(MosaicDesign.WINDOW_BACK_OFFSET, px(".mb-window-back", "margin-left"), "back button offset")
        assertClose(MosaicDesign.WINDOW_CONTENT_PADDING_TOP, pxAt(".mb-window-content", "padding", 0), "content padding top")
        assertClose(MosaicDesign.WINDOW_CONTENT_PADDING_H, pxAt(".mb-window-content", "padding", 1), "content padding side")
        assertClose(MosaicDesign.WINDOW_CONTENT_PADDING_BOTTOM, pxAt(".mb-window-content", "padding", 2), "content padding bottom")
        assertClose(MosaicDesign.BAR_MEASURE, px(".mb-window-bar", "max-width"), "bar measure")
        assertClose(MosaicDesign.EMBED_BAR_MIN, px(".mb-embed .mb-window-bar", "min-height"), "embedded bar height")
        assertClose(MosaicDesign.EMBED_TITLE_SIZE, px(".mb-embed .mb-window-title", "font-size"), "embedded title size")
    }

    @Test
    fun surfacesMatchTheStylesheet() {
        assertClose(MosaicDesign.CARD_PADDING, px(".mb-card", "padding"), "card padding")
        assertClose(MosaicDesign.CARD_GAP, px(".mb-card", "gap"), "card gap")
        assertClose(MosaicDesign.COLUMN_GAP, px(".mb-column", "gap"), "column gap")
        assertClose(MosaicDesign.ROW_GAP, px(".mb-row", "gap"), "row gap")
        assertClose(MosaicDesign.SCROLL_GAP, px(".mb-scroll", "gap"), "scroll gap")
        assertClose(MosaicDesign.GRID_GAP, px(".mb-grid", "gap"), "grid gap")
        assertClose(MosaicDesign.DIVIDER, px(".mb-divider", "height"), "divider height")
        assertClose(MosaicDesign.DIVIDER_MARGIN, pxAt(".mb-divider", "margin", 0), "divider margin")
    }

    @Test
    fun rowsAndMenusMatchTheStylesheet() {
        assertClose(MosaicDesign.LIST_ROW_MIN, px(".mb-list-item", "min-height"), "list row height")
        assertClose(MosaicDesign.LIST_ROW_PADDING_V, pxAt(".mb-list-item", "padding", 0), "list row padding top")
        assertClose(MosaicDesign.LIST_ROW_PADDING_H, pxAt(".mb-list-item", "padding", 1), "list row padding side")
        assertClose(MosaicDesign.LIST_ROW_GAP, px(".mb-list-item", "gap"), "list row gap")
        assertClose(MosaicDesign.LIST_LABEL_SIZE, px(".mb-list-item-label", "font-size"), "list label size")
        assertClose(MosaicDesign.MENU_MAX_HEIGHT, px(".mb-menu", "max-height"), "menu max height")
        assertClose(MosaicDesign.MENU_ROW_MIN, px(".mb-menu-item", "min-height"), "menu row height")
        assertClose(MosaicDesign.MENU_ROW_PADDING_H, pxAt(".mb-menu-item", "padding", 1), "menu row padding")
        assertClose(MosaicDesign.MENU_SIZE, px(".mb-menu-item", "font-size"), "menu row text size")
        assertClose(MosaicDesign.MENU_TRACKING, em(".mb-menu-item", "letter-spacing"), "menu row tracking")
    }

    @Test
    fun actionsAndFieldsMatchTheStylesheet() {
        assertClose(MosaicDesign.BUTTON_MIN, px(".mb-button", "min-height"), "button height")
        assertClose(MosaicDesign.BUTTON_PADDING_H, pxAt(".mb-button", "padding", 1), "button padding")
        assertClose(MosaicDesign.BUTTON_SIZE, px(".mb-button", "font-size"), "button text size")
        assertClose(MosaicDesign.BUTTON_TRACKING, em(".mb-button", "letter-spacing"), "button tracking")
        assertClose(MosaicDesign.CHIP_MIN, px(".mb-chip", "min-height"), "chip height")
        assertClose(MosaicDesign.CHIP_PADDING_H, pxAt(".mb-chip", "padding", 1), "chip padding")
        assertClose(MosaicDesign.FIELD_MIN, px(".mb-input", "min-height"), "input height")
        assertClose(MosaicDesign.FIELD_PADDING_H, pxAt(".mb-input", "padding", 1), "input padding")
        assertClose(MosaicDesign.TEXTAREA_MIN, px(".mb-textarea", "min-height"), "textarea height")
        assertClose(MosaicDesign.TEXTAREA_PADDING_TOP, pxAt(".mb-textarea", "padding", 0), "textarea padding top")
        assertClose(MosaicDesign.TEXTAREA_PADDING_BOTTOM, pxAt(".mb-textarea", "padding", 2), "textarea padding bottom")
        assertClose(MosaicDesign.SELECT_MIN_WIDTH, px(".mb-select", "min-width"), "select min width")
        assertClose(MosaicDesign.FAB, px(".mb-fab", "width"), "fab width")
        assertClose(MosaicDesign.FAB, px(".mb-fab", "height"), "fab height")
        assertClose(MosaicDesign.FAB_ACTION_MIN, px(".mb-fab-action", "min-height"), "fab action height")
        assertClose(MosaicDesign.FAB_ACTION_PADDING_H, pxAt(".mb-fab-action", "padding", 1), "fab action padding")
        assertClose(MosaicDesign.FOCUS_RING, px(".mb-button:focus-visible", "outline"), "focus ring width")
    }

    @Test
    fun barsAndBubblesMatchTheStylesheet() {
        assertClose(MosaicDesign.TOOLBAR_MIN, px(".mb-toolbar", "min-height"), "toolbar height")
        assertClose(MosaicDesign.TOOLBAR_TITLE_SIZE, px(".mb-toolbar-title", "font-size"), "toolbar title size")
        assertClose(MosaicDesign.TOOLBAR_TITLE_TRACKING, em(".mb-toolbar-title", "letter-spacing"), "toolbar title tracking")
        assertClose(MosaicDesign.TAB_MIN, px(".mb-tab", "min-height"), "tab height")
        assertClose(MosaicDesign.TAB_PADDING_H, pxAt(".mb-tab", "padding", 1), "tab padding")
        assertClose(MosaicDesign.NAV_LABEL_SIZE, px(".mb-bottom-nav-item", "font-size"), "nav label size")
        assertClose(MosaicDesign.NAV_INDICATOR_WIDTH, px(".mb-bottom-nav-indicator", "width"), "nav indicator width")
        assertClose(MosaicDesign.NAV_INDICATOR_HEIGHT, px(".mb-bottom-nav-indicator", "height"), "nav indicator height")
        assertClose(MosaicDesign.ACCORDION_HEADER_MIN, px(".mb-accordion-header", "min-height"), "accordion header height")
        assertClose(MosaicDesign.BADGE_SIZE, px(".mb-badge", "font-size"), "badge size")
        assertClose(MosaicDesign.BADGE_TRACKING, em(".mb-badge", "letter-spacing"), "badge tracking")
        // `max-width: min(78%, 520px)`
        val bubble = prop(".mb-chat-bubble", "max-width")
        assertTrue("chat bubble width rule changed: $bubble", bubble.contains("78%") && bubble.contains("520px"))
    }

    @Test
    fun overlaysMatchTheStylesheet() {
        assertClose(MosaicDesign.DIALOG_MAX, px(".mb-dialog", "max-width"), "dialog max width")
        assertClose(MosaicDesign.DIALOG_MIN, px(".mb-dialog", "min-width"), "dialog min width")
        assertClose(MosaicDesign.DIALOG_PADDING, px(".mb-dialog", "padding"), "dialog padding")
        assertClose(MosaicDesign.DIALOG_TITLE_SIZE, px(".mb-dialog-title", "font-size"), "dialog title size")
        assertClose(MosaicDesign.DIALOG_TITLE_LINE_HEIGHT, ratio(".mb-dialog-title", "line-height"), "dialog title line-height")
        assertClose(MosaicDesign.DIALOG_ACTIONS_GAP, px(".mb-dialog-actions", "gap"), "dialog actions gap")
        assertClose(MosaicDesign.DIALOG_ACTIONS_TOP, px(".mb-dialog-actions", "margin-top"), "dialog actions top")
        assertClose(MosaicDesign.DIALOG_BUTTON_PADDING_H, pxAt(".mb-dialog-button", "padding", 1), "dialog button padding")
        assertClose(MosaicDesign.TOAST_MIN, px(".mb-toast", "min-height"), "toast height")
        assertClose(MosaicDesign.TOAST_TEXT_SIZE, px(".mb-toast-message", "font-size"), "toast text size")
        assertClose(MosaicDesign.TOAST_LINE_HEIGHT, ratio(".mb-toast-message", "line-height"), "toast line-height")
        assertClose(MosaicDesign.SHEET_PADDING_H, pxAt(".mb-sheet-panel", "padding", 1), "sheet padding side")
        assertClose(MosaicDesign.SHEET_PADDING_TOP, pxAt(".mb-sheet-panel", "padding", 0), "sheet padding top")
        assertClose(MosaicDesign.SHEET_PADDING_BOTTOM, pxAt(".mb-sheet-panel", "padding", 2), "sheet padding bottom")
        val sheetMax = Regex("(\\d+)%").find(prop(".mb-sheet-panel", "max-height"))
            ?: throw AssertionError("sheet max-height is not a percentage any more")
        assertClose(MosaicDesign.SHEET_MAX_FRACTION, sheetMax.groupValues[1].toFloat() / 100f, "sheet max height")
        assertClose(MosaicDesign.SHEET_HANDLE_WIDTH, px(".mb-sheet-handle", "width"), "sheet handle width")
        assertClose(MosaicDesign.SHEET_HANDLE_HEIGHT, px(".mb-sheet-handle", "height"), "sheet handle height")
        assertClose(MosaicDesign.SHEET_TITLE_SIZE, px(".mb-sheet-title", "font-size"), "sheet title size")
        assertClose(MosaicDesign.SIDEBAR_MAX, px(".mb-sidebar-panel", "width"), "sidebar width")
        assertClose(MosaicDesign.SPINNER, px(".mb-progress-spinner", "width"), "spinner size")
    }

    @Test
    fun controlsMatchTheStylesheet() {
        assertClose(MosaicDesign.CHECKBOX_BOX, px(".mb-checkbox-box", "width"), "checkbox box")
        assertClose(MosaicDesign.CHECKBOX_BOX, px(".mb-checkbox-box", "height"), "checkbox box height")
        assertClose(MosaicDesign.CHECKBOX_BORDER, px(".mb-checkbox-box", "border"), "checkbox border")
        assertClose(MosaicDesign.CHECKBOX_MARK, px(".mb-checkbox-mark", "width"), "checkbox mark")
        assertClose(MosaicDesign.SWITCH_WIDTH, px(".mb-switch-track", "width"), "switch track width")
        assertClose(MosaicDesign.SWITCH_HEIGHT, px(".mb-switch-track", "height"), "switch track height")
        assertClose(MosaicDesign.SWITCH_PADDING, pxAt(".mb-switch-track", "padding", 0), "switch track padding")
        val shift = Regex("translateX\\((-?\\d+(?:\\.\\d+)?)px\\)").find(prop(".mb-switch-on .mb-switch-handle", "transform"))
            ?.groupValues?.get(1)?.toFloat() ?: throw AssertionError("switch handle no longer translates on")
        assertClose(MosaicDesign.SWITCH_SHIFT, shift, "switch thumb shift")
        // `.mb-checkbox, .mb-switch, .mb-radio { gap: 12px; min-height: 40px }` is one
        // shared rule for all three controls.
        val controlRule = Regex("(?s)\\.mb-checkbox,\\s*\\.mb-switch,\\s*\\.mb-radio\\s*\\{([^}]*)}").find(css)
            ?.groupValues?.get(1) ?: throw AssertionError("the shared checkbox/switch/radio rule is gone")
        assertTrue("control gap changed: $controlRule", controlRule.contains("gap: 12px"))
        assertTrue("control min-height changed: $controlRule", controlRule.contains("min-height: 40px"))
        assertClose(MosaicDesign.CONTROL_GAP, 12f, "control gap")
        assertClose(MosaicDesign.CONTROL_MIN, 40f, "control min height")
        assertClose(MosaicDesign.RADIO_DOT, px(".mb-radio-dot", "width"), "radio dot")
        // `.mb-list-item .mb-symbol` is 1em of the row, which inherits the body 15px.
        assertClose(MosaicDesign.LIST_ICON, MosaicDesign.BODY_SIZE, "list icon size (1em of the row)")
        assertClose(MosaicDesign.DRAG_HANDLE, px(".mb-drag-handle", "font-size"), "drag handle size")
        assertClose(MosaicDesign.DRAG_HANDLE_OFFSET, px(".mb-drag-handle", "margin-right"), "drag handle offset")
        assertClose(MosaicDesign.NAV_ICON, px(".mb-bottom-nav-icon", "width"), "nav icon size")
        assertClose(MosaicDesign.NAV_ICON_TOP, px(".mb-bottom-nav-icon", "margin-top"), "nav icon top")
        assertClose(MosaicDesign.NAV_INDICATOR_TOP, px(".mb-bottom-nav-indicator", "top"), "nav indicator top")
        assertClose(MosaicDesign.NAV_ITEM_GAP, px(".mb-bottom-nav-item", "gap"), "nav item gap")
        assertClose(MosaicDesign.NAV_ITEM_PADDING_TOP, pxAt(".mb-bottom-nav-item", "padding", 0), "nav item padding top")
        assertClose(MosaicDesign.NAV_GAP, px(".mb-bottom-nav", "gap"), "nav gap")
        assertClose(MosaicDesign.FAB_RIGHT, pxAt(".mb-fab-layer", "right", 0), "fab layer right")
        assertClose(MosaicDesign.FAB_BOTTOM, pxAt(".mb-fab-layer", "bottom", 0), "fab layer bottom")
        assertClose(MosaicDesign.TOOLBAR_BUTTON_MIN, px(".mb-toolbar .mb-button-text", "min-height"), "toolbar button height")
        assertClose(MosaicDesign.TOOLBAR_BUTTON_PADDING_H, pxAt(".mb-toolbar .mb-button-text", "padding", 1), "toolbar button padding")
        assertClose(MosaicDesign.TOOLBAR_TITLE_OFFSET, px(".mb-toolbar-title", "margin-left"), "toolbar title margin")
        // `.mb-dialog-button:focus-visible { outline: 3px …; outline-offset: 2px }`
        assertClose(MosaicDesign.DIALOG_FOCUS_OFFSET, px(".mb-dialog-button:focus-visible", "outline-offset"), "dialog button focus offset")
    }

    @Test
    fun glyphIconsMatchTheWebRenderer() {
        val keys = mapOf(
            MosaicGlyph.BACK to "back",
            MosaicGlyph.CHEVRON_DOWN to "chevronDown",
            MosaicGlyph.CHEVRON_RIGHT to "chevronRight",
            MosaicGlyph.PLUS to "plus",
            MosaicGlyph.CHECK to "check",
        )
        for ((glyph, key) in keys) {
            assertTrue("${glyph.name} drifted from ICON.$key in web-renderer.js", rendererJs.contains("$key: '${glyph.path}'"))
        }
        // `.mb-checkbox-mark path { stroke-width: 2.6 }` (set in _createCheckbox)
        assertTrue("the checkbox mark stroke left web-renderer.js", rendererJs.contains("stroke-width', '2.6'"))
    }

    @Test
    fun iconArtCoversEveryBundledSymbol() {
        val iconsCss = readRepoFile("web/icons.css").readText()
        val names = Regex("--icon-([a-z0-9_-]+): url").findAll(iconsCss).map { it.groupValues[1] }.toList()
        assertTrue("web/icons.css no longer lists icons", names.size >= 90)
        for (name in names) {
            assertTrue("no Android artwork for 0f8 symbol '$name' — run tools/sync-icons-android.py", MosaicIconArt.containsKey(name))
        }
        val add = MosaicIconArt.getValue("add")
        assertTrue("the 0f8 'add' artwork changed; re-run tools/sync-icons-android.py", add.size == 2 && add.all { it.kind == IconOp.Kind.STROKE && it.roundCap })
    }

    // --- radius scale ---------------------------------------------------------------

    @Test
    fun radiusScaleMatchesTheStylesheetTokens() {
        val root = block(":root")
        fun token(name: String): Float =
            Regex(Regex.escape(name) + "\\s*:\\s*(\\d+)px").find(root)?.groupValues?.get(1)?.toFloat()
                ?: throw AssertionError("no $name in :root")

        assertEquals(token("--mb-radius-card"), MosaicShapes.card.radii.first().value, 1e-3f)
        assertEquals(token("--mb-radius-group"), MosaicShapes.group.radii.first().value, 1e-3f)
        assertEquals(token("--mb-radius-field"), MosaicShapes.field.radii.first().value, 1e-3f)
        assertEquals(token("--mb-radius-dialog"), MosaicShapes.dialog.radii.first().value, 1e-3f)
        // The menu radius is written out in its own rule (the `--mb-radius-menu` token
        // is not what `.mb-menu` uses), so it is compared with the rule itself.
        assertEquals(px(".mb-menu", "border-radius"), MosaicShapes.menu.radii.first().value, 1e-3f)
        // The field is rounded at the top only, like the Material 2 fill it copies.
        assertEquals(0f, MosaicShapes.fieldTop.radii[2].value, 1e-3f)
        assertEquals(0f, MosaicShapes.fieldTop.radii[3].value, 1e-3f)
        assertEquals(4.dp, MosaicShapes.fieldTop.radii[0])
    }

    // --- motion and the smooth caret -------------------------------------------------

    @Test
    fun caretTimingsMatchTheWebModules() {
        // `.mb-caret { transition: transform 90ms cubic-bezier(0.2, 0, 0, 1), … }`
        assertClose(MosaicMotion.CARET.toFloat(), ms(".mb-caret", "transition"), "caret glide")
        // `animation: mb-caret-blink 1.1s steps(1, end) infinite`
        val animation = prop(".mb-caret", "animation")
        val period = Regex("(\\d+(?:\\.\\d+)?)s").find(animation)?.groupValues?.get(1)?.toFloat()
            ?: throw AssertionError("caret animation is not a seconds value any more: $animation")
        assertClose(period * 1000f, (MosaicMotion.CARET_BLINK_ON + MosaicMotion.CARET_BLINK_OFF).toFloat(), "caret blink period")
        // Lit for the first 49% of the cycle, dark for the rest.
        assertTrue("blink keyframes lost their 49% lit phase", css.contains("0%, 49%"))
        // `export const BLINK_RESUME_MS = 700;`
        val resume = Regex("BLINK_RESUME_MS\\s*=\\s*(\\d+)").find(caretJs)?.groupValues?.get(1)?.toFloat()
        assertNotNull("caret.js no longer exports BLINK_RESUME_MS", resume)
        assertClose(resume!!, MosaicMotion.CARET_BLINK_RESUME.toFloat(), "caret blink resume")
    }

    @Test
    fun motionTokensMatchTheStylesheetCurves() {
        assertTrue(css.contains("--mb-ease: cubic-bezier(0.2, 0, 0, 1)"))
        assertTrue(css.contains("--mb-ease-close: cubic-bezier(1, 0, 0.52, 0.94)"))
        assertTrue(css.contains("--mb-ease-emphasized: cubic-bezier(0.05, 0.7, 0.1, 1)"))
        // The screen transition and the smooth alert share one duration (`SMOOTH_DURATION`).
        assertClose(MosaicMotion.TRANSFORM.toFloat(), 420f, "transition duration")
    }
}
