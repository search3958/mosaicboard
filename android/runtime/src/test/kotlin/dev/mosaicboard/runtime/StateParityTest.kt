package dev.mosaicboard.runtime

import androidx.compose.ui.geometry.Rect
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.Executor

/**
 * State-management parity with the Web runtime: back-stack entries (mode + scroll),
 * single-fire control changes, overlay queues and dismissals, and derived tab panels.
 */
class StateParityTest {

    private fun engine(): WrenEngine {
        val bytes = javaClass.classLoader!!.getResourceAsStream(WrenEngine.WASM_RESOURCE)!!
        return WrenEngine(bytes.use { it.readBytes() })
    }

    private fun boot(files: Map<String, String>): Pair<MosaicRuntime, ComposeRenderer> {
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
        renderer.bind(runtime)
        return runtime to renderer
    }

    private fun UiElement.byId(id: String): UiElement {
        var found: UiElement? = null
        walk { if (it.id == id) found = it }
        return found ?: error("no element #$id")
    }

    private val navApp = mapOf(
        "manifest.json" to """{"name":"Nav","entry":{"ui":"app/main.ui","wren":"app/main.wren"},"screens":{"details":"app/details.ui"}}""",
        "app/main.ui" to """
            <window title="Main" transition="smooth">
              <column>
                <button id="go" on-click="go" transition="fullscreen">Details</button>
                <button id="alertBtn" on-click="go">Alert here</button>
                <card>
                  <scroll id="inner">
                    <text>A</text>
                    <text>B</text>
                  </scroll>
                </card>
              </column>
            </window>
        """.trimIndent(),
        "app/details.ui" to """
            <window title="Details">
              <column><text id="detailsText">Details</text></column>
            </window>
        """.trimIndent(),
        "app/main.wren" to """
            class App {
              construct new() {}
              go() { UI.navigate("details") }
            }
        """.trimIndent(),
    )

    @Test
    fun historyKeepsTheModeAndScrollSnapshotAndBackRestoresIt() {
        val (runtime, renderer) = boot(navApp)
        val mainRoot = runtime.tree!!
        val inner = mainRoot.byId("inner")

        // The user scrolled the window to 240 and the inner list to 12.
        val mainWindowScroll = renderer.windowScrollFor(mainRoot)
        val innerScroll = renderer.nodeScrollFor(inner)
        runBlocking {
            mainWindowScroll.scrollTo(240)
            innerScroll.scrollTo(12)
        }
        val snapshot = ScrollSnapshot(window = 240, scrolls = listOf(12))
        assertEquals(snapshot, renderer.captureScroll())

        // Forward: the mode comes from the pressed button (fullscreen) and the entry
        // records the scroll snapshot of the screen being left.
        runtime.requestDispatch(mainRoot.byId("go"))
        assertEquals("details", runtime.currentScreen)
        val entry = runtime.historyEntries.single()
        assertEquals("main", entry.screen)
        assertEquals("fullscreen", entry.transition)
        assertEquals(snapshot, entry.scroll)
        val forward = renderer.transition ?: error("no forward transition")
        assertEquals(TransitionMode.FULLSCREEN, forward.mode)
        assertEquals(false, forward.back)
        // The freshly mounted screen starts at the top.
        assertEquals(ScrollSnapshot(window = 0, scrolls = emptyList()), renderer.captureScroll())
        renderer.finishTransition(forward.id)

        // Back: the recorded fullscreen mode replays in reverse and the new tree gets
        // the remembered scroll offsets primed before it composes.
        runtime.requestBack()
        assertEquals("main", runtime.currentScreen)
        assertTrue(runtime.historyEntries.isEmpty())
        val back = renderer.transition ?: error("no back transition")
        assertEquals(TransitionMode.FULLSCREEN, back.mode)
        assertEquals(true, back.back)
        val restoredRoot = runtime.tree!!
        assertEquals(240, renderer.windowScrollFor(restoredRoot).value)
        assertEquals(12, renderer.nodeScrollFor(restoredRoot.byId("inner")).value)
        assertEquals(snapshot, renderer.captureScroll())
    }

    @Test
    fun aForwardScreenNeverInheritsThePreviousScreensScroll() {
        val (runtime, renderer) = boot(navApp)
        runBlocking { renderer.windowScrollFor(runtime.tree!!).scrollTo(500) }
        runtime.requestDispatch(runtime.tree!!.byId("go"))
        assertEquals(0, renderer.windowScrollFor(runtime.tree!!).value)
        renderer.finishTransition(renderer.transition!!.id)
        // Finishing the transition must not drop the live screen's registry entry.
        runBlocking { renderer.windowScrollFor(runtime.tree!!).scrollTo(80) }
        assertEquals(80, renderer.captureScroll()?.window)
    }

