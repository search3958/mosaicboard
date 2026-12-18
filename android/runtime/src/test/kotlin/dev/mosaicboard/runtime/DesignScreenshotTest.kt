package dev.mosaicboard.runtime

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream
import java.time.Duration
import java.util.concurrent.Executor

/**
 * Renders the mounted tree off-device and writes a PNG per screen.
 *
 * This environment has no Android emulator (no `/dev/kvm`, no system image in the
 * SDK), so a Robolectric host is the only way to see what the Compose renderer
 * actually paints. It lays the real tree out at phone size on Robolectric's native
 * graphics backend and draws it into a bitmap; the images land in
 * `reports/mosaicboard-android-design/` and are the Android side of the comparison
 * with the Web renderer.
 *
 * What the captures are good for: geometry, colours, radii, type scale, dividers,
 * spacing. What they are not: elevation shadows are drawn by the platform's
 * RenderNode and `Modifier.blur` needs Android 12+, so shadow weight and the blur
 * moments are only indicative here.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w412dp-h915dp-xhdpi")
class DesignScreenshotTest {

    private class QuietPlatform : MosaicPlatform {
        override val launcher = object : AppLauncherService {
            override fun canOpenPackage(packageName: String): Boolean = false
            override fun openPackage(packageName: String) {}
            override fun openIntent(spec: IntentSpec) {}
            override fun packageName(): String = "dev.mosaicboard.app"
        }
        override val http = object : HttpTransport {
            override fun get(url: String): String = "{}"
        }
        override val clipboard = object : ClipboardService {
            override fun write(text: String) {}
            override fun read(): String = ""
        }
        override val device = object : DeviceService {
            override fun batteryJson() = """{"supported":true,"level":0.8,"charging":false}"""
            override fun networkJson() = """{"online":true,"type":"wifi"}"""
            override fun infoJson() = """{"platform":"android"}"""
        }
        override val notifications = object : NotificationService {
            override fun permission() = "granted"
            override fun requestPermission(onResult: (String) -> Unit) = onResult("granted")
            override fun show(title: String, body: String) {}
        }
        override val downloads = object : DownloadService {
            override fun saveText(filename: String, content: String, mimeType: String?): String = "/tmp/$filename"
            override fun saveUrl(url: String, filename: String?): String? = null
        }
        override val images = object : ImageService {
            override fun load(path: String): Any? = null
        }
    }

    private fun engine(): WrenEngine {
        val bytes = javaClass.classLoader!!.getResourceAsStream(WrenEngine.WASM_RESOURCE)!!
        return WrenEngine(bytes.use { it.readBytes() })
    }

    /** The mounted renderer for a set of UI/Wren files, started on a direct executor. */
    private fun mount(files: Map<String, String>): Pair<MosaicRuntime, ComposeRenderer> {
        val renderer = ComposeRenderer()
        val runtime = MosaicRuntime(
            source = MapAppSource(files),
            appRoot = "",
            platform = QuietPlatform(),
            executor = Executor { it.run() },
            engine = engine(),
            storageBackend = MemoryStorageBackend(),
            dispatcher = { it() },
        )
        runtime.renderer = renderer
        runtime.start()
        return runtime to renderer
    }

    /**
     * Mounts the tree in an activity, plays the entrance animations frame by frame
     * (the software host only runs frames when the looper is idled) and writes the
     * frame to `reports/mosaicboard-android-design/<name>.png`.
     */
    private fun shoot(
        name: String,
        files: Map<String, String>,
        playMs: Long = 1_200,
        prepare: (MosaicRuntime, ComposeRenderer) -> Unit = { _, _ -> },
    ) {
        val (runtime, renderer) = mount(files)
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        val activity = controller.get()
        prepare(runtime, renderer)
        activity.setContent { MosaicHost(runtime, renderer) }
        playFrames(playMs)

        // `android.R.id.content` is the app area: the decor's title bar is the host's,
        // not the renderer's, and must not appear in a screenshot of the app.
        val view = activity.findViewById<android.view.View>(android.R.id.content)
        val width = if (view.width > 0) view.width else 824
        val height = if (view.height > 0) view.height else 1830
        if (view.width == 0 || view.height == 0) {
            view.measure(
                android.view.View.MeasureSpec.makeMeasureSpec(width, android.view.View.MeasureSpec.EXACTLY),
                android.view.View.MeasureSpec.makeMeasureSpec(height, android.view.View.MeasureSpec.EXACTLY),
            )
            view.layout(0, 0, width, height)
            playFrames(300)
        }
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))

        // A checkout of this repository next to the workspace `reports/` folder writes
        // there; anywhere else (CI) the captures stay in the module's build output.
        val root = generateSequence(File(System.getProperty("user.dir")).absoluteFile) { it.parentFile }
            .firstOrNull { File(it, "reports").isDirectory }
        val dir = if (root != null) {
            File(root, "reports/mosaicboard-android-design")
        } else {
            File(System.getProperty("user.dir"), "build/screenshots")
        }
        dir.mkdirs()
        FileOutputStream(File(dir, "$name.png")).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        controller.pause().stop().destroy()
    }

    /** Runs the main looper for [ms] in 16ms steps so Compose's animations advance. */
    private fun playFrames(ms: Long) {
        val looper = shadowOf(Looper.getMainLooper())
        repeat((ms / 16).toInt()) { looper.idleFor(Duration.ofMillis(16)) }
    }

    private val kitUi = """
        <window title="Kit">
          <column>
            <toolbar title="Kit">
              <button variant="text" icon="search">Search</button>
            </toolbar>
            <card>
              <text size="20">Every surface</text>
              <row>
                <button>Filled</button>
                <button variant="tonal">Tonal</button>
                <button variant="outlined">Outlined</button>
                <button variant="text">Text</button>
              </row>
              <row>
                <chip selected="true">Selected</chip>
                <chip icon="star">Chip</chip>
                <badge>12 new</badge>
              </row>
              <input placeholder="Name" caret="smooth"/>
              <textarea placeholder="Notes" rows="3"/>
              <select bind="size">
                <option value="s">Small</option>
                <option value="m" selected="true">Medium</option>
                <option value="l">Large</option>
              </select>
              <checkbox checked="true">Remember me</checkbox>
              <switch checked="true">Notifications</switch>
              <progress value="60"/>
            </card>
            <list>
              <list-item icon="folder" value="12 files">Documents</list-item>
              <list-item icon="person" value="3 people">People</list-item>
            </list>
            <list sortable="true">
              <list-item value="a">First row</list-item>
              <list-item value="b">Second row</list-item>
              <list-item value="c">Third row</list-item>
            </list>
            <accordion>
              <accordion-item title="Details">
                <text>Accordion body text.</text>
              </accordion-item>
            </accordion>
            <chat-bubble side="received" author="Mina" time="09:41">Received bubble</chat-bubble>
            <chat-bubble side="sent" time="09:42">Sent bubble</chat-bubble>
            <tabs>
              <tab value="a" icon="home">Home</tab>
              <tab value="b" icon="settings">Settings</tab>
            </tabs>
            <divider/>
            <text>Body copy at the stylesheet's 15px with 1.5 line height.</text>
          </column>
          <bottom-nav>
            <bottom-nav-item value="a" label="Home" icon="home"/>
            <bottom-nav-item value="b" label="Search" icon="search"/>
            <bottom-nav-item value="c" label="Settings" icon="settings"/>
          </bottom-nav>
          <fab icon="add"/>
        </window>
    """.trimIndent()

    private val kitWren = """
        class App {
          construct new() {
            _size = "m"
          }
        }
    """.trimIndent()

    private fun kitFiles(extra: Map<String, String> = emptyMap()): Map<String, String> = mapOf(
        "manifest.json" to """
            {"name":"Kit","version":"1.0.0",
             "entry":{"ui":"app/main.ui","wren":"app/main.wren"},
             "theme":{"primary":"#449966"},
             "transition":"smooth"}
        """.trimIndent(),
        "app/main.ui" to kitUi,
        "app/main.wren" to kitWren,
    ) + extra

    @Test
    fun rendersTheComponentScreen() {
        shoot("01-components", kitFiles())
    }

    @Test
    fun rendersTheAlertOnly() {
        shoot("02-alert", kitFiles()) { _, renderer ->
            renderer.showAlert("This action cannot be undone.")
        }
    }

    @Test
    fun rendersTheBottomSheet() {
        shoot(
            "03-sheet",
            mapOf(
                "manifest.json" to """{"name":"Sheet","version":"1.0.0","entry":{"ui":"app/main.ui","wren":"app/main.wren"},"transition":"smooth"}""",
                "app/main.ui" to """
                    <window title="Sheet">
                      <column>
                        <text size="20">Behind the sheet</text>
                        <card><text>Sheet content lives over the screen.</text></card>
                      </column>
                      <bottom-sheet title="Filters" open="true">
                        <text>Pick what to show.</text>
                        <row>
                          <chip selected="true">Unread</chip>
                          <chip>Starred</chip>
                        </row>
                        <button>Apply</button>
                      </bottom-sheet>
                    </window>
                """.trimIndent(),
                "app/main.wren" to "class App {\n  construct new() {}\n}",
            ),
        )
    }

    @Test
    fun rendersTheDrawer() {
        shoot(
            "04-drawer",
            mapOf(
                "manifest.json" to """{"name":"Drawer","version":"1.0.0","entry":{"ui":"app/main.ui","wren":"app/main.wren"},"transition":"smooth"}""",
                "app/main.ui" to """
                    <window title="Drawer">
                      <column><text size="20">Behind the drawer</text></column>
                      <sidebar open="true">
                        <text size="18">Workspace</text>
                        <list>
                          <list-item icon="home">Overview</list-item>
                          <list-item icon="folder">Projects</list-item>
                        </list>
                        <divider/>
                        <button variant="text" icon="settings">Settings</button>
                      </sidebar>
                    </window>
                """.trimIndent(),
                "app/main.wren" to "class App {\n  construct new() {}\n}",
            ),
        )
    }
}
