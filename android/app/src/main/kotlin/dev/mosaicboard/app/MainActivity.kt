package dev.mosaicboard.app

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.mosaicboard.runtime.AndroidPlatform
import dev.mosaicboard.runtime.AssetAppSource
import dev.mosaicboard.runtime.ComposeRenderer
import dev.mosaicboard.runtime.Logger
import dev.mosaicboard.runtime.Manifest
import dev.mosaicboard.runtime.MosaicException
import dev.mosaicboard.runtime.MosaicHost
import dev.mosaicboard.runtime.MosaicRuntime
import dev.mosaicboard.runtime.PreferencesStorageBackend
import dev.mosaicboard.runtime.WrenEngine
import java.util.concurrent.Executors

/**
 * The Android host for mosaicboard apps.
 *
 * The APK ships the repository's `examples/` folder as assets, so every example
 * (counter, kit, http-time, navigation, expressive, platform-dom, app-launcher…)
 * runs on the device exactly as it runs in the browser. Pick one from the list
 * to start it; each app gets its own Wren VM, state store and storage namespace.
 */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = dev.mosaicboard.runtime.MosaicTheme.scheme(null)) {
                Surface(Modifier.fillMaxSize()) {
                    DemoApp(assets = AssetAppSource(assets), storage = PreferencesStorageBackend(
                        getSharedPreferences("mosaicboard", MODE_PRIVATE),
                    ))
                }
            }
        }
    }
}

private data class AppEntry(val id: String, val name: String, val description: String)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DemoApp(assets: AssetAppSource, storage: PreferencesStorageBackend) {
    val apps = remember { loadApps(assets) }
    var selected by remember { mutableStateOf<AppEntry?>(null) }
    val current = selected
    if (current == null) {
        Scaffold(
            topBar = {
                TopAppBar(title = { Text("mosaicboard", fontWeight = FontWeight.SemiBold) })
            },
        ) { inner ->
            LazyColumn(Modifier.padding(inner).fillMaxSize()) {
                items(apps) { entry ->
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clickable { selected = entry }
                            .padding(horizontal = 20.dp, vertical = 14.dp),
                    ) {
                        Text(entry.name, fontSize = 17.sp, fontWeight = FontWeight.Medium)
                        Text(
                            entry.description,
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
            }
        }
        return
    }

    MosaicAppScreen(
        entry = current,
        assets = assets,
        storage = storage,
        onExit = { selected = null },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MosaicAppScreen(
    entry: AppEntry,
    assets: AssetAppSource,
    storage: PreferencesStorageBackend,
    onExit: () -> Unit,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val renderer = remember(entry.id) { ComposeRenderer() }
    val runtime = remember(entry.id) {
        val executor = Executors.newSingleThreadExecutor()
        val main = Handler(Looper.getMainLooper())
        MosaicRuntime(
            source = assets,
            appRoot = entry.id,
            platform = AndroidPlatform(context, assets, entry.id),
            logger = Logger { level, message -> Log.println(level.toLogPriority(), "mosaicboard/${entry.id}", message) },
            engine = WrenEngine.fromBundledModule(onOutput = { Log.i("mosaicboard/${entry.id}", it) }),
            dispatcher = { block -> main.post(block) },
            executor = executor,
            storageBackend = storage,
            preferredLanguages = java.util.Locale.getDefault().let { listOf(it.toLanguageTag(), it.language) },
        ).also { it.renderer = renderer }
    }
    var failure by remember(entry.id) { mutableStateOf<MosaicException?>(null) }
    var loading by remember(entry.id) { mutableStateOf(true) }

    LaunchedEffect(entry.id) {
        try {
            // Parsing, validation and Wren compilation are blocking work: keep
            // them off the main thread so the first frame stays responsive.
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { runtime.start() }
        } catch (err: Throwable) {
            val mosaic = if (err is MosaicException) err else MosaicException("RUNTIME_NOT_STARTED", err.message ?: err.toString())
            failure = mosaic
            Log.e("mosaicboard/${entry.id}", mosaic.describe(), err)
        } finally {
            loading = false
        }
    }

    DisposableEffect(entry.id) {
        onDispose { runtime.stop() }
    }

    BackHandler(enabled = true) {
        if (runtime.canBack) runtime.requestBack() else onExit()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(entry.name) },
                navigationIcon = {
                    IconButton(onClick = onExit) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back to apps")
                    }
                },
            )
        },
    ) { inner ->
        Box(Modifier.padding(inner).fillMaxSize()) {
            when {
                failure != null -> ErrorPanel(failure!!)
                loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                else -> MosaicHost(runtime, renderer)
            }
        }
    }
}

@Composable
private fun ErrorPanel(error: MosaicException) {
    Column(
        Modifier.fillMaxSize().padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("The app stopped", fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
        Text(error.describe(), fontSize = 13.sp, color = MaterialTheme.colorScheme.error)
    }
}

/** Lists the asset folders that contain a manifest.json. */
private fun loadApps(assets: AssetAppSource): List<AppEntry> {
    val out = ArrayList<AppEntry>()
    for (name in assets.list("")) {
        if (!assets.exists("$name/manifest.json")) continue
        val manifest = try {
            Manifest.parse(
                assets.readText("$name/manifest.json", "MANIFEST_NOT_FOUND", "manifest.json"),
                "manifest.json",
            )
        } catch (_: Throwable) {
            continue
        }
        out.add(AppEntry(name, manifest.name, manifest.description ?: ""))
    }
    return out.sortedBy { it.name.lowercase() }
}

private fun String.toLogPriority(): Int = when (this.uppercase()) {
    "DEBUG" -> Log.DEBUG
    "WARN" -> Log.WARN
    "ERROR" -> Log.ERROR
    else -> Log.INFO
}
