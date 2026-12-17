package dev.mosaicboard.runtime

import java.io.IOException

/** Reads an app bundle (manifest, screens, assets) from the host. */
interface AppSource {
    fun exists(path: String): Boolean
    /** Reads UTF-8 text; throws [MosaicException] with [missingCode] when absent. */
    fun readText(path: String, missingCode: String, fileLabel: String): String
    /** Reads binary content (images, downloads); null when absent. */
    fun readBytes(path: String): ByteArray?
    /** Child names of a directory, or an empty list. */
    fun list(dir: String): List<String>
}

/** In-memory app bundle, used by unit tests and the browser-style loader. */
class MapAppSource(files: Map<String, *>) : AppSource {
    private val files: Map<String, ByteArray> = files.mapValues { (path, value) ->
        when (value) {
            is ByteArray -> value
            is String -> value.toByteArray(Charsets.UTF_8)
            null -> ByteArray(0)
            else -> throw IllegalArgumentException("Unsupported content for $path: ${value::class.java.name}")
        }
    }

    override fun exists(path: String): Boolean = files.containsKey(PathUtil.normalize(path))

    override fun readText(path: String, missingCode: String, fileLabel: String): String {
        val bytes = files[PathUtil.normalize(path)]
            ?: throw MosaicException(missingCode, "File not found: $fileLabel", file = fileLabel)
        return String(bytes, Charsets.UTF_8)
    }

    override fun readBytes(path: String): ByteArray? = files[PathUtil.normalize(path)]

    override fun list(dir: String): List<String> {
        val prefix = PathUtil.normalize(dir).trimEnd('/').let { if (it.isEmpty()) "" else "$it/" }
        return files.keys.filter { it.startsWith(prefix) }
            .map { it.removePrefix(prefix).substringBefore('/') }
            .distinct()
            .sorted()
    }
}

/** POSIX-ish path handling for app-relative resource names. */
object PathUtil {
    fun normalize(path: String): String {
        val out = ArrayList<String>()
        for (part in path.replace('\\', '/').split('/')) {
            when (part) {
                "", "." -> continue
                ".." -> if (out.isNotEmpty()) out.removeAt(out.size - 1)
                else -> out.add(part)
            }
        }
        return out.joinToString("/")
    }

    /** Resolves a path relative to another path inside the same app bundle. */
    fun resolve(base: String, relative: String): String {
        if (relative.startsWith("/")) return normalize(relative)
        val dir = base.substringBeforeLast('/', "")
        return normalize(if (dir.isEmpty()) relative else "$dir/$relative")
    }

    fun sibling(base: String, relative: String): String {
        val dir = base.substringBeforeLast('/', "")
        return normalize(if (dir.isEmpty()) relative else "$dir/$relative")
    }
}

/** Minimal logging facade so the runtime works without Android's Log. */
class Logger(private val sink: (String, String) -> Unit = { level, message -> println("[$level] $message") }) {
    enum class Level { DEBUG, INFO, WARN, ERROR }

    var level: Level = Level.INFO

    fun setLevel(name: String?) {
        level = when (name?.lowercase()) {
            "debug" -> Level.DEBUG
            "warn" -> Level.WARN
            "error" -> Level.ERROR
            "info" -> Level.INFO
            else -> level
        }
    }

    fun debug(message: String) = log(Level.DEBUG, message)
    fun info(message: String) = log(Level.INFO, message)
    fun warn(message: String) = log(Level.WARN, message)
    fun error(message: String) = log(Level.ERROR, message)

    private fun log(at: Level, message: String) {
        if (at.ordinal >= level.ordinal) sink(at.name, message)
    }
}

/** Synchronous HTTP GET used by HTTP.get (runs off the UI thread). */
interface HttpTransport {
    @Throws(IOException::class)
    fun get(url: String): String
}

/** What an external launch should resolve to. Pure data so it is testable. */
data class IntentSpec(
    val kind: Kind,
    val packageName: String? = null,
    val uri: String? = null,
    val action: String? = null,
) {
    enum class Kind { MAIN, VIEW, ACTION, URI_STRING }
}

/**
 * Policy for launching other Android apps from Wren.
 *
 * The runtime validates the shape of the request and produces an [IntentSpec];
 * the Android layer turns that into a real Intent and resolves it against the
 * package manager. Android 11+ package visibility is declared in the app
 * manifest (<queries>), and an uninstalled or invisible package yields a normal
 * false / error result instead of a crash.
 */
object AppLaunchPolicy {
    private val PACKAGE_NAME = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+$")
    private val URI_SCHEME = Regex("^[A-Za-z][A-Za-z0-9+.-]*:")
    private val ACTION_NAME = Regex("^[A-Za-z][A-Za-z0-9_.]*$")

    fun validatePackage(packageName: String, api: String = "AppLauncher"): String {
        val trimmed = packageName.trim()
        if (!PACKAGE_NAME.matches(trimmed)) {
            throw MosaicException(
                ErrorCodes.UI_API_ERROR,
                "$api: \"$packageName\" is not a valid Android package name (expected something like \"com.example.app\")",
            )
        }
        return trimmed
    }

    fun openPackage(packageName: String): IntentSpec =
        IntentSpec(IntentSpec.Kind.MAIN, packageName = validatePackage(packageName, "AppLauncher.openPackage"))

