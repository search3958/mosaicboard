package dev.mosaicboard.runtime

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.BatteryAlert
import androidx.compose.material.icons.filled.BatteryFull
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material.icons.outlined.Circle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ElevatedButton
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Renderer host state: the runtime calls [invalidate] whenever the tree changed,
 * and the Compose tree re-reads the nodes on the next frame.
 */
class ComposeRenderer : UiRendererHost {
    var revision by mutableIntStateOf(0)
        private set
    var alertMessage by mutableStateOf<String?>(null)
    var toastMessage by mutableStateOf<String?>(null)
    var toastActionLabel by mutableStateOf<String?>(null)
    var lastError by mutableStateOf<MosaicException?>(null)

    private var toastAction: (() -> Unit)? = null

    override fun invalidate() {
        revision++
    }

    override fun showAlert(message: String) {
        alertMessage = message
    }

    override fun showToast(message: String, actionLabel: String?, onAction: (() -> Unit)?) {
        toastMessage = message
        toastActionLabel = actionLabel
        toastAction = onAction
    }

    override fun showError(error: MosaicException) {
        lastError = error
    }

    fun consumeToast() {
        toastMessage = null
        toastActionLabel = null
        toastAction = null
    }

    fun runToastAction() {
        val action = toastAction
        consumeToast()
        action?.invoke()
    }
}

