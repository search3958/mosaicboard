package dev.mosaicboard.runtime

import java.util.concurrent.Executor
import java.util.concurrent.Executors

/** What the runtime needs from the screen that renders its tree. */
interface UiRendererHost {
    /** The tree changed (values, visibility, DOM): redraw on the next frame. */
    fun invalidate()
    fun showAlert(message: String)
    /** Same as [showAlert], with the pressed control whose label blurs away / the alert grows from. */
    fun showAlert(message: String, trigger: UiElement?) = showAlert(message)
    fun showToast(message: String, actionLabel: String?, onAction: (() -> Unit)?)
    fun showError(error: MosaicException)
}

/**
 * Scroll positions of a window and every `<scroll>` inside it, in document order —
 * the same shape as Web `captureScroll()` (`{ window, scrolls }`).
 */
data class ScrollSnapshot(val window: Int, val scrolls: List<Int>)

/**
 * A renderer that can read and write scroll offsets. The runtime captures a screen's
 * offsets when it leaves it and replays them when `back()` mounts the screen again.
 */
interface ScrollHost {
    fun captureScroll(): ScrollSnapshot?
    fun restoreScroll(state: ScrollSnapshot?)
}

/** One entry of the back stack: the screen, the transition mode it was left with, and its scroll offsets. */
data class HistoryEntry(val screen: String, val transition: String, val scroll: ScrollSnapshot?)

/**
 * What the next screen swap should animate: direction, effective mode, the pressed
 * element (forward origin) and the scroll snapshot to restore (back). The renderer
 * consumes it in [ComposeRenderer.invalidate] on the main thread.
 */
data class PendingSwap(
    val direction: String,
    val mode: TransitionMode,
    val trigger: UiElement?,
    val restoreScroll: ScrollSnapshot?,
)

/**
 * The mosaicboard runtime: loads an app bundle, compiles its Wren code in the
 * official VM running as WebAssembly, and drives the Compose renderer.
 *
 * Design notes:
 *  - Navigation is a screen swap: the previous tree, its bindings and events are
 *    torn down and the new screen is parsed, validated, localised and mounted.
 *  - All Wren execution happens on one executor, so a UI event, an HTTP
 *    completion and a timer callback never run the VM concurrently.
 *  - The runtime never touches Android classes directly; the host supplies
 *    [MosaicPlatform] services.
 */