    private val controlsApp = mapOf(
        "manifest.json" to """{"name":"Controls","entry":{"ui":"app/main.ui","wren":"app/main.wren"}}""",
        "app/main.ui" to """
            <window title="Controls" transition="smooth">
              <column>
                <tabs id="tabs" bind="tab" on-change="tabChanged">
                  <tab value="a" panel="panelA">A</tab>
                  <tab value="b" panel="panelB">B</tab>
                </tabs>
                <checkbox id="cb" bind="checked" on-change="checkedChanged">Check</checkbox>
                <switch id="sw" bind="on" on-change="switchChanged">Switch</switch>
                <radio-group id="rg" bind="choice" on-change="choiceChanged">
                  <radio value="x">X</radio>
                  <radio value="y">Y</radio>
                </radio-group>
                <select id="sel" bind="lang" on-change="langChanged">
                  <option value="en">English</option>
                  <option value="ja">日本語</option>
                </select>
                <accordion>
                  <accordion-item id="acc" title="More" bind="accOpen" on-change="accChanged">
                    <text>Body</text>
                  </accordion-item>
                </accordion>
                <accordion>
                  <accordion-item id="plain" title="Plain">
                    <text>No handler here</text>
                  </accordion-item>
                </accordion>
                <bottom-sheet id="sheet" title="Sheet" bind="sheetOpen" on-change="sheetChanged">
                  <text>Inside</text>
                </bottom-sheet>
                <sidebar id="drawer" bind="drawerOpen" on-change="drawerChanged">
                  <text>Drawer</text>
                </sidebar>
                <text id="count" bind="tabCount">0</text>
                <text id="sheetCountText" bind="sheetCount">0</text>
                <text id="drawerCountText" bind="drawerCount">0</text>
                <column id="panelA"><text>Panel A</text></column>
                <column id="panelB"><text>Panel B</text></column>
              </column>
            </window>
        """.trimIndent(),
        "app/main.wren" to """
            class App {
              construct new() {
                _tabCount = 0
                _sheetCount = 0
                _drawerCount = 0
              }
              tabChanged() {
                _tabCount = _tabCount + 1
                UI.set("tabCount", _tabCount.toString)
              }
              checkedChanged() {}
              switchChanged() {}
              choiceChanged() {}
              langChanged() {}
              accChanged() {}
              sheetChanged() {
                _sheetCount = _sheetCount + 1
                UI.set("sheetCount", _sheetCount.toString)
              }
              drawerChanged() {
                _drawerCount = _drawerCount + 1
                UI.set("drawerCount", _drawerCount.toString)
              }
            }
        """.trimIndent(),
    )

    @Test
    fun handleChangeFiresOnChangeExactlyOnceAndStaysSilentWithoutAHandler() {
        val (runtime, _) = boot(controlsApp)
        val tabs = runtime.tree!!.byId("tabs")

        // One tap on an inactive tab: the state changes and on-change runs once.
        runtime.handleChange(tabs, "b")
        assertEquals(runtime.errors.joinToString("; ") { it.describe() }, "b", runtime.state.get("tab"))
        assertEquals(runtime.errors.joinToString("; ") { it.describe() }, "1", runtime.state.get("tabCount"))
        assertTrue(runtime.errors.isEmpty())

        // Like Web `handleChange`, the runtime syncs and then notifies whenever the
        // renderer reports a change; re-pressing the active tab is guarded in MosaicTabs.
        assertEquals("b", tabs.value)
        runtime.handleChange(tabs, "b")
        assertEquals("2", runtime.state.get("tabCount"))

        // A control with no on-change handler (and no bind) changes silently.
        val plain = runtime.tree!!.byId("plain")
        assertFalse(plain.visible)
        runtime.handleChange(plain, true)
        assertTrue(plain.visible)
        assertTrue(runtime.errors.isEmpty())
    }

    @Test
    fun scrimCloseThroughHandleChangeFlipsBoundOverlayAndNotifiesOnce() {
        val (runtime, _) = boot(controlsApp)
        val sheet = runtime.tree!!.byId("sheet")
        val drawer = runtime.tree!!.byId("drawer")

        runtime.handleChange(sheet, true)
        assertTrue(sheet.visible)
        assertEquals(true, runtime.state.get("sheetOpen"))

        // `_createBottomSheet`: the scrim calls on-change(node, false).
        runtime.handleChange(sheet, false)
        assertFalse(sheet.visible)
        assertEquals(false, runtime.state.get("sheetOpen"))
        assertEquals("2", runtime.state.get("sheetCount"))

        runtime.handleChange(drawer, true)
        assertTrue(drawer.visible)
        runtime.handleChange(drawer, false)
        assertFalse(drawer.visible)
        assertEquals(false, runtime.state.get("drawerOpen"))
        assertEquals("2", runtime.state.get("drawerCount"))
        assertTrue(runtime.errors.isEmpty())
    }

    @Test
    fun accordionHeaderTogglesThroughHandleChangeAndFiresOnChangeOnce() {
        val (runtime, _) = boot(controlsApp)
        val acc = runtime.tree!!.byId("acc")
        assertEquals(false, acc.visible)
        runtime.handleChange(acc, true)
        assertTrue(acc.visible)
        assertEquals(true, runtime.state.get("accOpen"))
        runtime.handleChange(acc, false)
        assertFalse(acc.visible)
        assertEquals(false, runtime.state.get("accOpen"))
        assertTrue(runtime.errors.isEmpty())
    }