/**
 * Renders the mounted mosaicboard tree with Jetpack Compose + Material 3.
 * Every component of the UI language maps to a Material 3 widget; nothing in
 * the markup can set a radius or a raw colour, so the app always looks native.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun MosaicHost(runtime: MosaicRuntime, renderer: ComposeRenderer, modifier: Modifier = Modifier) {
    // Reading the revision re-runs the whole tree when the runtime says it changed.
    @Suppress("UNUSED_VARIABLE") val revision = renderer.revision
    val root = runtime.tree
    val primary = root?.attrs?.get("primary") ?: runtime.manifest?.themePrimary
    val scheme = remember(primary) { MosaicTheme.scheme(primary) }
    val snackbar = remember { SnackbarHostState() }

    MaterialTheme(colorScheme = scheme) {
        Surface(modifier.fillMaxSize()) {
            if (root == null) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            } else {
                Window(root, runtime, renderer, snackbar)
            }
        }

        val alert = renderer.alertMessage
        if (alert != null) {
            AlertDialog(
                onDismissRequest = { renderer.alertMessage = null },
                confirmButton = {
                    TextButton(onClick = { renderer.alertMessage = null }) { Text("OK") }
                },
                text = { Text(alert) },
            )
        }

        val toast = renderer.toastMessage
        LaunchedEffect(toast) {
            if (toast != null) {
                val result = snackbar.showSnackbar(
                    message = toast,
                    actionLabel = renderer.toastActionLabel,
                    withDismissAction = true,
                )
                if (result == androidx.compose.material3.SnackbarResult.ActionPerformed) renderer.runToastAction()
                else renderer.consumeToast()
            }
        }
        val error = renderer.lastError
        LaunchedEffect(error) {
            if (error != null) {
                snackbar.showSnackbar(error.describe())
                renderer.lastError = null
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun Window(root: UiElement, runtime: MosaicRuntime, renderer: ComposeRenderer, snackbar: SnackbarHostState) {
    val title = root.attrs["title"]?.let { runtime.i18n.translate(it) } ?: runtime.manifest?.name ?: ""
    val backMode = root.attrs["back"] ?: "auto"
    val showBack = when (backMode) {
        "true" -> true
        "false" -> false
        else -> runtime.canBack
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title, fontWeight = FontWeight.SemiBold) },
                navigationIcon = {
                    if (showBack) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                            modifier = Modifier.clickable { runtime.requestBack() }.padding(8.dp),
                        )
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { inner ->
        Column(
            Modifier
                .padding(inner)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            for (child in root.children) {
                if (child is UiElement) RenderNode(child, runtime, renderer)
            }
        }
    }
}

// --- helpers -------------------------------------------------------------------------

private fun UiElement.dpAttr(name: String): androidx.compose.ui.unit.Dp =
    attrs[name]?.toFloatOrNull()?.dp ?: 0.dp

private fun UiElement.sp(value: Float): androidx.compose.ui.unit.TextUnit = value.sp

private fun UiElement.fontSize(default: Float): androidx.compose.ui.unit.TextUnit =
    attrs["size"]?.toFloatOrNull()?.sp ?: default.sp

private fun label(node: UiElement, runtime: MosaicRuntime): String = when {
    node.value is String && node.value != "" -> node.value as String
    else -> textContent(node)
}

private fun paddingFor(node: UiElement, default: Float = 0f): androidx.compose.ui.unit.Dp =
    node.attrs["padding"]?.toFloatOrNull()?.dp ?: default.dp

private fun spacingFor(node: UiElement, default: Float = 0f): androidx.compose.ui.unit.Dp =
    node.attrs["spacing"]?.toFloatOrNull()?.dp ?: default.dp

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RenderChildren(node: UiElement, runtime: MosaicRuntime, renderer: ComposeRenderer) {
    for (child in node.children) {
        if (child is UiElement) RenderNode(child, runtime, renderer)
    }
}

@Composable
private fun iconFor(name: String?): ImageVector = when (name) {
    "add", "max" -> Icons.Filled.Add
    "remove", "min" -> Icons.Filled.Remove
    "back" -> Icons.AutoMirrored.Filled.ArrowBack
    "search" -> Icons.Filled.Search
    "settings" -> Icons.Filled.Settings
    "star", "favorite" -> Icons.Filled.Star
    "favorite_border" -> Icons.Filled.Favorite
    "send" -> Icons.AutoMirrored.Outlined.Send
    "folder" -> Icons.Filled.Folder
    "person" -> Icons.Filled.Person
    "battery_3", "battery_4", "battery_5" -> Icons.Filled.BatteryFull
    "battery_alert" -> Icons.Filled.BatteryAlert
    "delete" -> Icons.Filled.Delete
    "delete_forever" -> Icons.Filled.Delete
    "download" -> Icons.Filled.Download
    "upload" -> Icons.Filled.Upload
    "done" -> Icons.Filled.Check
    "close" -> Icons.Filled.Close
    "menu" -> Icons.Filled.Menu
    "more", "dropdown" -> Icons.Filled.ArrowDropDown
    "down" -> Icons.Filled.KeyboardArrowDown
    "up" -> Icons.Filled.KeyboardArrowUp
    "home", "home_classic" -> Icons.Filled.Home
    "info" -> Icons.Filled.Info
    "lock" -> Icons.Filled.Lock
    "refresh" -> Icons.Filled.Refresh
    "play" -> Icons.Filled.PlayArrow
    "copy" -> Icons.Filled.ContentCopy
    "paste" -> Icons.Filled.ContentPaste
    "flag" -> Icons.Filled.Flag
    "build" -> Icons.Filled.Build
    else -> Icons.Outlined.Circle
}

// --- components ----------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun RenderNode(node: UiElement, runtime: MosaicRuntime, renderer: ComposeRenderer) {
    if (!node.visible && node.tag !in setOf("accordion-item", "sidebar", "bottom-sheet")) return
    val click = Modifier.clickable(enabled = !node.disabled) { runtime.requestDispatch(node, "click") }

    when (node.tag) {
        "column" -> Column(
            Modifier
                .padding(paddingFor(node))
                .let { if (node.attrs.containsKey("width")) it.width(node.dpAttr("width")) else it }
                .let { if (node.attrs.containsKey("height")) it.height(node.dpAttr("height")) else it },
            verticalArrangement = Arrangement.spacedBy(spacingFor(node)),
        ) { RenderChildren(node, runtime, renderer) }

        "row" -> Row(
            Modifier
                .padding(paddingFor(node))
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(spacingFor(node)),
            verticalAlignment = Alignment.CenterVertically,
        ) { RenderChildren(node, runtime, renderer) }

        "scroll" -> Column(
            Modifier
                .padding(paddingFor(node))
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(spacingFor(node)),
        ) { RenderChildren(node, runtime, renderer) }

        "frame" -> Box(Modifier.padding(paddingFor(node))) { RenderChildren(node, runtime, renderer) }

        "card" -> Card(
            Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        ) {
            Column(
                Modifier.padding(paddingFor(node, 16f)),
                verticalArrangement = Arrangement.spacedBy(spacingFor(node, 8f)),
            ) { RenderChildren(node, runtime, renderer) }
        }

        "grid" -> {
            val columns = node.attrs["columns"]?.toIntOrNull() ?: 2
            Column(verticalArrangement = Arrangement.spacedBy(spacingFor(node, 8f))) {
                for (row in node.childElements.chunked(columns)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(spacingFor(node, 8f))) {
                        for (cell in row) {
                            Box(Modifier.weight(1f)) { RenderNode(cell, runtime, renderer) }
                        }
                        repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }

        "divider" -> HorizontalDivider(
            Modifier
                .let { if (node.attrs.containsKey("width")) it.width(node.dpAttr("width")) else it.fillMaxWidth() }
                .let { if (node.attrs.containsKey("height")) it.height(node.dpAttr("height")) else it },
            color = MaterialTheme.colorScheme.outlineVariant,
        )

        "space" -> Spacer(
            Modifier
                .let { if (node.attrs.containsKey("height")) it.height(node.dpAttr("height")) else it.height(8.dp) }
                .let { if (node.attrs.containsKey("width")) it.width(node.dpAttr("width")) else it },
        )

        "embed" -> Column(verticalArrangement = Arrangement.spacedBy(spacingFor(node))) {
            RenderChildren(node, runtime, renderer)
        }

        "text" -> Text(
            label(node, runtime),
            fontSize = node.fontSize(15f),
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier
                .let { if (node.attrs.containsKey("width")) it.width(node.dpAttr("width")) else it },
        )

        "badge" -> Surface(
            color = MaterialTheme.colorScheme.primaryContainer,
            shape = RoundedCornerShape(50),
        ) {
            Text(
                label(node, runtime),
                fontSize = node.fontSize(12f),
                color = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
            )
        }

        "image" -> {
            val src = node.attrs["src"] ?: ""
            val bitmap = remember(src, renderer.revision) { runtime.resolveImage(src) as? android.graphics.Bitmap }
            if (bitmap != null) {
                Image(
                    bitmap.asImageBitmap(),
                    contentDescription = null,
                    modifier = Modifier
                        .let { if (node.attrs.containsKey("width")) it.width(node.dpAttr("width")) else it.fillMaxWidth() }
                        .let { if (node.attrs.containsKey("height")) it.height(node.dpAttr("height")) else it },
                )
            } else {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(node.attrs["height"]?.toFloatOrNull()?.dp ?: 120.dp)
                        .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(12.dp)),
                    contentAlignment = Alignment.Center,
                ) { Text(src, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        }

        "button" -> ButtonBox(node, runtime, click)
        "button-group" -> FlowRow(
            horizontalArrangement = Arrangement.spacedBy(spacingFor(node, 8f)),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.padding(paddingFor(node)),
        ) { RenderChildren(node, runtime, renderer) }

        "chip" -> FilterChip(
            selected = node.selected,
            onClick = { runtime.requestDispatch(node, "click") },
            label = { Text(label(node, runtime), fontSize = node.fontSize(13f)) },
            leadingIcon = node.attrs["icon"]?.let { name -> { Icon(iconFor(name), contentDescription = null, Modifier.size(16.dp)) } },
        )

        "input" -> TextFieldBox(node, runtime, singleLine = true)
        "textarea" -> TextFieldBox(node, runtime, singleLine = false)

        "checkbox" -> Row(verticalAlignment = Alignment.CenterVertically, modifier = click) {
            Checkbox(
                checked = node.value == true,
                onCheckedChange = { runtime.handleChange(node, it) },
                enabled = !node.disabled,
            )
            Text(label(node, runtime), fontSize = node.fontSize(14f))
        }

        "switch" -> Row(verticalAlignment = Alignment.CenterVertically, modifier = click) {
            Switch(
                checked = node.value == true,
                onCheckedChange = { runtime.handleChange(node, it) },
                enabled = !node.disabled,
            )
            Text(label(node, runtime), fontSize = node.fontSize(14f))
        }

        "radio-group" -> Column(verticalArrangement = Arrangement.spacedBy(spacingFor(node, 2f))) {
            val selected = node.value as? String ?: ""
            for (radio in node.childElements.filter { it.tag == "radio" }) {
                val value = radio.attrs["value"] ?: ""
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.clickable {
                        runtime.handleChange(node, value)
                        runtime.requestDispatch(node, "change")
                    },
                ) {
                    RadioButton(selected = selected == value, onClick = {
                        runtime.handleChange(node, value)
                        runtime.requestDispatch(node, "change")
                    })
                    Text(label(radio, runtime), fontSize = radio.fontSize(14f))
                }
            }
        }

        "radio" -> Unit // rendered by its <radio-group> parent

        "slider" -> SliderBox(node, runtime)

        "select" -> SelectBox(node, runtime)

        "option" -> Unit // rendered by its <select> parent

        "progress" -> {
            val max = node.attrs["max"]?.toDoubleOrNull() ?: 100.0
            val value = (node.value as? Number)?.toDouble() ?: 0.0
            val indeterminate = node.attrs["indeterminate"] == "true" || node.attrs["value"] == null
            val circular = node.attrs["variant"] == "circular"
            if (circular) {
                if (indeterminate) {
                    CircularProgressIndicator(Modifier.size(node.dpAttr("size").takeIf { it > 0.dp } ?: 40.dp))
                } else {
                    CircularProgressIndicator(
                        progress = { (value / max).toFloat().coerceIn(0f, 1f) },
                        modifier = Modifier.size(node.dpAttr("size").takeIf { it > 0.dp } ?: 40.dp),
                    )
                }
            } else {
                if (indeterminate) LinearProgressIndicator(Modifier.fillMaxWidth())
                else LinearProgressIndicator(
                    progress = { (value / max).toFloat().coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        "list" -> Column(verticalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.padding(paddingFor(node))) {
            RenderChildren(node, runtime, renderer)
        }

        "list-item" -> Surface(
            color = Color.Transparent,
            modifier = Modifier
                .fillMaxWidth()
                .clickable(enabled = !node.disabled) { runtime.requestDispatch(node, "click") },
        ) {
            Row(
                Modifier.padding(vertical = 10.dp, horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                node.attrs["icon"]?.let {
                    Icon(iconFor(it), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(label(node, runtime), fontSize = node.fontSize(15f), modifier = Modifier.weight(1f))
                node.attrs["value"]?.let {
                    Text(it, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }

        "accordion" -> Column(verticalArrangement = Arrangement.spacedBy(spacingFor(node, 6f))) {
            RenderChildren(node, runtime, renderer)
        }

        "accordion-item" -> AccordionItem(node, runtime, renderer)

        "sidebar" -> if (node.visible) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant,
                shape = RoundedCornerShape(16.dp),
            ) {
                Column(
                    Modifier.padding(paddingFor(node, 16f)),
                    verticalArrangement = Arrangement.spacedBy(spacingFor(node, 10f)),
                ) { RenderChildren(node, runtime, renderer) }
            }
        }

        "fab" -> {
            val label = label(node, runtime)
            if (label.isNotEmpty()) {
                FloatingActionButton(onClick = { runtime.requestDispatch(node, "click") }) {
                    Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        node.attrs["icon"]?.let { Icon(iconFor(it), contentDescription = null) }
                        Text(label, modifier = Modifier.padding(start = 8.dp), fontSize = 14.sp)
                    }
                }
            } else {
                FloatingActionButton(onClick = { runtime.requestDispatch(node, "click") }) {
                    Icon(iconFor(node.attrs["icon"]), contentDescription = null)
                }
            }
        }

        "fab-action" -> AssistChip(
            onClick = { runtime.requestDispatch(node, "click") },
            label = { Text(node.attrs["label"] ?: "") },
            leadingIcon = node.attrs["icon"]?.let { name -> { Icon(iconFor(name), contentDescription = null, Modifier.size(16.dp)) } },
        )

        "tabs" -> {
            val tabs = node.childElements.filter { it.tag == "tab" }
            val selectedValue = node.value as? String ?: ""
            val index = tabs.indexOfFirst { it.attrs["value"] == selectedValue }.coerceAtLeast(0)
            TabRow(selectedTabIndex = index) {
                tabs.forEach { tab ->
                    Tab(
                        selected = tab.attrs["value"] == selectedValue,
                        onClick = {
                            runtime.handleChange(node, tab.attrs["value"] ?: "")
                            runtime.requestDispatch(node, "change")
                            runtime.requestDispatch(tab, "click")
                        },
                        text = { Text(label(tab, runtime), fontSize = tab.fontSize(13f)) },
                        icon = tab.attrs["icon"]?.let { name -> { Icon(iconFor(name), contentDescription = null, Modifier.size(18.dp)) } },
                    )
                }
            }
        }

        "tab" -> Unit // rendered by its <tabs> parent

        "bottom-sheet" -> if (node.visible) {
            Surface(
                color = MaterialTheme.colorScheme.surface,
                shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
                shadowElevation = 6.dp,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    Modifier.padding(paddingFor(node, 16f)),
                    verticalArrangement = Arrangement.spacedBy(spacingFor(node, 8f)),
                ) {
                    node.attrs["title"]?.let { Text(it, fontSize = 16.sp, fontWeight = FontWeight.SemiBold) }
                    RenderChildren(node, runtime, renderer)
                }
            }
        }

        "bottom-nav" -> {
            val items = node.childElements.filter { it.tag == "bottom-nav-item" }
            val current = node.value as? String ?: ""
            NavigationBar {
                items.forEach { item ->
                    NavigationBarItem(
                        selected = item.attrs["value"] == current,
                        onClick = {
                            runtime.handleChange(node, item.attrs["value"] ?: "")
                            runtime.requestDispatch(node, "change")
                            runtime.requestDispatch(item, "click")
                        },
                        icon = { Icon(iconFor(item.attrs["icon"]), contentDescription = null) },
                        label = { Text(item.attrs["label"] ?: "", fontSize = 11.sp) },
                    )
                }
            }
        }

        "bottom-nav-item" -> Unit

        "toolbar" -> Row(
            Modifier.fillMaxWidth().padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                node.attrs["title"] ?: "",
                fontSize = 20.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            RenderChildren(node, runtime, renderer)
        }

        "chat-bubble" -> {
            val sent = node.attrs["side"] == "sent"
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = if (sent) Arrangement.End else Arrangement.Start,
            ) {
                Surface(
                    color = if (sent) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                    shape = RoundedCornerShape(
                        topStart = 16.dp,
                        topEnd = 16.dp,
                        bottomStart = if (sent) 16.dp else 4.dp,
                        bottomEnd = if (sent) 4.dp else 16.dp,
                    ),
                    modifier = Modifier.fillMaxWidth(0.82f),
                ) {
                    Column(Modifier.padding(12.dp)) {
                        node.attrs["author"]?.let {
                            Text(it, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                        Text(
                            label(node, runtime),
                            fontSize = node.fontSize(14f),
                            color = if (sent) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                        )
                        node.attrs["time"]?.let {
                            Text(
                                it,
                                fontSize = 10.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.align(Alignment.End),
                            )
                        }
                    }
                }
            }
        }

        "icon" -> Icon(
            iconFor(node.attrs["name"]),
            contentDescription = node.attrs["name"],
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(node.dpAttr("size").takeIf { it > 0.dp } ?: 24.dp),
        )

        "window" -> RenderChildren(node, runtime, renderer)

        else -> Text("<${node.tag}>", fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
    }
}

@Composable
private fun ButtonBox(node: UiElement, runtime: MosaicRuntime, click: Modifier) {
    val text = label(node, runtime)
    val icon = node.attrs["icon"]?.let { @Composable { Icon(iconFor(it), contentDescription = null, Modifier.size(16.dp)) } }
    val iconEnd = node.attrs["icon-end"]?.let { @Composable { Icon(iconFor(it), contentDescription = null, Modifier.size(16.dp)) } }
    val content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit = {
        if (icon != null) icon()
        if (text.isNotEmpty()) Text(text, fontSize = node.fontSize(14f), modifier = Modifier.padding(horizontal = 4.dp))
        if (iconEnd != null) iconEnd()
    }
    val onClick = { runtime.requestDispatch(node, "click") }
    val enabled = !node.disabled
    when (node.attrs["variant"] ?: "filled") {
        "tonal" -> Button(
            onClick = onClick,
            enabled = enabled,
            colors = ButtonDefaults.filledTonalButtonColors(),
            modifier = click,
        ) { content() }
        "outlined" -> OutlinedButton(onClick = onClick, enabled = enabled, modifier = click) { content() }
        "text" -> TextButton(onClick = onClick, enabled = enabled, modifier = click) { content() }
        "elevated" -> ElevatedButton(onClick = onClick, enabled = enabled, modifier = click) { content() }
        else -> Button(onClick = onClick, enabled = enabled, modifier = click) { content() }
    }
}

@Composable
private fun AccordionItem(node: UiElement, runtime: MosaicRuntime, renderer: ComposeRenderer) {
    val open = node.visible
    Column {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable {
                    runtime.setVisibleFromUi(node, !open)
                    runtime.requestDispatch(node, "change")
                }
                .padding(vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                node.attrs["title"] ?: "",
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f),
            )
            Text(if (open) "−" else "+", fontSize = 18.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (open) {
            Column(
                Modifier.padding(start = 8.dp, bottom = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) { RenderChildren(node, runtime, renderer) }
        }
    }
}

@Composable
private fun TextFieldBox(node: UiElement, runtime: MosaicRuntime, singleLine: Boolean) {
    var text by remember(node) { mutableStateOf(node.value as? String ?: "") }
    LaunchedEffect(node.value) {
        val value = node.value as? String ?: ""
        if (value != text) text = value
    }
    OutlinedTextField(
        value = text,
        onValueChange = {
            text = it
            runtime.handleInput(node, it)
        },
        placeholder = node.attrs["placeholder"]?.let { { Text(it) } },
        singleLine = singleLine,
        minLines = if (singleLine) 1 else node.attrs["rows"]?.toIntOrNull() ?: 3,
        enabled = !node.disabled,
        modifier = Modifier
            .fillMaxWidth()
            .let { if (node.attrs.containsKey("height")) it.height(node.dpAttr("height")) else it },
    )
}

@Composable
private fun SliderBox(node: UiElement, runtime: MosaicRuntime) {
    val min = node.attrs["min"]?.toFloatOrNull() ?: 0f
    val max = node.attrs["max"]?.toFloatOrNull() ?: 100f
    val step = node.attrs["step"]?.toFloatOrNull()
    val current = ((node.value as? Number)?.toFloat() ?: min).coerceIn(min, max)
    var value by remember(node) { mutableStateOf(current) }
    LaunchedEffect(current) { value = current }
    Column {
        Slider(
            value = value,
            onValueChange = {
                value = it
                runtime.handleInput(node, it)
            },
            onValueChangeFinished = { runtime.handleChange(node, value) },
            valueRange = min..max,
            steps = if (step != null && step > 0f) (((max - min) / step).toInt() - 1).coerceAtLeast(0) else 0,
        )
        Text(
            if (step != null && step >= 1f) value.toInt().toString() else String.format("%.1f", value),
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun SelectBox(node: UiElement, runtime: MosaicRuntime) {
    var expanded by remember { mutableStateOf(false) }
    val options = node.childElements.filter { it.tag == "option" }
    val current = node.value as? String ?: ""
    val selected = options.firstOrNull { it.attrs["value"] == current } ?: options.firstOrNull()
    Box {
        OutlinedButton(onClick = { expanded = true }) {
            Text(textContent(selected ?: node) ?: "", fontSize = 14.sp)
            Icon(Icons.Filled.ArrowDropDown, contentDescription = null)
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEach { option ->
                DropdownMenuItem(
                    text = { Text(textContent(option)) },
                    onClick = {
                        expanded = false
                        runtime.handleChange(node, option.attrs["value"] ?: "")
                        runtime.requestDispatch(node, "change")
                        runtime.requestDispatch(option, "click")
                    },
                )
            }
        }
    }
}
