package dev.mosaicboard.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** Exercises the real Wren VM (WebAssembly) through the Chicory host. */
class WrenEngineTest {

    private class FakeHost : WrenHost {
        val values = LinkedHashMap<String, String>()
        val calls = ArrayList<String>()
        var canOpen = true
        var locale = "en"
        val storage = LinkedHashMap<String, String>()
        var lastWeb: List<String> = emptyList()
        val webCalls = ArrayList<List<String>>()

        override fun uiSet(id: String, value: String, kind: String) {
            if (id == "missing") throw MosaicException(ErrorCodes.UI_ELEMENT_NOT_FOUND, "UI.set: no element or state named 'missing'")
            values[id] = value
            calls.add("set:$id=$value:$kind")
        }

        override fun uiGet(id: String): String = values[id] ?: ""
        override fun uiShow(id: String) { calls.add("show:$id") }
        override fun uiHide(id: String) { calls.add("hide:$id") }
        override fun uiNavigate(screen: String) { calls.add("navigate:$screen") }
        override fun uiBack() { calls.add("back") }
        override fun uiCanBack(): Boolean = true
        override fun uiAlert(message: String) { calls.add("alert:$message") }
        override fun uiLog(message: String) { calls.add("log:$message") }
        override fun uiToast(message: String, action: String) { calls.add("toast:$message:$action") }

        override fun storageSet(key: String, value: String, kind: String) { storage[key] = value }
        override fun storageGet(key: String): String? = storage[key]
        override fun storageRemove(key: String) { storage.remove(key) }
        override fun storageClear() { storage.clear() }

        override fun i18nLocale(): String = locale
        override fun i18nSetLocale(locale: String) { this.locale = locale }
        override fun i18nT(key: String): String = "t:$key"
        override fun i18nHas(key: String): Boolean = key == "known"

        override fun http(url: String, onSuccess: String, onError: String) { calls.add("http:$url:$onSuccess:$onError") }

        override fun web(op: Int, a: String, b: String, c: String, d: String, e: String): Any? {
            lastWeb = listOf(op.toString(), a, b, c, d, e)
            webCalls.add(lastWeb)
            return when (op) {
                41 -> canOpen
                43 -> "dev.mosaicboard.app"
                else -> null
            }
        }
    }

    private fun engine(): WrenEngine {
        val bytes = javaClass.classLoader!!.getResourceAsStream(WrenEngine.WASM_RESOURCE)
            ?: error("Wren wasm resource is missing; wren/build.sh (MB_ANDROID=1) stages it")
        return WrenEngine(bytes.use { it.readBytes() })
    }

    private fun boot(host: FakeHost, app: String): WrenEngine {
        val engine = engine()
        engine.host = host
        engine.init()
        engine.interpret("main", WrenPrelude.SOURCE, "UI prelude")
        engine.interpret(
            "main",
            """
            class App {
              construct new() {}
              $app
            }
            """.trimIndent(),
            "main.wren",
        )
        engine.instantiate("App")
        return engine
    }

    @Test
    fun runsWrenAndCallsTheUiApi() {
        val host = FakeHost()
        val engine = boot(
            host,
            """
            greet() {
              var name = UI.get("username")
              UI.set("greeting", "Hello, " + name + "!")
              UI.log("greeted " + name)
              UI.show("panel")
              UI.toast("Saved", "undo")
            }
            """.trimIndent(),
        )
        host.values["username"] = "Sena"
        engine.callApp("greet")
        assertEquals("Hello, Sena!", host.values["greeting"])
        assertTrue(host.calls.contains("log:greeted Sena"))
        assertTrue(host.calls.contains("show:panel"))
        assertTrue(host.calls.contains("toast:Saved:undo"))
    }

    @Test
    fun numbersBooleansAndStorageRoundTrip() {
        val host = FakeHost()
        val engine = boot(
            host,
            """
            count() {
              UI.set("count", 42)
              UI.set("flag", true)
              Storage.set("token", "abc")
              UI.set("stored", Storage.get("token"))
              UI.set("hasKey", I18n.has("known"))
            }
            """.trimIndent(),
        )
        engine.callApp("count")
        assertEquals("42", host.values["count"])
        assertEquals("true", host.values["flag"])
        assertEquals("abc", host.storage["token"])
        assertEquals("abc", host.values["stored"])
        assertEquals("true", host.values["hasKey"])
    }

    @Test
    fun appLauncherIsBoundInTheAndroidModule() {
        val host = FakeHost()
        val engine = boot(
            host,
            """
            launch() {
              var installed = AppLauncher.canOpenPackage("com.android.settings")
              UI.set("installed", installed ? "yes" : "no")
              if (installed) {
                AppLauncher.openPackage("com.android.settings")
              }
              AppLauncher.openIntent("geo:1,2", "com.google.android.apps.maps")
              UI.set("pkg", AppLauncher.packageName())
            }
            """.trimIndent(),
        )
        engine.callApp("launch")
        assertEquals("yes", host.values["installed"])
        assertEquals("dev.mosaicboard.app", host.values["pkg"])
        assertTrue(host.webCalls.any { it[0] == "40" && it[1] == "com.android.settings" })
        assertTrue(host.webCalls.any { it[0] == "42" && it[1] == "geo:1,2" && it[2] == "com.google.android.apps.maps" })
        assertEquals("43", host.lastWeb[0])

        host.canOpen = false
        engine.callApp("launch")
        assertEquals("no", host.values["installed"])
    }

    @Test
    fun errorsFromTheHostReachWrenAsStructuredApiErrors() {
        val host = FakeHost()
        val engine = boot(
            host,
            """
            broken() {
              UI.set("missing", "x")
            }
            """.trimIndent(),
        )
        try {
            engine.callApp("broken")
            fail("expected the UI API error to surface")
        } catch (err: MosaicException) {
            assertEquals(ErrorCodes.UI_ELEMENT_NOT_FOUND, err.code)
            assertTrue(err.message.contains("no element or state named 'missing'"))
        }
    }

    @Test
    fun compileErrorsCarryTheLine() {
        val engine = engine()
        engine.host = FakeHost()
        engine.init()
        engine.interpret("main", WrenPrelude.SOURCE, "UI prelude")
        try {
            engine.interpret("main", "class App {\n  construct new() {\n    this is not wren\n  }\n}", "main.wren")
            fail("expected a compile error")
        } catch (err: MosaicException) {
            assertEquals(ErrorCodes.WREN_COMPILE_ERROR, err.code)
            assertEquals("main.wren", err.file)
            assertTrue("expected a line number", (err.line ?: 0) >= 3)
        }
    }

    @Test
    fun hasAppMethodDistinguishesCallbacks() {
        val engine = boot(FakeHost(), "ping() {}\nonPing(body) {}")
        assertTrue(engine.hasAppMethod("ping()"))
        assertTrue(engine.hasAppMethod("onPing(_)"))
        assertFalse(engine.hasAppMethod("nope()"))
    }
}
