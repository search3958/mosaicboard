package dev.mosaicboard.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.util.concurrent.Executor

/** End-to-end tests: parse → validate → Wren → state → events → DOM. */
class RuntimeTest {

    private class Recorded(val kind: String, val detail: String)

    private class FakePlatform(
        private val installed: Set<String> = setOf("com.android.settings"),
        private val httpBody: String = """{"dateTime":"2026-12-17T11:19:12+09:00"}""",
    ) : MosaicPlatform {
        val launches = ArrayList<Recorded>()
        val clipboardText = StringBuilder()
        var lastHttp: String? = null

        override val launcher = object : AppLauncherService {
            override fun canOpenPackage(packageName: String): Boolean = installed.contains(packageName)
            override fun openPackage(packageName: String) { launches.add(Recorded("package", packageName)) }
            override fun openIntent(spec: IntentSpec) {
                launches.add(Recorded("intent", spec.uri ?: spec.action ?: spec.packageName ?: ""))
            }
            override fun packageName(): String = "dev.mosaicboard.app"
        }
        override val http = object : HttpTransport {
            override fun get(url: String): String { lastHttp = url; return httpBody }
        }
        override val clipboard = object : ClipboardService {
            override fun write(text: String) { clipboardText.setLength(0); clipboardText.append(text) }
            override fun read(): String = clipboardText.toString()
        }
        override val device = object : DeviceService {
            override fun batteryJson() = """{"supported":true,"level":0.8,"charging":false}"""
            override fun networkJson() = """{"online":true,"type":"wifi"}"""
            override fun infoJson() = """{"platform":"android"}"""
        }
        override val notifications = object : NotificationService {
            override fun permission() = "granted"
            override fun requestPermission(onResult: (String) -> Unit) = onResult("granted")
            override fun show(title: String, body: String) { launches.add(Recorded("notify", "$title|$body")) }
        }
        override val downloads = object : DownloadService {
            override fun saveText(filename: String, content: String, mimeType: String?): String = "/tmp/$filename"
            override fun saveUrl(url: String, filename: String?): String? = null
        }
        override val images = object : ImageService {
            override fun load(path: String): Any? = null
        }
    }

    private class QueuedExecutor : Executor {
        private val tasks = ArrayDeque<Runnable>()
        override fun execute(command: Runnable) { tasks.add(command) }
        fun drain() { while (tasks.isNotEmpty()) tasks.removeFirst().run() }
    }

    private class RecordingRenderer : UiRendererHost {
        var invalidations = 0
        val alerts = ArrayList<String>()
        val toasts = ArrayList<String>()
        var lastError: MosaicException? = null
        override fun invalidate() { invalidations++ }
        override fun showAlert(message: String) { alerts.add(message) }
        override fun showToast(message: String, actionLabel: String?, onAction: (() -> Unit)?) { toasts.add(message) }
        override fun showError(error: MosaicException) { lastError = error }
    }

    private fun engine(): WrenEngine {
        val bytes = javaClass.classLoader!!.getResourceAsStream(WrenEngine.WASM_RESOURCE)!!
        return WrenEngine(bytes.use { it.readBytes() })
    }

    private fun runtime(
        files: Map<String, String>,
        platform: MosaicPlatform = FakePlatform(),
    ): Pair<MosaicRuntime, RecordingRenderer> {
        val renderer = RecordingRenderer()
        val runtime = MosaicRuntime(
            source = MapAppSource(files),
            appRoot = "",
            platform = platform,
            executor = Executor { it.run() },
            engine = engine(),
            storageBackend = MemoryStorageBackend(),
            dispatcher = { it() },
        )
        runtime.renderer = renderer
        return runtime to renderer
    }

    private val counterFiles = mapOf(
        "manifest.json" to """{"name":"Counter","version":"1.0.0","entry":{"ui":"app/main.ui","wren":"app/main.wren"}}""",
        "app/main.ui" to """
            <window title="Counter">
              <column padding="4" spacing="8">
                <text id="count" bind="count" size="20">0</text>
                <row>
                  <button id="plus" on-click="increment">+</button>
                  <button id="minus" variant="tonal" on-click="decrement">-</button>
                </row>
                <input id="username" bind="username" placeholder="Name"/>
                <text id="greeting" bind="greeting">Hello!</text>
                <button id="greet" on-click="greet">Greet</button>
              </column>
            </window>
        """.trimIndent(),
        "app/main.wren" to """
            class App {
              construct new() {
                _count = 0
              }
              increment() {
                _count = _count + 1
                UI.set("count", _count.toString)
              }
              decrement() {
                _count = _count - 1
                UI.set("count", _count.toString)
              }
              greet() {
                var name = UI.get("username")
                if (name == "") {
                  UI.set("greeting", "Please enter a name.")
                  return
                }
                UI.set("greeting", "Hello, " + name + "!")
              }
            }
        """.trimIndent(),
    )

