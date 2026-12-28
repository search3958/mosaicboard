package dev.mosaicboard.runtime

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.concurrent.Executor

/**
 * The renderer end to end on a Robolectric Compose host: real layout, real clicks
 * and text input, the real transitions and the real animation clock. Covers the
 * parts the JVM tests cannot reach — state surviving recomposition and a finished
 * transition, tab panels, accordion/dropdown dismissal and scroll restoration.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w412dp-h915dp-xhdpi")
class UiParityTest {

    @get:Rule
    val compose = createComposeRule()

    private fun engine(): WrenEngine {
        val bytes = javaClass.classLoader!!.getResourceAsStream(WrenEngine.WASM_RESOURCE)!!
        return WrenEngine(bytes.use { it.readBytes() })
    }

    private val files = mapOf(
        "manifest.json" to """{"name":"UiParity","entry":{"ui":"app/main.ui","wren":"app/main.wren"},"screens":{"details":"app/details.ui"}}""",
        "app/main.ui" to """
            <window title="Main" transition="smooth">
              <column>
                <text id="n" bind="n" size="20">0</text>
                <button id="bump" on-click="bump">Bump</button>
                <input id="name" bind="name" placeholder="Name"/>
                <tabs id="tabs" bind="tab" on-change="tabChanged">
                  <tab value="a" panel="panelA">Alpha</tab>
                  <tab value="b" panel="panelB">Beta</tab>
                </tabs>
                <column id="panelA"><text>Panel A body</text></column>
                <column id="panelB"><text>Panel B body</text></column>
                <accordion>
                  <accordion-item id="acc" title="More" bind="accOpen" on-change="accChanged">
                    <text>Accordion body</text>
                  </accordion-item>
                </accordion>
                <checkbox id="cb" bind="checked" on-change="checkedChanged">Check me</checkbox>
                <select id="sel" bind="lang" on-change="langChanged">
                  <option value="en">English</option>
                  <option value="ja">Japanese</option>
                </select>
                <text id="tabCountText" bind="tabCount">0</text>
                <button id="go" on-click="go" transition="fullscreen">Open details</button>
                <space height="1400"/>
              </column>
            </window>
        """.trimIndent(),
        "app/details.ui" to """
            <window title="Details">
              <column>
                <text>Details screen</text>
                <button id="back" on-click="goBack">Back</button>
              </column>
            </window>
        """.trimIndent(),
        "app/main.wren" to """
            class App {
              construct new() {
                _n = 0
                _tabs = 0
              }
              bump() {
                _n = _n + 1
                UI.set("n", _n.toString)
              }
              tabChanged() {
                _tabs = _tabs + 1
                UI.set("tabCount", _tabs.toString)
              }
              accChanged() {}
              checkedChanged() {}
              langChanged() {}
              go() { UI.navigate("details") }
              goBack() { UI.back() }
            }
        """.trimIndent(),
    )

    private fun boot(): Pair<MosaicRuntime, ComposeRenderer> {
        val renderer = ComposeRenderer()
        val runtime = MosaicRuntime(
            source = MapAppSource(files),
            appRoot = "",
            executor = Executor { it.run() },
            engine = engine(),
            storageBackend = MemoryStorageBackend(),
            dispatcher = { it() },
        )
        runtime.renderer = renderer
        runtime.start()
        return runtime to renderer
    }

    private fun settle(ms: Long = 700) {
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(ms)
        compose.waitForIdle()
    }

    @Test
    fun textFieldKeepsItsTextFocusAndSelectionAcrossStateUpdatesAndTransitions() {
        val (runtime, renderer) = boot()
        compose.mainClock.autoAdvance = false
        compose.setContent { MosaicHost(runtime, renderer) }
        settle()

        val field = compose.onNode(hasSetTextAction())
        field.performTextInput("hello")
        compose.waitForIdle()
        assertEquals("hello", runtime.state.get("name"))
        field.assertIsFocused()

        // Another state change recomposes the whole window: the field keeps its
        // text, focus and caret (nothing is remounted).
        compose.runOnIdle { runtime.handleInput(runtime.tree!!.let { n -> var f: UiElement? = null; n.walk { if (it.id == "name") f = it }; f!! }, "hello!") }
        compose.runOnIdle { runtime.state.set("n", "7") }
        settle(200)
        assertEquals("hello!", runtime.state.get("name"))
        assertEquals(
            "hello!",
            compose.onNode(hasSetTextAction()).fetchSemanticsNode().config[SemanticsProperties.EditableText].text,
        )
        compose.onNode(hasSetTextAction()).assertIsFocused()

        // Scroll the window, open Details with its fullscreen transition, return, and
        // the remembered offset comes back.
        runBlocking { renderer.windowScrollFor(runtime.tree!!).scrollTo(320) }
        settle(100)
        val before = renderer.captureScroll()
        assertEquals(320, before?.window)

        compose.runOnIdle { runtime.requestDispatch(runtime.tree!!.let { n -> var b: UiElement? = null; n.walk { if (it.id == "go") b = it }; b!! }) }
        compose.mainClock.advanceTimeBy(50)
        compose.waitForIdle()
        assertTrue("forward transition plays", renderer.transition != null)
        settle(700)
        assertNull("the transition landed", renderer.transition)
        compose.onNodeWithText("Details screen").assertExists()
        assertEquals(0, renderer.windowScrollFor(runtime.tree!!).value)

        compose.runOnIdle { runtime.requestBack() }
        settle(700)
        assertNull(renderer.transition)
        assertEquals(320, renderer.windowScrollFor(runtime.tree!!).value)
        assertEquals(before, renderer.captureScroll())
        // The bound text is still there after the back navigation.
        assertEquals("hello!", runtime.state.get("name"))
    }

    @Test
    fun tabsPanelsAccordionCheckboxAndDropdownBehaveLikeTheWebRenderer() {
        val (runtime, renderer) = boot()
        compose.mainClock.autoAdvance = false
        compose.setContent { MosaicHost(runtime, renderer) }
        settle()

        // Tab panels: only the selected tab's panel is mounted.
        compose.onNodeWithText("Panel A body").assertExists()
        assertEquals(0, compose.onAllNodesWithText("Panel B body").fetchSemanticsNodes().size)

        compose.onNodeWithText("Beta").performClick()
        settle(500)
        assertEquals("b", runtime.state.get("tab"))
        assertEquals("1", runtime.state.get("tabCount"))
        val panelBNode = runtime.tree!!.let { n -> var p: UiElement? = null; n.walk { if (it.id == "panelB") p = it }; p!! }
        assertEquals(true, tabPanelVisible(panelBNode, runtime))
        compose.onNodeWithText("Panel B body", useUnmergedTree = true).assertExists()
        assertEquals(0, compose.onAllNodesWithText("Panel A body", useUnmergedTree = true).fetchSemanticsNodes().size)

        // Re-clicking the active tab is a no-op (no second on-change).
        compose.onNodeWithText("Beta").performClick()
        settle(200)
        assertEquals("1", runtime.state.get("tabCount"))

        // Accordion: header click expands, second click collapses, one on-change each.
        assertFalse(runtime.state.get("accOpen") as Boolean)
        compose.onNodeWithText("More").performClick()
        settle(500)
        assertTrue(runtime.state.get("accOpen") as Boolean)
        compose.onNodeWithText("Accordion body", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("More").performClick()
        settle(500)
        assertFalse(runtime.state.get("accOpen") as Boolean)
        assertEquals(0, compose.onAllNodesWithText("Accordion body", useUnmergedTree = true).fetchSemanticsNodes().size)

        // Checkbox toggles its bound state once per click.
        compose.onNodeWithText("Check me").performClick()
        settle(300)
        assertEquals(true, runtime.state.get("checked"))
        assertTrue(runtime.errors.isEmpty())

        // Dropdown: opens (200ms), selecting an option updates state and closes (180ms).
        compose.onNodeWithText("English").performClick()
        settle(260)
        compose.onNodeWithText("Japanese", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("Japanese", useUnmergedTree = true).performClick()
        settle(400)
        assertEquals("ja", runtime.state.get("lang"))
        // After the close animation the menu is gone: one "Japanese" (the trigger value).
        assertEquals(1, compose.onAllNodesWithText("Japanese", useUnmergedTree = true).fetchSemanticsNodes().size)
        assertTrue(runtime.errors.joinToString("; ") { it.describe() }, runtime.errors.isEmpty())
    }

    @Test
    fun anAlertGrowsFromItsTriggerClosesOnScrimTapAndShowsTheQueueInOrder() {
        val (runtime, renderer) = boot()
        compose.mainClock.autoAdvance = false
        compose.setContent { MosaicHost(runtime, renderer) }
        settle()

        val bump = runtime.tree!!.let { n -> var b: UiElement? = null; n.walk { if (it.id == "bump") b = it }; b!! }
        compose.runOnIdle {
            renderer.showAlert("First alert", bump)
            renderer.showAlert("Second alert", bump)
        }
        settle(500)
        compose.onNodeWithText("First alert", useUnmergedTree = true).assertExists()
        assertEquals(0, compose.onAllNodesWithText("Second alert", useUnmergedTree = true).fetchSemanticsNodes().size)

        // Tapping the scrim (a corner outside the centred dialog) dismisses the alert,
        // and the queued one takes its place.
        compose.onRoot().performTouchInput { click(Offset(6f, 6f)) }
        settle(600)
        compose.onNodeWithText("Second alert", useUnmergedTree = true).assertExists()

        // Closing the last alert empties the overlay (no lingering text or scrim).
        compose.onNodeWithText("OK", useUnmergedTree = true).performClick()
        settle(600)
        assertEquals(0, compose.onAllNodesWithText("Second alert", useUnmergedTree = true).fetchSemanticsNodes().size)
        assertTrue(runtime.errors.joinToString("; ") { it.describe() }, runtime.errors.isEmpty())
    }
}
