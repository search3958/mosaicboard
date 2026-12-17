package dev.mosaicboard.runtime

import androidx.compose.ui.geometry.Rect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The screen-transition plumbing of [ComposeRenderer], exercised on the JVM: which
 * mode wins, where the animation starts, and how a back plays the reverse.
 */
class RendererTransitionTest {

    private fun engine(): WrenEngine {
        val bytes = javaClass.classLoader!!.getResourceAsStream(WrenEngine.WASM_RESOURCE)!!
        return WrenEngine(bytes.use { it.readBytes() })
    }

    private fun app(
        windowAttrs: String = "",
        buttonAttrs: String = "",
    ): Map<String, String> = mapOf(
        "manifest.json" to """{"name":"Nav","entry":{"ui":"app/main.ui","wren":"app/main.wren"},"screens":{"details":"app/details.ui"}}""",
        "app/main.ui" to """
            <window title="Main"$windowAttrs>
              <column>
                <button id="go"$buttonAttrs on-click="go">Details</button>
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

    private fun boot(files: Map<String, String>): Pair<MosaicRuntime, ComposeRenderer> {
        val renderer = ComposeRenderer()
        val runtime = MosaicRuntime(
            source = MapAppSource(files),
            appRoot = "",
            executor = java.util.concurrent.Executor { it.run() },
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

    @Test
    fun forwardNavigationGrowsOutOfThePressedElement() {
        val (runtime, renderer) = boot(app())
        val button = runtime.tree!!.byId("go")
        val rect = Rect(40f, 320f, 200f, 368f)
        renderer.recordBounds(button, rect)

        runtime.requestDispatch(button)

        assertEquals("details", runtime.currentScreen)
        val transition = renderer.transition ?: error("no transition was started")
        assertEquals(TransitionMode.SMOOTH, transition.mode)
        assertEquals(false, transition.back)
        assertEquals(rect, transition.origin)
        // 48dp tall button with density 1: half its height, capped at 28.
        assertEquals(24f, transition.radius, 0.001f)
        // The new screen is the one painted, the old one is the layer behind it.
        assertEquals("Details", renderer.displayRoot!!.attrs["title"])
        assertEquals("Main", transition.outgoing!!.attrs["title"])
        assertTrue(renderer.transitionProgress == 0f)
    }

    @Test
    fun backPlaysTheReverseFromWhereTheScreenOpened() {
        val (runtime, renderer) = boot(app())
        val button = runtime.tree!!.byId("go")
        val rect = Rect(40f, 320f, 200f, 368f)
        renderer.recordBounds(button, rect)
        runtime.requestDispatch(button)
        renderer.finishTransition(renderer.transition!!.id)
        assertNull(renderer.transition)

        runtime.requestBack()

        assertEquals("main", runtime.currentScreen)
        val transition = renderer.transition ?: error("no transition was started for back")
        assertTrue(transition.back)
        assertEquals(rect, transition.origin)
        assertEquals("Details", transition.outgoing!!.attrs["title"])
        assertEquals("Main", renderer.displayRoot!!.attrs["title"])
    }

    @Test
    fun instantSkipsTheAnimation() {
        val (runtime, renderer) = boot(app(windowAttrs = """ transition="instant""""))
        val button = runtime.tree!!.byId("go")
        renderer.recordBounds(button, Rect(0f, 0f, 100f, 48f))

        runtime.requestDispatch(button)

        assertEquals("details", runtime.currentScreen)
        assertNull(renderer.transition)
        assertEquals("Details", renderer.displayRoot!!.attrs["title"])
    }

    @Test
    fun thePressedElementsModeWinsOverTheWindow() {
        val (runtime, renderer) = boot(app(windowAttrs = """ transition="smooth"""", buttonAttrs = """ transition="fullscreen""""))
        val button = runtime.tree!!.byId("go")
        renderer.recordBounds(button, Rect(0f, 0f, 100f, 48f))

        runtime.requestDispatch(button)

        assertEquals(TransitionMode.FULLSCREEN, renderer.transition?.mode)
    }

    @Test
    fun aNavigationWithoutAPressedElementFadesInsteadOfGrowing() {
        val files = app() + mapOf(
            "app/main.wren" to """
                class App {
                  construct new() { UI.navigate("details") }
                  go() {}
                }
            """.trimIndent(),
        )
        val renderer = ComposeRenderer()
        val runtime = MosaicRuntime(
            source = MapAppSource(files),
            appRoot = "",
            executor = java.util.concurrent.Executor { it.run() },
            engine = engine(),
            storageBackend = MemoryStorageBackend(),
            dispatcher = { it() },
        )
        runtime.renderer = renderer
        // A navigation from Wren during start() happens before the renderer is bound;
        // binding after that leaves the renderer without a previous screen to animate.
        runtime.start()
        renderer.bind(runtime)
        assertNull(renderer.transition)
        assertEquals("details", runtime.currentScreen)
    }

    @Test
    fun historyDepthCountsTheScreensBehind() {
        val (runtime, _) = boot(app())
        assertEquals(0, runtime.historyDepth)
        runtime.requestDispatch(runtime.tree!!.byId("go"))
        assertEquals(1, runtime.historyDepth)
        runtime.requestBack()
        assertEquals(0, runtime.historyDepth)
    }

    @Test
    fun reportsErrorsAsAToastSummary() {
        val renderer = ComposeRenderer()
        renderer.showError(MosaicException(ErrorCodes.UI_ELEMENT_NOT_FOUND, "no element #x", file = "app/main.ui", line = 3))
        assertNotNull(renderer.errorMessage)
        assertTrue(renderer.errorMessage!!.contains("no element #x"))
        renderer.dismissError()
        assertNull(renderer.errorMessage)
    }

    @Test
    fun toastAndAlertStateIsConsumedOnce() {
        val renderer = ComposeRenderer()
        renderer.showToast("Saved", "Undo", null)
        assertEquals("Saved", renderer.toastMessage)
        assertEquals("Undo", renderer.toastActionLabel)
        renderer.consumeToast()
        assertNull(renderer.toastMessage)
        assertNull(renderer.toastActionLabel)
        renderer.showAlert("Hello")
        assertEquals("Hello", renderer.alertMessage)
        renderer.alertMessage = null
        assertNull(renderer.alertMessage)
    }
}