    fun openIntent(uri: String, packageName: String?): IntentSpec {
        val target = uri.trim()
        if (target.isEmpty()) {
            throw MosaicException(ErrorCodes.UI_API_ERROR, "AppLauncher.openIntent: uri must be a non-empty string")
        }
        val pkg = packageName?.trim()?.takeIf { it.isNotEmpty() }?.let { validatePackage(it, "AppLauncher.openIntent") }
        return when {
            target.startsWith("intent:") -> IntentSpec(IntentSpec.Kind.URI_STRING, pkg, uri = target)
            URI_SCHEME.containsMatchIn(target) -> IntentSpec(IntentSpec.Kind.VIEW, pkg, uri = target)
            ACTION_NAME.matches(target) -> IntentSpec(IntentSpec.Kind.ACTION, pkg, action = target)
            else -> throw MosaicException(
                ErrorCodes.UI_API_ERROR,
                "AppLauncher.openIntent: \"$uri\" is neither an intent: URI, a URI with a scheme, nor an action name",
            )
        }
    }

    /** Location.open(url): http(s) opens the browser, app://<pkg> launches an app. */
    fun openUrl(url: String, newTab: Boolean = false): IntentSpec {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) throw MosaicException(ErrorCodes.UI_API_ERROR, "Location.open: url must be a non-empty string")
        if (trimmed.startsWith("app://")) {
            val pkg = trimmed.removePrefix("app://").substringBefore('/').substringBefore('?')
            return openPackage(pkg)
        }
        if (!URI_SCHEME.containsMatchIn(trimmed)) {
            throw MosaicException(ErrorCodes.UI_API_ERROR, "Location.open: \"$url\" is not an absolute URL")
        }
        return IntentSpec(IntentSpec.Kind.VIEW, uri = trimmed)
    }
}

/** Platform services the runtime needs from the host. */
interface MosaicPlatform {
    val launcher: AppLauncherService
    val http: HttpTransport
    val clipboard: ClipboardService
    val device: DeviceService
    val notifications: NotificationService
    val downloads: DownloadService
    val images: ImageService

    /** Identity used by Location.href/pathname. */
    fun appUrl(): String = "app://mosaicboard/"
}

interface AppLauncherService {
    fun canOpenPackage(packageName: String): Boolean
    fun openPackage(packageName: String)
    fun openIntent(spec: IntentSpec)
    fun packageName(): String
}

interface ClipboardService {
    fun write(text: String)
    fun read(): String
}

interface DeviceService {
    fun batteryJson(): String
    fun networkJson(): String
    fun infoJson(): String
}

interface NotificationService {
    fun permission(): String
    fun requestPermission(onResult: (String) -> Unit)
    fun show(title: String, body: String)
}

interface DownloadService {
    fun saveText(filename: String, content: String, mimeType: String?): String?
    fun saveUrl(url: String, filename: String?): String?
}

interface ImageService {
    /** Loads an app-relative image (png/jpg/gif/webp) for the renderer. */
    fun load(path: String): Any?
}

/** A platform where every service fails loudly: used by tests and headless runs. */
class HeadlessPlatform(
    private val httpTransport: HttpTransport = object : HttpTransport {
        override fun get(url: String): String = throw IOException("HTTP is not available in this host")
    },
) : MosaicPlatform {
    override val launcher: AppLauncherService = object : AppLauncherService {
        override fun canOpenPackage(packageName: String): Boolean = false
        override fun openPackage(packageName: String) = throw unsupported("AppLauncher.openPackage")
        override fun openIntent(spec: IntentSpec) = throw unsupported("AppLauncher.openIntent")
        override fun packageName(): String = "dev.mosaicboard.app"
    }
    override val http: HttpTransport = httpTransport
    override val clipboard: ClipboardService = object : ClipboardService {
        override fun write(text: String) = throw unsupported("Clipboard.writeText")
        override fun read(): String = throw unsupported("Clipboard.readText")
    }
    override val device: DeviceService = object : DeviceService {
        override fun batteryJson() = """{"supported":false,"level":null,"charging":null,"chargingTime":null,"dischargingTime":null}"""
        override fun networkJson() = """{"online":true,"effectiveType":"unknown","downlink":null,"rtt":null,"saveData":false,"type":"unknown"}"""
        override fun infoJson() = """{"userAgent":"mosaicboard","platform":"android","language":"en","screenWidth":0,"screenHeight":0,"viewportWidth":0,"viewportHeight":0,"devicePixelRatio":1,"timezone":"UTC"}"""
    }
    override val notifications: NotificationService = object : NotificationService {
        override fun permission(): String = "unsupported"
        override fun requestPermission(onResult: (String) -> Unit) = onResult("unsupported")
        override fun show(title: String, body: String) = throw unsupported("Notify.show")
    }
    override val downloads: DownloadService = object : DownloadService {
        override fun saveText(filename: String, content: String, mimeType: String?): String? = null
        override fun saveUrl(url: String, filename: String?): String? = null
    }
    override val images: ImageService = object : ImageService {
        override fun load(path: String): Any? = null
    }

    private fun unsupported(api: String) = MosaicException(ErrorCodes.UI_API_ERROR, "$api is not supported on this host")
}