class MosaicRuntime(
    private val source: AppSource,
    private val appRoot: String,
    val platform: MosaicPlatform = HeadlessPlatform(),
    val logger: Logger = Logger(),
    private val engine: WrenEngine = WrenEngine.fromBundledModule(),
    private val dispatcher: (() -> Unit) -> Unit = { it() },
    private val executor: Executor = Executors.newSingleThreadExecutor(),
    private val storageBackend: StorageBackend = MemoryStorageBackend(),
    private val preferredLanguages: List<String> = emptyList(),
) : WrenHost {

    var renderer: UiRendererHost? = null

    val state = StateStore()
    private var storage: StorageStore? = null
    var manifest: Manifest? = null
        private set
    var i18n: I18nCatalog = I18nCatalog(preferred = preferredLanguages)
        private set

    var tree: UiElement? = null
        private set
    private var idIndex = LinkedHashMap<String, UiElement>()
    private val detached = LinkedHashMap<String, UiElement>()
    private val dynamicEvents = LinkedHashMap<String, MutableMap<String, String>>()
    private var domCounter = 0
    private val unsubscribers = ArrayList<() -> Unit>()

    private val eventHandlers = LinkedHashMap<UiElement, MutableMap<String, String>>()

    var currentScreen: String = "main"
        private set
    var uiFile: String = ""
        private set
    private var uiUrl: String = ""
    private val history = ArrayList<HistoryEntry>()
    private var started = false
    private var mounted = false
    private var pendingAction: PendingAction? = null
    private var stopped = false

    private data class PendingAction(val type: String, val screen: String? = null)

    val errors = ArrayList<MosaicException>()
    val canBack: Boolean get() = history.isNotEmpty()

    /** Screens behind the current one; the renderer uses it to tell back from forward. */
    val historyDepth: Int get() = history.size

    /** Back stack entries, parallel to the screen names, as Web `_historyEntries`. */
    val historyEntries: List<HistoryEntry> get() = history.toList()

    private var pendingSwap: PendingSwap? = null

    /** Takes the swap description left by the latest navigate/back (and forgets it). */
    fun consumePendingSwap(): PendingSwap? {
        val swap = pendingSwap
        pendingSwap = null
        return swap
    }

    /** The `transition` attribute of the mounted window, used for alerts with no trigger. */
    fun currentWindowTransition(): String? = tree?.attrs?.get("transition")

    /** An element of the mounted screen by id (used for tab panels and lookups). */
    fun elementById(id: String): UiElement? = idIndex[id]

    private fun captureScroll(): ScrollSnapshot? =
        (renderer as? ScrollHost)?.let { host ->
            try {
                host.captureScroll()
            } catch (_: Throwable) {
                null
            }
        }

    private fun pendingTriggerTransition(trigger: UiElement?): String? =
        trigger?.transition ?: trigger?.attrs?.get("transition")

    private fun defaultTransition(root: UiElement): String =
        root.attrs["transition"] ?: manifest?.transition ?: "smooth"

    /** The element that started the latest UI event, so a transition can grow from it. */
    var lastDispatchElement: UiElement? = null
        private set

    /** Takes the element of the last dispatch (and forgets it, so it cannot linger). */
    fun consumeDispatchElement(): UiElement? {
        val element = lastDispatchElement
        lastDispatchElement = null
        return element
    }

    init {
        engine.host = this
    }

    // --- boot ---------------------------------------------------------------------

    /** Loads manifest.json, compiles Wren and mounts the first screen. Blocking. */
    fun start() {
        val manifestText = source.readText("$appRoot/manifest.json", ErrorCodes.MANIFEST_NOT_FOUND, "manifest.json")
        val parsed = Manifest.parse(manifestText, "manifest.json")
        manifest = parsed
        logger.setLevel(parsed.logLevel)
        uiFile = parsed.uiEntry
        uiUrl = "$appRoot/${parsed.uiEntry}"

        loadLocales(parsed)

        storage = StorageStore(StorageApi.namespace(parsed.name), storageBackend)

        val uiSource = source.readText("$appRoot/${parsed.uiEntry}", ErrorCodes.UI_FILE_NOT_FOUND, parsed.uiEntry)
        val wrenSource = source.readText("$appRoot/${parsed.wrenEntry}", ErrorCodes.WREN_FILE_NOT_FOUND, parsed.wrenEntry)

        val root = UiParser.parse(uiSource, parsed.uiEntry)
        Validator.validateUiTree(root, parsed.uiEntry)
        loadEmbeds(root, listOf("main"), parsed.uiEntry)
        validateRuntimeTree(root, parsed.uiEntry)
        localizeTree(root)

        installTree(root)
        currentScreen = "main"

        engine.init()
        engine.interpret("main", WrenPrelude.SOURCE, "UI prelude")
        engine.interpret("main", wrenSource, parsed.wrenEntry)

        if (!engine.hasVariable("main", parsed.appClass)) {
            throw MosaicException(
                ErrorCodes.WREN_APP_NOT_FOUND,
                "${parsed.wrenEntry} must define class '${parsed.appClass}'",
                file = parsed.wrenEntry,
            )
        }
        validateHandlers(root, parsed.uiEntry)

        if (!engine.hasMethod(parsed.appClass, "new()", true)) {
            throw MosaicException(
                ErrorCodes.WREN_APP_INSTANTIATION_ERROR,
                "Class '${parsed.appClass}' must define a constructor 'construct new()'",
                file = parsed.wrenEntry,
            )
        }
        engine.instantiate(parsed.appClass, parsed.wrenEntry)
        bindEvents(root)
        started = true
        mounted = true
        invalidate()

        var elements = 0
        walkElements(root) { elements++ }
        logger.info(
            "Loaded app \"${parsed.name}\": $elements elements, ${eventHandlers.size} handlers, " +
                "${state.keys().size} state keys (${parsed.uiEntry}, ${parsed.wrenEntry})",
        )
        runPendingAction()
    }

    private fun loadLocales(manifest: Manifest) {
        val resources = LinkedHashMap<String, Map<String, String>>()
        for ((locale, relative) in manifest.locales) {
            val text = source.readText("$appRoot/$relative", ErrorCodes.LOCALE_NOT_FOUND, relative)
            val data = try {
                Json.parse(text)
            } catch (err: Json.JsonException) {
                throw MosaicException(
                    ErrorCodes.LOCALE_INVALID,
                    "Locale file $relative is not valid JSON: ${err.message}",
                    file = relative,
                    cause = err,
                )
            }
            resources[locale] = I18n.validateLocaleResource(data, relative, locale)
        }
        i18n = I18nCatalog(
            defaultLocale = manifest.defaultLocale ?: "en",
            resources = resources,
            preferred = preferredLanguages,
        )
    }

    fun stop() {
        stopped = true
        clearBindings()
        engine.shutdown()
    }

    // --- localisation -------------------------------------------------------------

    private fun localizeTree(root: UiElement) {
        walkElements(root) { node ->
            val origin = LinkedHashMap<String, String>()
            val textOrigins = ArrayList<Pair<UiText, String>>()
            for ((name, value) in node.attrs.toMap()) {
                if (I18n.hasStringRefs(value)) {
                    origin[name] = value
                    node.attrs[name] = i18n.translate(value)
                }
            }
            for (child in node.children) {
                if (child is UiText && I18n.hasStringRefs(child.value)) {
                    textOrigins.add(child to child.value)
                    child.value = i18n.translate(child.value)
                }
            }
            node.i18nOriginAttrs = origin.ifEmpty { null }
            node.i18nOriginText = textOrigins.ifEmpty { null }
        }
    }

    private fun relocalizeTree(root: UiElement) {
        walkElements(root) { node ->
            node.i18nOriginAttrs?.forEach { (name, raw) -> node.attrs[name] = i18n.translate(raw) }
            node.i18nOriginText?.forEach { (child, raw) -> child.value = i18n.translate(raw) }
            if (node.bind == null && TEXT_LOCALIZABLE.contains(node.tag)) {
                node.value = textContent(node)
            }
        }
    }

    /** Switches the active language and re-localises the mounted screen. */
    fun setLocale(locale: String): String {
        val next = try {
            i18n.setLocale(locale)
        } catch (err: Throwable) {
            throw MosaicException(ErrorCodes.UI_API_ERROR, "I18n.setLocale: ${err.message}", file = uiFile)
        }
        tree?.let { relocalizeTree(it) }
        invalidate()
        return next
    }

    // --- tree, bindings and events -------------------------------------------------

    private fun initialValue(node: UiElement): Any = when (node.tag) {
        "text", "button", "badge", "chip", "textarea", "list-item", "chat-bubble" -> textContent(node)
        "input" -> ""
        "checkbox", "switch" -> node.attrs["checked"] == "true"
        "accordion-item", "sidebar", "bottom-sheet" -> node.attrs["open"] == "true"
        "bottom-nav" -> node.childElements.firstOrNull { it.tag == "bottom-nav-item" }?.attrs?.get("value") ?: ""
        "list" -> listOrderKeys(node).joinToString(",")
        "tabs" -> node.childElements.firstOrNull { it.tag == "tab" }?.attrs?.get("value") ?: ""
        "radio-group" -> {
            val radios = node.childElements.filter { it.tag == "radio" }
            radios.firstOrNull { it.attrs["checked"] == "true" }?.attrs?.get("value")
                ?: radios.firstOrNull()?.attrs?.get("value") ?: ""
        }
        "select" -> {
            val options = node.childElements.filter { it.tag == "option" }
            options.firstOrNull { it.attrs["selected"] == "true" }?.attrs?.get("value")
                ?: options.firstOrNull()?.attrs?.get("value") ?: ""
        }
        "slider" -> node.attrs["value"]?.toDoubleOrNull() ?: node.attrs["min"]?.toDoubleOrNull() ?: 0.0
        "progress" -> node.attrs["value"]?.toDoubleOrNull() ?: 0.0
        else -> ""
    }

    private fun validateRuntimeTree(root: UiElement, fileLabel: String) {
        val seen = LinkedHashMap<String, UiElement>()
        walkElements(root) { node ->
            val id = node.id
            if (id != null) {
                val previous = seen[id]
                if (previous != null) {
                    val loc = node.attrLocations["id"] ?: node.location
                    throw MosaicException(
                        ErrorCodes.UI_DUPLICATE_ID,
                        "Duplicate id '$id': already used by <${previous.tag}> at line ${previous.location.line}, column ${previous.location.column}",
                        file = loc.file.ifEmpty { fileLabel },
                        line = loc.line,
                        column = loc.column,
                        element = elementLabel(node),
                        attribute = "id",
                    )
                }
                seen[id] = node
            }
            val bind = node.bind ?: return@walkElements
            val expected = BIND_TYPES[bindTag(node)] ?: "string"
            if (state.has(bind) && state.typeOf(bind) != expected) {
                val loc = node.attrLocations["bind"] ?: node.location
                throw MosaicException(
                    ErrorCodes.UI_STATE_TYPE_MISMATCH,
                    "State '$bind' is ${state.typeOf(bind)} and cannot be bound to <${node.tag}> (expects $expected)",
                    file = loc.file.ifEmpty { fileLabel },
                    line = loc.line,
                    column = loc.column,
                    element = elementLabel(node),
                    attribute = "bind",
                )
            }
        }
    }

    private fun bindTag(node: UiElement): String = node.tag

    private fun installTree(root: UiElement) {
        clearBindings()
        tree = root
        idIndex = LinkedHashMap()
        eventHandlers.clear()
        detached.clear()
        dynamicEvents.clear()

        walkElements(root) { node ->
            if (node.id != null) idIndex[node.id!!] = node
            node.value = initialValue(node)
            if (COLLAPSIBLE.contains(node.tag)) node.visible = truthy(node.value)
            val bind = node.bind ?: return@walkElements
            val expected = BIND_TYPES[bindTag(node)] ?: "string"
            if (!state.has(bind)) {
                state.define(bind, node.value)
            } else if (state.typeOf(bind) != expected) {
                val loc = node.attrLocations["bind"] ?: node.location
                throw MosaicException(
                    ErrorCodes.UI_STATE_TYPE_MISMATCH,
                    "State '$bind' is ${state.typeOf(bind)} and cannot be bound to <${node.tag}> (expects $expected)",
                    file = loc.file.ifEmpty { uiFile },
                    line = loc.line,
                    column = loc.column,
                    element = elementLabel(node),
                    attribute = "bind",
                )
            }
            node.value = state.get(bind)
            if (COLLAPSIBLE.contains(node.tag)) node.visible = truthy(node.value)
            val unsubscribe = state.subscribe(bind) { value, _, _ -> onStateChange(node, value) }
            unsubscribers.add(unsubscribe)
        }
    }

    private fun clearBindings() {
        unsubscribers.forEach { it() }
        unsubscribers.clear()
    }

    private fun validateHandlers(root: UiElement, fileLabel: String) {
        val missing = ArrayList<Triple<UiElement, String, String>>()
        val appClass = manifest?.appClass ?: "App"
        walkElements(root) { node ->
            val candidates = listOf("on-click" to node.handler, "on-change" to node.changeHandler)
            for ((attr, handler) in candidates) {
                if (handler.isNullOrEmpty()) continue
                if (!engine.hasMethod(appClass, "$handler()", false)) {
                    missing.add(Triple(node, handler, attr))
                }
            }
        }
        if (missing.isEmpty()) return
        val list = missing.joinToString(", ") { (node, handler, _) ->
            "'$handler' (${node.attrLocations[if (node.handler == handler) "on-click" else "on-change"]?.let { "${it.file}:${it.line}:${it.column}" } ?: fileLabel})"
        }
        val (firstNode, _, firstAttr) = missing.first()
        val loc = firstNode.attrLocations[firstAttr] ?: firstNode.location
        throw MosaicException(
            ErrorCodes.UI_EVENT_HANDLER_NOT_FOUND,
            "Event handler${if (missing.size > 1) "s" else ""} not defined in class $appClass: $list",
            file = loc.file.ifEmpty { fileLabel },
            line = loc.line,
            column = loc.column,
            element = elementLabel(firstNode),
            attribute = firstAttr,
        )
    }

    private fun bindEvents(root: UiElement) {
        walkElements(root) { node ->
            node.handler?.let { registerEvent(node, "click", it) }
            node.changeHandler?.let { registerEvent(node, "change", it) }
        }
    }

    private fun registerEvent(node: UiElement, type: String, handler: String) {
        eventHandlers.getOrPut(node) { LinkedHashMap() }[type] = handler
    }

    private fun onStateChange(node: UiElement, value: Any?) {
        if (node.value == value) return
        node.value = value ?: ""
        if (COLLAPSIBLE.contains(node.tag)) node.visible = truthy(value)
        invalidate()
    }

    private fun truthy(value: Any?): Boolean = when (value) {
        is Boolean -> value
        is Number -> value.toDouble() != 0.0
        is String -> value == "true" || value == "1" || value.isNotEmpty()
        else -> false
    }

    private fun invalidate() {
        val target = renderer ?: return
        dispatcher { target.invalidate() }
    }

    // --- input and events -----------------------------------------------------------

    private fun coerceControlValue(node: UiElement, rawValue: Any?): Any = when (node.tag) {
        "checkbox", "switch", "accordion-item", "sidebar", "bottom-sheet" -> truthy(rawValue) || rawValue == "true"
        "slider", "progress" -> (rawValue as? Number)?.toDouble()
            ?: rawValue?.toString()?.toDoubleOrNull()
            ?: (node.value as? Number)?.toDouble() ?: 0.0
        else -> rawValue?.toString() ?: ""
    }

    private fun syncInput(node: UiElement, rawValue: Any?): Boolean {
        val value = coerceControlValue(node, rawValue)
        if (COLLAPSIBLE.contains(node.tag)) node.visible = truthy(value)
        val bind = node.bind
        if (bind != null) {
            return try {
                state.set(bind, value)
                true
            } catch (err: Throwable) {
                report(err.asMosaic(ErrorCodes.UI_STATE_TYPE_MISMATCH, "Input on ${elementLabel(node)} failed"))
                false
            }
        }
        if (node.value != value) {
            node.value = value
            invalidate()
        }
        return true
    }

    /** Called by the renderer while a control is edited (before on-change). */
    fun handleInput(node: UiElement, rawValue: Any?) {
        val synced = syncInput(node, rawValue)
        if (synced && eventHandlers[node]?.containsKey("input") == true) {
            executor.execute { dispatch(node, "input") }
        }
    }

    /** Called by the renderer when a control commits a new value. */
    fun handleChange(node: UiElement, rawValue: Any?) {
        if (!syncInput(node, rawValue)) return
        if (eventHandlers[node]?.containsKey("change") == true) {
            executor.execute { dispatch(node, "change") }
        }
    }

    /** Invokes the Wren handler bound to (node, type). Runs on the Wren executor. */
    fun dispatch(node: UiElement, type: String = "click"): Boolean {
        if (!started) {
            report(MosaicException(ErrorCodes.RUNTIME_NOT_STARTED, "Cannot dispatch '$type': runtime is not started", element = elementLabel(node)))
            return false
        }
        val binding = eventHandlers[node]?.get(type)
        if (binding == null) {
            if (type == "click" && node.to != null) return activateNavigation(node)
            if (type == "click" && node.toggle != null) return activateToggle(node)
            report(
                MosaicException(
                    ErrorCodes.UI_EVENT_HANDLER_NOT_FOUND,
                    "No '$type' event is registered on ${elementLabel(node)}",
                    file = node.location.file.ifEmpty { uiFile },
                    line = node.location.line,
                    column = node.location.column,
                    element = elementLabel(node),
                ),
            )
            return false
        }
        return try {
            engine.callApp(binding, manifest?.wrenEntry ?: "main.wren")
            runPendingAction()
            // The press has been handled (navigate/alert read it synchronously): drop
            // it so a later timer- or HTTP-driven action cannot inherit a stale origin.
            lastDispatchElement = null
            true
        } catch (err: Throwable) {
            lastDispatchElement = null
            report(
                err.asMosaic(ErrorCodes.WREN_RUNTIME_ERROR, "Event handler '$binding' failed").also {
                    it.element = it.element ?: elementLabel(node)
                    it.file = it.file ?: uiFile
                },
            )
            false
        }
    }

    private fun activateNavigation(node: UiElement): Boolean = try {
        navigate(node.to!!)
        true
    } catch (err: Throwable) {
        report(err.asMosaic(ErrorCodes.UI_NAVIGATE_FAILED, "Navigation failed"))
        false
    }

    private fun activateToggle(node: UiElement): Boolean {
        val target = idIndex[node.toggle]
        if (target == null) {
            report(
                MosaicException(
                    ErrorCodes.UI_ELEMENT_NOT_FOUND,
                    "toggle=\"${node.toggle}\": no element with that id",
                    file = uiFile,
                    element = elementLabel(node),
                    attribute = "toggle",
                ),
            )
            return false
        }
        if (!COLLAPSIBLE.contains(target.tag)) {
            report(
                MosaicException(
                    ErrorCodes.UI_API_ERROR,
                    "toggle=\"${node.toggle}\": <${target.tag}> cannot be toggled (expected <sidebar> or <accordion-item>)",
                    file = uiFile,
                    element = elementLabel(node),
                    attribute = "toggle",
                ),
            )
            return false
        }
        setVisible(node.toggle!!, !target.visible)
        target.changeHandler?.let { executor.execute { dispatch(target, "change") } }
        return true
    }

    private fun runPendingAction() {
        val action = pendingAction ?: return
        pendingAction = null
        try {
            when (action.type) {
                "navigate" -> navigate(action.screen!!)
                "back" -> back()
            }
        } catch (err: Throwable) {
            report(err.asMosaic(ErrorCodes.UI_NAVIGATE_FAILED, "Navigation failed"))
        }
    }

    // --- navigation -----------------------------------------------------------------

    private fun resolveScreen(screen: String?, api: String = "UI.navigate"): String {
        val manifest = this.manifest ?: throw MosaicException(ErrorCodes.RUNTIME_NOT_STARTED, "Runtime has no manifest")
        if (screen.isNullOrEmpty()) {
            throw MosaicException(ErrorCodes.UI_SCREEN_NOT_FOUND, "$api: screen name must be a non-empty string", file = uiFile)
        }
        if (screen == "main") return manifest.uiEntry
        manifest.screens[screen]?.let { return it }
        val available = (listOf("main") + manifest.screens.keys).joinToString(", ")
        throw MosaicException(
            ErrorCodes.UI_SCREEN_NOT_FOUND,
            "$api: unknown screen '$screen' (available: $available)",
            file = uiFile,
        )
    }

    fun navigate(screen: String) {
        val rel = resolveScreen(screen)
        val root = loadScreen(screen, rel)
        // The pressed element's `transition` wins over the destination's default;
        // record the mode used so going back can replay it in reverse.
        val trigger = lastDispatchElement
        lastDispatchElement = null
        val mode = TransitionMode.parse(pendingTriggerTransition(trigger) ?: defaultTransition(root))
        if (screen != currentScreen) {
            val scroll = captureScroll()
            history.add(HistoryEntry(currentScreen, mode.name.lowercase(), scroll))
        }
        pendingSwap = PendingSwap("forward", mode, trigger, restoreScroll = null)
        swapScreen(screen, rel, root)
    }

    fun back() {
        if (history.isEmpty()) {
            throw MosaicException(ErrorCodes.UI_HISTORY_EMPTY, "UI.back: no previous screen in history", file = uiFile)
        }
        val entry = history.last()
        val target = entry.screen
        val rel = resolveScreen(target)
        // Load first: a broken target must leave history untouched.
        val root = loadScreen(target, rel)
        history.removeAt(history.size - 1)
        lastDispatchElement = null
        val mode = TransitionMode.parse(entry.transition ?: defaultTransition(root))
        pendingSwap = PendingSwap("back", mode, trigger = null, restoreScroll = entry.scroll)
        swapScreen(target, rel, root)
    }

    private fun loadScreen(screen: String, rel: String): UiElement {
        val text = source.readText("$appRoot/$rel", ErrorCodes.UI_FILE_NOT_FOUND, rel)
        val root = UiParser.parse(text, rel)
        Validator.validateUiTree(root, rel)
        loadEmbeds(root, listOf(screen), rel)
        validateRuntimeTree(root, rel)
        validateHandlers(root, rel)
        localizeTree(root)
        return root
    }

    private fun swapScreen(screen: String, rel: String, root: UiElement) {
        clearBindings()
        eventHandlers.clear()
        uiFile = rel
        uiUrl = "$appRoot/$rel"
        currentScreen = screen
        installTree(root)
        bindEvents(root)
        mounted = true
        invalidate()
        logger.info("Navigated to screen '$screen' ($rel): ${eventHandlers.size} event handlers")
    }

    private fun loadEmbeds(root: UiElement, stack: List<String>, fileLabel: String) {
        val embeds = ArrayList<UiElement>()
        walkElements(root) { node ->
            if (node.tag == "embed" && node.children.isEmpty()) embeds.add(node)
        }
        for (node in embeds) {
            val screen = node.attrs["screen"] ?: continue
            if (stack.contains(screen)) {
                throw MosaicException(
                    ErrorCodes.UI_EMBED_CYCLE,
                    "Embed cycle detected: ${(stack + screen).joinToString(" -> ")}",
                    file = fileLabel,
                    line = node.location.line,
                    element = elementLabel(node),
                    attribute = "screen",
                )
            }
            if (stack.size > MAX_EMBED_DEPTH) {
                throw MosaicException(
                    ErrorCodes.UI_EMBED_DEPTH,
                    "Embed nesting is too deep (maximum $MAX_EMBED_DEPTH levels): ${(stack + screen).joinToString(" -> ")}",
                    file = fileLabel,
                    line = node.location.line,
                    element = elementLabel(node),
                    attribute = "screen",
                )
            }
            val rel = resolveScreen(screen, "UI.embed")
            val text = source.readText("$appRoot/$rel", ErrorCodes.UI_FILE_NOT_FOUND, rel)
            val embeddedRoot = UiParser.parse(text, rel)
            Validator.validateUiTree(embeddedRoot, rel)
            loadEmbeds(embeddedRoot, stack + screen, rel)
            node.embeddedScreen = screen
            node.embeddedFile = rel
            node.children.clear()
            node.appendChild(embeddedRoot)
        }
    }

    // --- WrenHost: UI API -----------------------------------------------------------

    override fun uiSet(id: String, value: String, kind: String) {
        val decoded = decodeUiValue(value, kind)
        val node = idIndex[id]
        if (node != null) {
            val bind = node.bind
            if (bind != null) {
                state.set(bind, decoded)
                return
            }
            if (!VALUE_BEARING.contains(node.tag)) {
                throw MosaicException(
                    ErrorCodes.UI_ELEMENT_NOT_VALUE_BEARING,
                    "UI.set: element '$id' (<${node.tag}>) does not hold a value",
                    file = uiFile,
                    element = elementLabel(node),
                )
            }
            val expected = BIND_TYPES[node.tag] ?: "string"
            if (typeName(decoded) != expected) {
                throw MosaicException(
                    ErrorCodes.UI_STATE_TYPE_MISMATCH,
                    "UI.set: element '$id' (<${node.tag}>) expects a $expected value, got ${typeName(decoded)}",
                    file = uiFile,
                    element = elementLabel(node),
                )
            }
            if (node.value != decoded) {
                node.value = decoded
                if (COLLAPSIBLE.contains(node.tag)) node.visible = truthy(decoded)
                invalidate()
            }
            return
        }
        if (state.has(id)) {
            state.set(id, decoded)
            return
        }
        throw MosaicException(ErrorCodes.UI_ELEMENT_NOT_FOUND, "UI.set: no element or state named '$id'", file = uiFile)
    }

    override fun uiGet(id: String): String {
        val node = idIndex[id]
        if (node != null) {
            val bind = node.bind
            if (bind != null) return stateString(state.get(bind))
            if (!VALUE_BEARING.contains(node.tag)) {
                throw MosaicException(
                    ErrorCodes.UI_ELEMENT_NOT_VALUE_BEARING,
                    "UI.get: element '$id' (<${node.tag}>) does not hold a value",
                    file = uiFile,
                    element = elementLabel(node),
                )
            }
            return stateString(node.value)
        }
        if (state.has(id)) return stateString(state.get(id))
        throw MosaicException(ErrorCodes.UI_ELEMENT_NOT_FOUND, "UI.get: no element or state named '$id'", file = uiFile)
    }

    override fun uiShow(id: String) = setVisible(id, true)

    override fun uiHide(id: String) = setVisible(id, false)

    private fun setVisible(id: String, visible: Boolean) {
        val node = idIndex[id]
            ?: throw MosaicException(ErrorCodes.UI_ELEMENT_NOT_FOUND, "UI.${if (visible) "show" else "hide"}: element '$id' not found", file = uiFile)
        val bind = node.bind
        if (COLLAPSIBLE.contains(node.tag) && bind != null) {
            state.set(bind, visible)
            return
        }
        if (node.visible == visible) return
        node.visible = visible
        if (COLLAPSIBLE.contains(node.tag)) node.value = visible
        invalidate()
    }

    override fun uiNavigate(screen: String) {
        resolveScreen(screen)
        pendingAction = PendingAction("navigate", screen)
    }

    override fun uiBack() {
        if (history.isEmpty()) {
            throw MosaicException(ErrorCodes.UI_HISTORY_EMPTY, "UI.back: no previous screen in history", file = uiFile)
        }
        pendingAction = PendingAction("back")
    }

    override fun uiCanBack(): Boolean = history.isNotEmpty()

    override fun uiAlert(message: String) {
        val target = renderer ?: throw MosaicException(ErrorCodes.RENDER_ERROR, "UI.alert: no renderer is attached", file = uiFile)
        // Capture the trigger here (Wren executor thread): the main-thread alert must
        // animate from the press that asked for it, even if another click arrives first.
        val trigger = lastDispatchElement
        dispatcher { target.showAlert(message, trigger) }
    }

    override fun uiLog(message: String) {
        logger.info("[UI] $message")
    }

    override fun uiToast(message: String, action: String) {
        if (message.trim().isEmpty()) {
            throw MosaicException(ErrorCodes.UI_API_ERROR, "UI.toast: message must be a non-empty string", file = uiFile)
        }
        val handler = action.trim()
        if (handler.isNotEmpty() && !engine.hasAppMethod("$handler()")) {
            throw MosaicException(
                ErrorCodes.UI_EVENT_HANDLER_NOT_FOUND,
                "UI.toast: action '$handler' is not defined in class ${manifest?.appClass ?: "App"}",
                file = uiFile,
            )
        }
        val target = renderer ?: throw MosaicException(ErrorCodes.RENDER_ERROR, "UI.toast: no renderer is attached", file = uiFile)
        val label = if (handler.isEmpty()) null else actionLabel(handler)
        dispatcher {
            target.showToast(message, label) {
                if (handler.isNotEmpty()) executor.execute { runToastAction(handler) }
            }
        }
    }

    private fun runToastAction(handler: String) {
        try {
            engine.callApp(handler, manifest?.wrenEntry ?: "main.wren")
            runPendingAction()
        } catch (err: Throwable) {
            report(err.asMosaic(ErrorCodes.WREN_RUNTIME_ERROR, "Toast action '$handler' failed"))
        }
    }

    private fun actionLabel(handler: String): String {
        val spaced = handler.replace(Regex("[_-]+"), " ")
            .replace(Regex("([a-z0-9])([A-Z])"), "$1 $2")
            .replace(Regex("\\s+"), " ")
            .trim()
        if (spaced.isEmpty()) return "Action"
        return spaced[0].uppercase() + spaced.substring(1).lowercase()
    }

    // --- WrenHost: storage and i18n -------------------------------------------------

    override fun storageSet(key: String, value: String, kind: String) {
        storageStore().set(key, value, kind)
    }

    override fun storageGet(key: String): String? = storageStore().get(key)

    override fun storageRemove(key: String) {
        storageStore().remove(key)
    }

    override fun storageClear() {
        storageStore().clear()
    }

    private fun storageStore(): StorageStore = storage
        ?: throw MosaicException(ErrorCodes.RUNTIME_NOT_STARTED, "Storage is not ready: the app has not started")

    override fun i18nLocale(): String = i18n.locale

    override fun i18nSetLocale(locale: String) {
        setLocale(locale)
    }

    override fun i18nT(key: String): String = i18n.t(key)

    override fun i18nHas(key: String): Boolean = i18n.has(key)

    // --- WrenHost: HTTP -------------------------------------------------------------

    override fun http(url: String, onSuccess: String, onError: String) {
        val resolved = resolveHttpUrl(url)
        checkCallbackHandler(onSuccess, "success")
        val hasError = onError.isNotEmpty()
        if (hasError) checkCallbackHandler(onError, "error")
        executor.execute {
            try {
                val body = platform.http.get(resolved)
                later { deliverHttp(onSuccess, body) }
            } catch (err: Throwable) {
                if (hasError) {
                    later { deliverHttp(onError, err.message ?: err.toString()) }
                } else {
                    report(MosaicException(ErrorCodes.HTTP_ERROR, "HTTP.get failed for $resolved: ${err.message}", file = uiFile))
                }
            }
        }
    }

    private fun resolveHttpUrl(url: String): String {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) {
            throw MosaicException(ErrorCodes.UI_API_ERROR, "HTTP.get: url must be a non-empty string", file = uiFile)
        }
        if (Regex("^https?://", RegexOption.IGNORE_CASE).containsMatchIn(trimmed)) return trimmed
        if (Regex("^[A-Za-z][A-Za-z0-9+.-]*:").containsMatchIn(trimmed)) {
            throw MosaicException(
                ErrorCodes.UI_API_ERROR,
                "HTTP.get: unsupported URL scheme in '$trimmed' (only http and https are allowed)",
                file = uiFile,
            )
        }
        return PathUtil.resolve(uiUrl, trimmed)
    }

    private fun checkCallbackHandler(name: String, role: String) {
        if (name.isEmpty() || !engine.hasAppMethod("$name(_)")) {
            throw MosaicException(
                ErrorCodes.UI_EVENT_HANDLER_NOT_FOUND,
                "HTTP.get: $role callback '$name' is not defined in class ${manifest?.appClass ?: "App"}",
                file = uiFile,
            )
        }
    }

    private fun deliverHttp(handler: String, payload: String) {
        if (stopped) return
        try {
            engine.callAppWithString(handler, payload, manifest?.wrenEntry ?: "main.wren")
            runPendingAction()
        } catch (err: Throwable) {
            report(err.asMosaic(ErrorCodes.WREN_RUNTIME_ERROR, "HTTP callback '$handler' failed"))
        }
    }

    /** Queues work on the Wren executor after the current foreign call returns. */
    private fun later(block: () -> Unit) {
        executor.execute(block)
    }

    // --- WrenHost: platform and DOM -------------------------------------------------

    override fun web(op: Int, a: String, b: String, c: String, d: String, e: String): Any? = when (op) {
        in 0..17 -> platformOp(op, a, b, c, d, e)
        in 20..37 -> domOp(op, a, b, c, d, e)
        in 40..43 -> launcherOp(op, a, b)
        else -> throw MosaicException(ErrorCodes.UI_API_ERROR, "Unknown web API operation: $op")
    }

    private fun launcherOp(op: Int, a: String, b: String): Any? = when (op) {
        40 -> {
            platform.launcher.openPackage(AppLaunchPolicy.validatePackage(a).also { })
            null
        }
        41 -> platform.launcher.canOpenPackage(AppLaunchPolicy.validatePackage(a))
        42 -> {
            platform.launcher.openIntent(AppLaunchPolicy.openIntent(a, b.ifEmpty { null }))
            null
        }
        43 -> platform.launcher.packageName()
        else -> throw MosaicException(ErrorCodes.UI_API_ERROR, "Unknown AppLauncher operation: $op")
    }

    private fun platformOp(op: Int, a: String, b: String, c: String, d: String, e: String): Any? {
        when (op) {
            0 -> {
                platform.clipboard.write(a)
                if (b.isNotEmpty()) deliverLater(b, "")
                return null
            }
            1 -> {
                val text = platform.clipboard.read()
                return text
            }
            2 -> {
                platform.downloads.saveText(a, b, c.ifEmpty { null })
                return null
            }
            3 -> {
                platform.downloads.saveUrl(a, b.ifEmpty { null })
                return null
            }
            4 -> {
                if (a.isNotEmpty()) deliverLater(a, platform.device.batteryJson())
                return null
            }
            5 -> return platform.device.networkJson()
            6 -> {
                if (a.isNotEmpty()) deliverLater(a, platform.device.networkJson())
                return null
            }
            7 -> return platform.device.infoJson()
            8 -> return platform.appUrl() + uiFile
            9 -> return "/$uiFile"
            10 -> return ""
            11 -> return ""
            12, 13 -> {
                platform.launcher.openIntent(AppLaunchPolicy.openIntent(a, null))
                return null
            }
            14 -> {
                val spec = AppLaunchPolicy.openUrl(a, b == "true")
                if (spec.kind == IntentSpec.Kind.MAIN) platform.launcher.openPackage(spec.packageName!!)
                else platform.launcher.openIntent(spec)
                return null
            }
            15 -> return platform.notifications.permission()
            16 -> {
                platform.notifications.requestPermission { result -> if (a.isNotEmpty()) deliverLater(a, result) }
                return null
            }
            17 -> {
                platform.notifications.show(a, b)
                if (c.isNotEmpty()) deliverLater(c, "")
                return null
            }
            else -> throw MosaicException(ErrorCodes.UI_API_ERROR, "Unknown platform operation: $op")
        }
    }

    private fun deliverLater(handler: String, payload: String) {
        later { deliverHttp(handler, payload) }
    }

    private fun domOp(op: Int, a: String, b: String, c: String, d: String, e: String): Any? {
        return when (op) {
            20 -> domCreate(a, b)
            21 -> domCreateFromXml(a)
            22 -> { domInsert("append", a, b, null); null }
            23 -> { domInsert("prepend", a, b, null); null }
            24 -> { domInsert("before", a, b, c); null }
            25 -> { domReplace(a, b); null }
            26 -> { domRemove(a); null }
            27 -> { domClear(a); null }
            28 -> { domSetContent(a, b); null }
            29 -> { domSetAttr(a, b, c); null }
            30 -> lookup(a)?.attrs?.get(b) ?: ""
            31 -> { domRemoveAttr(a, b); null }
            32 -> { domSetText(a, b); null }
            33 -> lookup(a)?.let { textContent(it) } ?: throw notFound(a, "DOM.getText")
            34 -> lookup(a) != null
            35 -> lookup(a)?.childElements?.mapNotNull { it.id }?.joinToString(",") ?: ""
            36 -> lookup(a)?.parent?.id ?: ""
            37 -> { domOn(a, b, c); null }
            else -> throw MosaicException(ErrorCodes.UI_API_ERROR, "Unknown DOM operation: $op")
        }
    }

    // --- entry points used by the renderer (thread safe) ----------------------------

    /** Queues a click/change dispatch on the Wren executor. */
    fun requestDispatch(node: UiElement, type: String = "click") {
        lastDispatchElement = node
        executor.execute { dispatch(node, type) }
    }

    /** Queues UI.back() on the Wren executor and reports failures to the screen. */
    fun requestBack() {
        lastDispatchElement = null
        executor.execute {
            try {
                back()
            } catch (err: Throwable) {
                report(err.asMosaic(ErrorCodes.UI_NAVIGATE_FAILED, "Back navigation failed"))
            }
        }
    }

    /** Toggles a collapsible widget from the UI (accordion header, sheet grabber). */
    fun setVisibleFromUi(node: UiElement, visible: Boolean) {
        val bind = node.bind
        if (bind != null) {
            runCatching { state.set(bind, visible) }
                .onFailure { report(it.asMosaic(ErrorCodes.UI_STATE_TYPE_MISMATCH, "Toggle failed")) }
            return
        }
        if (node.visible == visible) return
        node.visible = visible
        node.value = visible
        invalidate()
    }

    // --- DOM ------------------------------------------------------------------------

    private fun lookup(id: String): UiElement? = idIndex[id] ?: detached[id]

    private fun requireNode(id: String, api: String): UiElement =
        lookup(id) ?: throw notFound(id, api)

    private fun notFound(id: String, api: String) = MosaicException(
        ErrorCodes.UI_ELEMENT_NOT_FOUND,
        "$api: no element with id '$id'",
        file = uiFile,
    )

    private fun nextId(): String {
        domCounter++
        var candidate = "dom$domCounter"
        while (idIndex.containsKey(candidate) || detached.containsKey(candidate)) {
            domCounter++
            candidate = "dom$domCounter"
        }
        return candidate
    }

    private fun register(node: UiElement, id: String) {
        node.id = id
        node.attrs["id"] = id
        detached[id] = node
    }

    private fun domCreate(tag: String, id: String) {
        val schema = Components.get(tag)
            ?: throw MosaicException(ErrorCodes.UI_UNKNOWN_COMPONENT, "DOM.create: unknown component <$tag>", file = uiFile)
        val node = UiElement(tag, LinkedHashMap(), LinkedHashMap(), ArrayList(), SourceLocation("<dom>", 0, 0))
        node.kind = schema.kind
        val assigned = id.ifEmpty { nextId() }
        if (!Regex("^[A-Za-z_][A-Za-z0-9_-]*$").matches(assigned)) {
            throw MosaicException(ErrorCodes.UI_API_ERROR, "DOM.create: '$assigned' is not a valid element id", file = uiFile)
        }
        if (lookup(assigned) != null) {
            throw MosaicException(ErrorCodes.UI_DUPLICATE_ID, "DOM.create: id '$assigned' is already in use", file = uiFile)
        }
        register(node, assigned)
        return
    }

    private fun domCreateFromXml(xml: String): String {
        val nodes = UiParser.parseFragment(xml, "<dom>")
        val root = nodes.filterIsInstance<UiElement>().firstOrNull()
            ?: throw MosaicException(ErrorCodes.UI_PARSE_ERROR, "DOM.createFromXml: the fragment must contain one element", file = uiFile)
        Validator.validateUiFragment(root, "<dom>", null, allowOrphans = true)
        val assigned = root.id ?: nextId()
        if (lookup(assigned) != null) {
            throw MosaicException(ErrorCodes.UI_DUPLICATE_ID, "DOM.createFromXml: id '$assigned' is already in use", file = uiFile)
        }
        register(root, assigned)
        return assigned
    }

    private fun insertionNodes(idOrXml: String): List<UiNode> {
        val trimmed = idOrXml.trim()
        if (trimmed.startsWith("<")) {
            return UiParser.parseFragment(trimmed, "<dom>").onEach { node ->
                if (node is UiElement) Validator.validateUiFragment(node, "<dom>", null, allowOrphans = true)
            }
        }
        val node = lookup(trimmed) ?: throw notFound(trimmed, "DOM.insert")
        return listOf(node)
    }

    private fun domInsert(position: String, parentId: String, idOrXml: String, refId: String?) {
        val parent = requireNode(parentId, "DOM.$position")
        val nodes = insertionNodes(idOrXml)
        for (node in nodes) Validator.validateInsertion(parent, node)
        val ref = refId?.takeIf { it.isNotEmpty() }?.let { requireNode(it, "DOM.insertBefore") }
        val index = when (position) {
            "append" -> parent.children.size
            "prepend" -> 0
            else -> if (ref == null) parent.children.size else parent.children.indexOf(ref).let { if (it < 0) parent.children.size else it }
        }
        for ((offset, node) in nodes.withIndex()) {
            node.parent?.detach()
            node.parent = parent
            parent.children.add(index + offset, node)
            activate(node, parent)
        }
        Validator.validateParentChildren(parent, parent.children, "<dom>")
        invalidate()
    }

    private fun activate(node: UiNode, parent: UiElement) {
        when (node) {
            is UiText -> Unit
            is UiElement -> walkElements(node) { current ->
                detached.remove(current.id)
                current.id?.let { idIndex[it] = current }
                if (current.value == "") current.value = initialValue(current)
            }
        }
    }

    private fun deactivate(node: UiNode) {
        if (node !is UiElement) return
        walkElements(node) { current ->
            current.id?.let { idIndex.remove(it) }
            eventHandlers.remove(current)
            current.id?.let { dynamicEvents.remove(it) }?.let { detached[current.id!!] = current }
        }
    }

    private fun domReplace(targetId: String, idOrXml: String) {
        val target = requireNode(targetId, "DOM.replace")
        val parent = target.parent
            ?: throw MosaicException(ErrorCodes.UI_API_ERROR, "DOM.replace: '$targetId' has no parent", file = uiFile)
        val nodes = insertionNodes(idOrXml)
        for (node in nodes) Validator.validateInsertion(parent, node)
        val index = parent.children.indexOf(target)
        deactivate(target)
        parent.children.removeAt(index)
        for ((offset, node) in nodes.withIndex()) {
            node.parent?.detach()
            node.parent = parent
            parent.children.add(index + offset, node)
            activate(node, parent)
        }
        Validator.validateParentChildren(parent, parent.children, "<dom>")
        invalidate()
    }

    private fun domRemove(id: String) {
        val node = requireNode(id, "DOM.remove")
        if (node === tree) throw MosaicException(ErrorCodes.UI_API_ERROR, "DOM.remove: cannot remove the root <window>", file = uiFile)
        val parent = node.parent
        deactivate(node)
        node.detach()
        if (parent != null) Validator.validateParentChildren(parent, parent.children, "<dom>")
        invalidate()
    }

    private fun domClear(parentId: String) {
        val parent = requireNode(parentId, "DOM.clear")
        val removed = parent.children.toList()
        for (node in removed) deactivate(node)
        parent.children.clear()
        if (Components.get(parent.tag)?.childrenOnly == null) {
            invalidate()
            return
        }
        throw MosaicException(
            ErrorCodes.UI_INVALID_CHILD,
            "Component <${parent.tag}> requires at least one ${Components.get(parent.tag)!!.childrenOnly!!.joinToString(" / ") { "<$it>" }} child",
            file = uiFile,
            element = elementLabel(parent),
        )
    }

    private fun domSetContent(parentId: String, xml: String) {
        val parent = requireNode(parentId, "DOM.setContent")
        val nodes = UiParser.parseFragment(xml, "<dom>")
        for (node in nodes) Validator.validateInsertion(parent, node)
        val removed = parent.children.toList()
        for (node in removed) deactivate(node)
        parent.children.clear()
        for (node in nodes) {
            node.parent = parent
            parent.children.add(node)
            activate(node, parent)
        }
        Validator.validateParentChildren(parent, parent.children, "<dom>")
        invalidate()
    }

    private fun domSetText(id: String, text: String) {
        val node = requireNode(id, "DOM.setText")
        val schema = Components.get(node.tag)
        if (schema == null || !schema.allowsText) {
            throw MosaicException(
                ErrorCodes.UI_INVALID_CHILD,
                "DOM.setText: <${node.tag}> cannot contain text",
                file = uiFile,
                element = elementLabel(node),
            )
        }
        node.setTextContent(text)
        if (shouldSyncValue(node)) {
            node.value = text.trim()
            node.bind?.let { runCatching { state.set(it, node.value) } }
        }
        invalidate()
    }

    private fun shouldSyncValue(node: UiElement): Boolean =
        node.bind == null && TEXT_VALUE_TAGS.contains(node.tag)

    private fun domSetAttr(id: String, key: String, value: String) {
        val node = requireNode(id, "DOM.setAttr")
        Validator.validateAttrChange(node, key, value, "<dom>")
        node.attrs[key] = value
        node.attrLocations[key] = SourceLocation("<dom>", node.location.line, node.location.column)
        when (key) {
            "id" -> {
                node.id?.let { idIndex.remove(it) }
                node.id = value
                idIndex[value] = node
            }
            "bind" -> node.bind = value
            "on-click" -> node.handler = value
            "on-change" -> node.changeHandler = value
            "to" -> node.to = value
            "toggle" -> node.toggle = value
            "transition" -> node.transition = value
            "selected" -> node.selected = value == "true"
            "disabled" -> node.disabled = value == "true"
            "open" -> if (COLLAPSIBLE.contains(node.tag)) {
                node.visible = value == "true"
                node.value = value == "true"
            }
        }
        invalidate()
    }

    private fun domRemoveAttr(id: String, key: String) {
        val node = requireNode(id, "DOM.removeAttr")
        Validator.validateAttrRemoval(node, key, "<dom>")
        node.attrs.remove(key)
        node.attrLocations.remove(key)
        when (key) {
            "id" -> { node.id?.let { idIndex.remove(it) }; node.id = null }
            "bind" -> node.bind = null
            "on-click" -> node.handler = null
            "on-change" -> node.changeHandler = null
            "to" -> node.to = null
            "toggle" -> node.toggle = null
        }
        invalidate()
    }

    private fun domOn(id: String, eventName: String, callback: String) {
        requireNode(id, "DOM.on")
        if (eventName.isEmpty()) throw MosaicException(ErrorCodes.UI_API_ERROR, "DOM.on: event name must not be empty", file = uiFile)
        if (!engine.hasAppMethod("$callback()")) {
            throw MosaicException(
                ErrorCodes.UI_EVENT_HANDLER_NOT_FOUND,
                "DOM.on: '$callback' is not defined in class ${manifest?.appClass ?: "App"}",
                file = uiFile,
            )
        }
        dynamicEvents.getOrPut(id) { LinkedHashMap() }[eventName] = callback
        val node = requireNode(id, "DOM.on")
        registerEvent(node, eventName, callback)
    }

    // --- helpers --------------------------------------------------------------------

    private fun decodeUiValue(rawValue: String, kind: String): Any = when (kind) {
        "string" -> rawValue
        "number" -> rawValue.toDoubleOrNull()?.takeIf { it.isFinite() }
            ?: throw MosaicException(ErrorCodes.UI_STATE_TYPE_MISMATCH, "UI.set: invalid number value '$rawValue'")
        "bool" -> rawValue == "true"
        else -> throw MosaicException(ErrorCodes.UI_API_ERROR, "UI.set: unsupported value kind '$kind'")
    }

    private fun typeName(value: Any): String = when (value) {
        is String -> "string"
        is Boolean -> "boolean"
        is Number -> "number"
        else -> value::class.java.simpleName
    }

    fun report(error: MosaicException) {
        errors.add(error)
        logger.error(error.describe())
        val target = renderer ?: return
        dispatcher { target.showError(error) }
    }

    /** Resolves an image path (relative to the current UI file). */
    fun resolveImage(src: String): Any? {
        val path = PathUtil.resolve(uiUrl, src)
        return platform.images.load(path)
    }

    companion object {
        const val MAX_EMBED_DEPTH = 5
        val TEXT_LOCALIZABLE = setOf("text", "badge", "button", "chip", "list-item", "chat-bubble")
        val TEXT_VALUE_TAGS = setOf("text", "badge", "button", "chip", "textarea", "list-item", "chat-bubble")
    }
}