    @Test
    fun tabPanelsAreVisibleOnlyForTheSelectedTab() {
        val (runtime, _) = boot(controlsApp)
        val panelA = runtime.tree!!.byId("panelA")
        val panelB = runtime.tree!!.byId("panelB")

        // The first tab is the active one on mount.
        assertEquals(true, tabPanelVisible(panelA, runtime))
        assertEquals(false, tabPanelVisible(panelB, runtime))

        runtime.handleChange(runtime.tree!!.byId("tabs"), "b")
        assertEquals(false, tabPanelVisible(panelA, runtime))
        assertEquals(true, tabPanelVisible(panelB, runtime))

        // A non-panel node is not affected.
        assertNull(tabPanelVisible(runtime.tree!!.byId("cb"), runtime))
    }

    @Test
    fun alertsQueueUpAndShowOneAfterAnother() {
        val (runtime, renderer) = boot(navApp)
        val button = runtime.tree!!.byId("alertBtn")
        renderer.recordBounds(button, Rect(10f, 200f, 210f, 248f))

        renderer.showAlert("First", button)
        assertEquals("First", renderer.alertMessage)
        val firstId = renderer.alertId
        assertEquals(TransitionMode.SMOOTH, renderer.alertMode)
        assertNotNull(renderer.alertOrigin)
        assertEquals(button, renderer.alertLabelNode)

        // A second alert while the first is still up waits its turn.
        renderer.showAlert("Second", button)
        assertEquals("First", renderer.alertMessage)

        renderer.beginAlertClose()
        assertTrue(renderer.alertClosing)
        // The 280ms label hand-back finishes before the 420ms dialog has shrunk.
        renderer.finishAlertRestore()
        assertNull(renderer.alertLabelNode)
        assertFalse(renderer.alertClosing)
        renderer.dismissAlert()
        // The next queued alert takes over with a fresh identity (so it animates in).
        assertEquals("Second", renderer.alertMessage)
        assertTrue(renderer.alertId > firstId)
        assertFalse(renderer.alertClosing)

        renderer.dismissAlert()
        assertNull(renderer.alertMessage)
        assertNull(renderer.alertOrigin)
        assertNull(renderer.alertLabelNode)
    }

    @Test
    fun anInstantTriggerAlertSkipsTheGeometryAndTheAnimation() {
        val files = navApp + mapOf(
            "app/main.ui" to """
                <window title="Main" transition="smooth">
                  <column><button id="go" on-click="go" transition="instant">Go</button></column>
                </window>
            """.trimIndent(),
        )
        val (runtime, renderer) = boot(files)
        val button = runtime.tree!!.byId("go")
        renderer.recordBounds(button, Rect(10f, 200f, 210f, 248f))
        renderer.showAlert("Boom", button)
        assertEquals(TransitionMode.INSTANT, renderer.alertMode)
        assertNull(renderer.alertOrigin)
        assertNull(renderer.alertLabelNode)
        assertEquals("Boom", renderer.alertMessage)
    }

    @Test
    fun aScreenSwapDismissesAlertsAndErrorToasts() {
        val (runtime, renderer) = boot(navApp)
        val button = runtime.tree!!.byId("alertBtn")
        renderer.recordBounds(button, Rect(10f, 200f, 210f, 248f))
        renderer.showAlert("Still here?", button)
        renderer.showError(MosaicException(ErrorCodes.UI_ELEMENT_NOT_FOUND, "no element #x", file = "app/main.ui"))
        assertNotNull(renderer.alertMessage)
        assertNotNull(renderer.errorMessage)

        runtime.requestDispatch(runtime.tree!!.byId("go"))
        assertNull(renderer.alertMessage)
        assertNull(renderer.alertOrigin)
        assertNull(renderer.errorMessage)
    }

    @Test
    fun aNewToastReplacesTheOldOneWithAFreshIdentity() {
        val renderer = ComposeRenderer()
        renderer.showToast("Saved", "Undo", null)
        val first = renderer.toastId
        assertEquals("Saved", renderer.toastMessage)
        assertEquals("Undo", renderer.toastActionLabel)

        renderer.showToast("Deleted", null, null)
        assertTrue("a second toast must remount the snackbar", renderer.toastId > first)
        assertEquals("Deleted", renderer.toastMessage)
        assertNull(renderer.toastActionLabel)

        renderer.consumeToast()
        assertNull(renderer.toastMessage)
    }

    @Test
    fun aRepeatedErrorToastStillRestartsItsTimer() {
        val renderer = ComposeRenderer()
        val error = MosaicException(ErrorCodes.UI_ELEMENT_NOT_FOUND, "no element #x", file = "app/main.ui")
        renderer.showError(error)
        val first = renderer.errorId
        renderer.showError(error)
        assertTrue(renderer.errorId > first)
    }
}