    private fun byHandler(node: UiElement, handler: String): UiElement {
        var found: UiElement? = null
        node.walk { if (it.handler == handler) found = it }
        return found ?: error("no element with handler $handler")
    }

    private fun UiElement.byId(id: String): UiElement {
        var found: UiElement? = null
        walk { if (it.id == id) found = it }
        return found ?: error("no element #$id")
    }

    @Test
    fun bootsAnAppAndBindsState() {
        val (runtime, renderer) = runtime(counterFiles)
        runtime.start()
        val tree = runtime.tree ?: error("no tree")
        assertEquals("Counter", runtime.manifest?.name)
        assertEquals("0", tree.byId("count").value)
        assertTrue(runtime.state.has("count"))
        assertTrue(renderer.invalidations > 0)
    }

    @Test
    fun clicksRunWrenHandlersAndUpdateTheTree() {
        val (runtime, _) = runtime(counterFiles)
        runtime.start()
        val tree = runtime.tree!!
        runtime.dispatch(tree.byId("plus"))
        runtime.dispatch(tree.byId("plus"))
        assertEquals("2", tree.byId("count").value)
        runtime.dispatch(tree.byId("minus"))
        assertEquals("1", tree.byId("count").value)
    }

    @Test
    fun inputBindingFeedsWren() {
        val (runtime, _) = runtime(counterFiles)
        runtime.start()
        val tree = runtime.tree!!
        runtime.handleChange(tree.byId("username"), "Sena")
        assertEquals("Sena", runtime.state.get("username"))
        runtime.dispatch(tree.byId("greet"))
        assertEquals("Hello, Sena!", tree.byId("greeting").value)
    }

    @Test
    fun appLauncherCallsReachThePlatform() {
        val platform = FakePlatform(installed = setOf("com.android.settings"))
        val files = counterFiles + mapOf(
            "app/main.wren" to """
                class App {
                  construct new() {}
                  decrement() {}
                  greet() {}
                  increment() {
                    if (AppLauncher.canOpenPackage("com.android.settings")) {
                      AppLauncher.openPackage("com.android.settings")
                    }
                    if (!AppLauncher.canOpenPackage("com.android.chrome")) {
                      UI.set("count", "chrome missing")
                    }
                    AppLauncher.openIntent("geo:35.68,139.76", "com.google.android.apps.maps")
                    Location.open("https://search3958.github.io")
                  }
                }
            """.trimIndent(),
        )
        val (runtime, _) = runtime(files, platform)
        runtime.start()
        runtime.dispatch(runtime.tree!!.byId("plus"))
        val kinds = platform.launches.map { "${it.kind}:${it.detail}" }
        assertTrue(kinds.contains("package:com.android.settings"))
        assertTrue(kinds.contains("intent:geo:35.68,139.76"))
        assertTrue(kinds.contains("intent:https://search3958.github.io"))
        assertEquals("chrome missing", runtime.tree!!.byId("count").value)
    }

    @Test
    fun navigationAndBackSwapScreens() {
        val files = counterFiles + mapOf(
            "app/details.ui" to """
                <window title="Details">
                  <column><text id="detailsText" bind="detailsText">Details</text></column>
                </window>
            """.trimIndent(),
            "manifest.json" to """{"name":"Counter","entry":{"ui":"app/main.ui","wren":"app/main.wren"},"screens":{"details":"app/details.ui"}}""",
            "app/main.wren" to """
                class App {
                  construct new() {}
                  go() { UI.navigate("details") }
                  increment() { UI.set("count", "1") }
                  decrement() {}
                  greet() {}
                  backAgain() { UI.back() }
                }
            """.trimIndent(),
            "app/main.ui" to """
                <window title="Counter">
                  <column>
                    <text id="count" bind="count">0</text>
                    <button id="plus" on-click="go">Details</button>
                    <button id="minus" on-click="decrement">-</button>
                    <button id="greet" on-click="greet">g</button>
                  </column>
                </window>
            """.trimIndent(),
        )
        val (runtime, _) = runtime(files)
        runtime.start()
        runtime.dispatch(runtime.tree!!.byId("plus"))
        assertEquals("details", runtime.currentScreen)
        assertEquals("Details", runtime.tree!!.attrs["title"])
        assertTrue(runtime.canBack)
        runtime.back()
        assertEquals("main", runtime.currentScreen)
    }

    @Test
    fun localisationAndLocaleSwitching() {
        val files = mapOf(
            "manifest.json" to """
                {"name":"Localised","entry":{"ui":"app/main.ui","wren":"app/main.wren"},
                 "defaultLocale":"en","locales":{"en":"locales/en.json","ja":"locales/ja.json"}}
            """.trimIndent(),
            "locales/en.json" to """{"greeting":"Hello","title":"Greeter"}""",
            "locales/ja.json" to """{"greeting":"こんにちは","title":"挨拶"}""",
            "app/main.ui" to """
                <window title="@string/title">
                  <column>
                    <text id="greeting">@string/greeting</text>
                    <button id="switch" on-click="toJapanese">JA</button>
                  </column>
                </window>
            """.trimIndent(),
            "app/main.wren" to """
                class App {
                  construct new() {}
                  toJapanese() { I18n.setLocale("ja") }
                }
            """.trimIndent(),
        )
        val (runtime, _) = runtime(files)
        runtime.start()
        assertEquals("Greeter", runtime.tree!!.attrs["title"])
        assertEquals("Hello", textContent(runtime.tree!!.byId("greeting")))
        runtime.dispatch(runtime.tree!!.byId("switch"))
        assertEquals("挨拶", runtime.tree!!.attrs["title"])
        assertEquals("こんにちは", textContent(runtime.tree!!.byId("greeting")))
        assertEquals("ja", runtime.i18n.locale)
    }

    @Test
    fun domApiAddsRemovesAndEditsNodes() {
        val files = mapOf(
            "manifest.json" to """{"name":"Dom","entry":{"ui":"app/main.ui","wren":"app/main.wren"}}""",
            "app/main.ui" to """
                <window title="Dom">
                  <column id="container">
                    <text id="status" bind="status">ready</text>
                    <button id="add" on-click="add">add</button>
                    <button id="edit" on-click="edit">edit</button>
                    <button id="remove" on-click="remove">remove</button>
                  </column>
                </window>
            """.trimIndent(),
            "app/main.wren" to """
                class App {
                  construct new() {}
                  add() {
                    DOM.append("container", "<text id=\"added\">Added row</text>")
                    UI.set("status", "added")
                  }
                  edit() {
                    DOM.setText("added", "Edited row")
                    DOM.setAttr("added", "size", "18")
                    DOM.on("added", "click", "onAdded")
                  }
                  onAdded() { UI.set("status", "clicked") }
                  remove() {
                    DOM.remove("added")
                    UI.set("status", "removed")
                  }
                }
            """.trimIndent(),
        )
        val (runtime, _) = runtime(files)
        runtime.start()
        val tree = runtime.tree!!
        runtime.dispatch(tree.byId("add"))
        val added = tree.byId("added")
        assertEquals("Added row", textContent(added))
        runtime.dispatch(tree.byId("edit"))
        assertEquals("Edited row", textContent(tree.byId("added")))
        assertEquals("18", tree.byId("added").attrs["size"])
        runtime.dispatch(tree.byId("added"))
        assertEquals("clicked", tree.byId("status").value)
        runtime.dispatch(tree.byId("remove"))
        try {
            tree.byId("added")
            fail("expected the node to be gone")
        } catch (_: IllegalStateException) {
            assertEquals("removed", tree.byId("status").value)
        }
    }

    @Test
    fun storageSurvivesBetweenRuns() {
        val backend = MemoryStorageBackend()
        val files = counterFiles + mapOf(
            "app/main.wren" to """
                class App {
                  construct new() {
                    var saved = Storage.get("count")
                    if (saved != null && saved != "") { UI.set("count", saved) }
                  }
                  increment() {
                    var next = (Num.fromString(UI.get("count")) + 1).toString
                    UI.set("count", next)
                    Storage.set("count", next)
                  }
                  decrement() {}
                  greet() {}
                }
            """.trimIndent(),
        )
        val renderer = RecordingRenderer()
        val runtime = MosaicRuntime(
            source = MapAppSource(files),
            appRoot = "",
            platform = FakePlatform(),
            executor = Executor { it.run() },
            engine = engine(),
            storageBackend = backend,
            dispatcher = { it() },
        ).also { it.renderer = renderer }
        runtime.start()
        runtime.dispatch(runtime.tree!!.byId("plus"))
        assertEquals("1", runtime.tree!!.byId("count").value)

        val again = MosaicRuntime(
            source = MapAppSource(files),
            appRoot = "",
            platform = FakePlatform(),
            executor = Executor { it.run() },
            engine = engine(),
            storageBackend = backend,
            dispatcher = { it() },
        ).also { it.renderer = RecordingRenderer() }
        again.start()
        assertEquals("1", again.tree!!.byId("count").value)
    }

    @Test
    fun uiErrorsAreReportedNotSwallowed() {
        val files = counterFiles + mapOf(
            "app/main.wren" to """
                class App {
                  construct new() {}
                  increment() { UI.set("nope", "x") }
                  decrement() {}
                  greet() {}
                }
            """.trimIndent(),
        )
        val (runtime, renderer) = runtime(files)
        runtime.start()
        runtime.dispatch(runtime.tree!!.byId("plus"))
        assertNotNull(renderer.lastError)
        assertEquals(ErrorCodes.UI_ELEMENT_NOT_FOUND, renderer.lastError!!.code)
    }

    @Test
    fun httpGetDeliversTheBodyToTheCallback() {
        val platform = FakePlatform()
        val worker = QueuedExecutor()
        val files = counterFiles + mapOf(
            "app/main.wren" to """
                class App {
                  construct new() {}
                  fetch() { HTTP.get("https://example.com/time", "onTime", "onError") }
                  increment() { fetch() }
                  onTime(body) { UI.set("count", body) }
                  onError(message) { UI.set("count", "error: " + message) }
                  decrement() {}
                  greet() {}
                }
            """.trimIndent(),
        )
        val runtime = MosaicRuntime(
            source = MapAppSource(files),
            appRoot = "",
            platform = platform,
            executor = worker,
            engine = engine(),
            storageBackend = MemoryStorageBackend(),
            dispatcher = { it() },
        ).also { it.renderer = RecordingRenderer() }
        runtime.start()
        runtime.dispatch(runtime.tree!!.byId("plus"))
        worker.drain()
        assertEquals("https://example.com/time", platform.lastHttp)
        assertEquals("""{"dateTime":"2026-12-17T11:19:12+09:00"}""", runtime.tree!!.byId("count").value)
    }

    private fun repoExample(name: String): Map<String, String>? {
        var dir: File? = File(System.getProperty("user.dir")).absoluteFile
        while (dir != null) {
            val candidate = File(dir, "examples/$name")
            if (candidate.isDirectory) return readTree(candidate)
            dir = dir.parentFile
        }
        return null
    }

    private fun readTree(root: File): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        root.walkTopDown().filter { it.isFile }.forEach { file ->
            val rel = file.relativeTo(root).invariantSeparatorsPath
            if (rel.endsWith(".png") || rel.endsWith(".jpg")) return@forEach
            out[rel] = file.readText()
        }
        return out
    }

    @Test
    fun bundledExamplesBootWithTheAndroidRuntime() {
        for (name in listOf("counter", "kit", "http-time", "navigation", "expressive", "showcase", "brand-theme", "dialog", "components")) {
            val files = repoExample(name) ?: continue
            val renderer = RecordingRenderer()
            val runtime = MosaicRuntime(
                source = MapAppSource(files),
                appRoot = "",
                platform = FakePlatform(),
                executor = Executor { it.run() },
                engine = engine(),
                storageBackend = MemoryStorageBackend(),
                dispatcher = { it() },
            ).also { it.renderer = renderer }
            runtime.start()
            assertNotNull("$name should mount a tree", runtime.tree)
        }
    }

    @Test
    fun appLauncherExampleRunsOnTheAndroidHost() {
        val files = repoExample("app-launcher") ?: return
        val platform = FakePlatform(installed = setOf("com.android.settings", "com.google.android.apps.maps"))
        val (runtime, _) = runtime(files, platform)
        runtime.start()
        val tree = runtime.tree!!
        assertEquals("Settings: yes   Chrome: no   Maps: yes", tree.byId("status").value)
        assertTrue(runtime.state.get("packageName") == "This app is dev.mosaicboard.app")
        runtime.dispatch(tree.byId("settings"))
        runtime.dispatch(byHandler(tree, "openMaps"))
        assertTrue(platform.launches.any { it.kind == "package" && it.detail == "com.android.settings" })
        assertFalse(platform.launches.isEmpty())
    }
}
