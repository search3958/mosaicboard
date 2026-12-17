package dev.mosaicboard.runtime

import com.dylibso.chicory.runtime.HostFunction
import com.dylibso.chicory.runtime.ImportValues
import com.dylibso.chicory.runtime.Instance
import com.dylibso.chicory.runtime.Memory
import com.dylibso.chicory.wasm.Parser
import com.dylibso.chicory.wasm.types.ValueType

/** One compile/runtime/stack entry reported by the Wren bridge. */
data class WrenErrorEntry(val type: String, val module: String, val line: Int, val message: String)

/**
 * The host side of the UI API. [MosaicRuntime] implements it; the engine only
 * marshals strings so policy stays in one place.
 */
interface WrenHost {
    fun uiSet(id: String, value: String, kind: String)
    fun uiGet(id: String): String
    fun uiShow(id: String)
    fun uiHide(id: String)
    fun uiNavigate(screen: String)
    fun uiBack()
    fun uiCanBack(): Boolean
    fun uiAlert(message: String)
    fun uiLog(message: String)
    fun uiToast(message: String, action: String)
    fun storageSet(key: String, value: String, kind: String)
    fun storageGet(key: String): String?
    fun storageRemove(key: String)
    fun storageClear()
    fun i18nLocale(): String
    fun i18nSetLocale(locale: String)
    fun i18nT(key: String): String
    fun i18nHas(key: String): Boolean
    fun http(url: String, onSuccess: String, onError: String)
    /** Web/platform/DOM bridge. Returns a String, a Boolean, or null (void). */
    fun web(op: Int, a: String, b: String, c: String, d: String, e: String): Any?
}

/**
 * Runs the official Wren VM compiled to WebAssembly (wren/dist/mosaicboard-wren-android.wasm)
 * inside the JVM with Chicory. Nothing about Wren is reimplemented: the module
 * is the same artifact the web runtime loads, plus the Android AppLauncher
 * bindings.
 */
class WrenEngine(
    private val wasmBytes: ByteArray,
    private val onOutput: ((String) -> Unit)? = null,
    private val onError: ((WrenErrorEntry) -> Unit)? = null,
) {
    var host: WrenHost? = null

    private var instance: Instance? = null
    private var started = false
    private var errorEntries = ArrayList<WrenErrorEntry>()
    private var uiError: MosaicException? = null
    private var outputBuffer = StringBuilder()

    companion object {
        const val WASM_RESOURCE = "mosaicboard-wren-android.wasm"

        /** Loads the Wren module bundled with the runtime. */
        fun fromBundledModule(
            onOutput: ((String) -> Unit)? = null,
            onError: ((WrenErrorEntry) -> Unit)? = null,
        ): WrenEngine {
            val stream = WrenEngine::class.java.classLoader?.getResourceAsStream(WASM_RESOURCE)
                ?: throw MosaicException(
                    ErrorCodes.WREN_LOAD_ERROR,
                    "Wren WebAssembly module not found in the runtime resources ($WASM_RESOURCE); run wren/build.sh with MB_ANDROID=1",
                )
            return WrenEngine(stream.use { it.readBytes() }, onOutput, onError)
        }
    }

    private fun i32(vararg values: Int): List<ValueType> = List(values.size) { ValueType.I32 }

    private fun hostFunction(
        module: String,
        name: String,
        params: List<ValueType>,
        results: List<ValueType>,
        handle: (Instance, LongArray) -> LongArray,
    ) = HostFunction(module, name, params, results) { inst, args -> handle(inst, args) }

    private fun createInstance(): Instance {
        val imports = ImportValues.builder()
            .addFunction(
                hostFunction("env", "mb_host_output", i32(0, 0), emptyList()) { inst, args ->
                    hostOutput(inst, args[0].toInt(), args[1].toInt())
                    LongArray(0)
                },
                hostFunction("env", "mb_host_error", i32(0, 0, 0, 0, 0, 0), emptyList()) { inst, args ->
                    hostError(
                        inst,
                        args[0].toInt(),
                        args[1].toInt(),
                        args[2].toInt(),
                        args[3].toInt(),
                        args[4].toInt(),
                        args[5].toInt(),
                    )
                    LongArray(0)
                },
                hostFunction("env", "mb_host_ui", i32(0, 0, 0, 0, 0, 0, 0, 0, 0), i32(0)) { inst, args ->
                    hostUi(inst, args)
                },
                hostFunction("env", "mb_host_http", i32(0, 0, 0, 0, 0, 0, 0, 0), i32(0)) { inst, args ->
                    hostHttp(inst, args)
                },
                hostFunction("env", "mb_host_web", i32(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0), i32(0)) { inst, args ->
                    hostWeb(inst, args)
                },
                hostFunction("wasi_snapshot_preview1", "clock_time_get", listOf(ValueType.I32, ValueType.I64, ValueType.I32), i32(0)) { inst, args ->
                    clockTimeGet(inst, args[2].toInt())
                },
                hostFunction("wasi_snapshot_preview1", "poll_oneoff", i32(0, 0, 0, 0), i32(0)) { _, _ ->
                    longArrayOf(0)
                },
            )
            .build()

        return try {
            Instance.builder(Parser.parse(wasmBytes))
                .withImportValues(imports)
                .withInitialize(true)
                .withStart(false)
                .build()
        } catch (err: Throwable) {
            throw MosaicException(
                ErrorCodes.WREN_LOAD_ERROR,
                "Failed to instantiate Wren WebAssembly module: ${err.message}",
                cause = err,
            )
        }
    }

    private fun requireInstance(): Instance = instance ?: createInstance().also { instance = it }

    private fun memory(inst: Instance): Memory = inst.memory()

    private fun readString(inst: Instance, ptr: Int, len: Int): String {
        if (len <= 0) return ""
        return String(memory(inst).readBytes(ptr, len), Charsets.UTF_8)
    }

    private fun writeOut(inst: Instance, outPtr: Int, outCap: Int, text: String): Int {
        val bytes = text.toByteArray(Charsets.UTF_8)
        if (bytes.size > outCap - 1) {
            writeError(inst, outPtr, outCap, "UI.get: returned value is too large (${bytes.size} bytes, limit ${outCap - 1})")
            return -1
        }
        val mem = memory(inst)
        mem.write(outPtr, bytes)
        mem.writeByte(outPtr + bytes.size, 0)
        return bytes.size
    }

    private fun writeError(inst: Instance, outPtr: Int, outCap: Int, message: String) {
        val bytes = message.toByteArray(Charsets.UTF_8)
        val length = minOf(bytes.size, maxOf(outCap - 1, 0))
        val mem = memory(inst)
        if (length > 0) mem.write(outPtr, bytes.copyOf(length))
        if (outCap > 0) mem.writeByte(outPtr + length, 0)
    }

    // --- host callbacks -----------------------------------------------------------

    private fun hostOutput(inst: Instance, ptr: Int, len: Int) {
        outputBuffer.append(readString(inst, ptr, len))
        val text = outputBuffer.toString()
        val lines = text.split('\n')
        outputBuffer = StringBuilder(lines.last())
        for (line in lines.dropLast(1)) onOutput?.invoke(line)
    }

    private fun hostError(inst: Instance, type: Int, modulePtr: Int, moduleLen: Int, line: Int, msgPtr: Int, msgLen: Int) {
        val names = listOf("compile", "runtime", "stack")
        val entry = WrenErrorEntry(
            type = names.getOrElse(type) { "unknown($type)" },
            module = readString(inst, modulePtr, moduleLen),
            line = line,
            message = readString(inst, msgPtr, msgLen),
        )
        errorEntries.add(entry)
        onError?.invoke(entry)
    }

    private fun hostUi(inst: Instance, args: LongArray): LongArray {
        val op = args[0].toInt()
        val a = readString(inst, args[1].toInt(), args[2].toInt())
        val b = readString(inst, args[3].toInt(), args[4].toInt())
        val kind = readString(inst, args[5].toInt(), args[6].toInt())
        val outPtr = args[7].toInt()
        val outCap = args[8].toInt()
        val api = host ?: return fail(inst, outPtr, outCap, MosaicException(ErrorCodes.RUNTIME_NOT_STARTED, "UI API is not attached to the Wren engine"))
        return try {
            when (op) {
                0 -> { api.uiSet(a, b, kind); zero() }
                1 -> longArrayOf(writeOut(inst, outPtr, outCap, api.uiGet(a)).toLong())
                2 -> { api.uiShow(a); zero() }
                3 -> { api.uiHide(a); zero() }
                4 -> { api.uiNavigate(a); zero() }
                5 -> { api.uiAlert(a); zero() }
                6 -> { api.uiLog(a); zero() }
                7 -> { api.uiBack(); zero() }
                8 -> longArrayOf(writeOut(inst, outPtr, outCap, if (api.uiCanBack()) "true" else "false").toLong())
                9 -> { api.uiToast(a, b); zero() }
                10 -> { api.storageSet(a, b, kind); zero() }
                11 -> longArrayOf(writeOut(inst, outPtr, outCap, api.storageGet(a) ?: "").toLong())
                12 -> { api.storageRemove(a); zero() }
                13 -> { api.storageClear(); zero() }
                14 -> longArrayOf(writeOut(inst, outPtr, outCap, api.i18nLocale()).toLong())
                15 -> { api.i18nSetLocale(a); zero() }
                16 -> longArrayOf(writeOut(inst, outPtr, outCap, api.i18nT(a)).toLong())
                17 -> longArrayOf(writeOut(inst, outPtr, outCap, if (api.i18nHas(a)) "true" else "false").toLong())
                else -> throw MosaicException(ErrorCodes.UI_API_ERROR, "Unknown UI API operation: $op")
            }
        } catch (err: Throwable) {
            fail(inst, outPtr, outCap, err.asMosaic(ErrorCodes.UI_API_ERROR, "UI API call failed"))
        }
    }

    private fun hostHttp(inst: Instance, args: LongArray): LongArray {
        val url = readString(inst, args[0].toInt(), args[1].toInt())
        val ok = readString(inst, args[2].toInt(), args[3].toInt())
        val err = readString(inst, args[4].toInt(), args[5].toInt())
        val outPtr = args[6].toInt()
        val outCap = args[7].toInt()
        val api = host ?: return fail(inst, outPtr, outCap, MosaicException(ErrorCodes.RUNTIME_NOT_STARTED, "HTTP API is not attached to the Wren engine"))
        return try {
            api.http(url, ok, err)
            zero()
        } catch (error: Throwable) {
            fail(inst, outPtr, outCap, error.asMosaic(ErrorCodes.HTTP_ERROR, "HTTP.get failed"))
        }
    }

    private fun hostWeb(inst: Instance, args: LongArray): LongArray {
        val op = args[0].toInt()
        val a = readString(inst, args[1].toInt(), args[2].toInt())
        val b = readString(inst, args[3].toInt(), args[4].toInt())
        val c = readString(inst, args[5].toInt(), args[6].toInt())
        val d = readString(inst, args[7].toInt(), args[8].toInt())
        val e = readString(inst, args[9].toInt(), args[10].toInt())
        val outPtr = args[11].toInt()
        val outCap = args[12].toInt()
        val api = host ?: return fail(inst, outPtr, outCap, MosaicException(ErrorCodes.RUNTIME_NOT_STARTED, "Web API is not attached to the Wren engine"))
        return try {
            when (val result = api.web(op, a, b, c, d, e)) {
                is String -> longArrayOf(writeOut(inst, outPtr, outCap, result).toLong())
                is Boolean -> longArrayOf(writeOut(inst, outPtr, outCap, if (result) "true" else "false").toLong())
                else -> zero()
            }
        } catch (err: Throwable) {
            fail(inst, outPtr, outCap, err.asMosaic(ErrorCodes.UI_API_ERROR, "Platform call failed"))
        }
    }

    private fun zero(): LongArray = longArrayOf(0)

    private fun fail(inst: Instance, outPtr: Int, outCap: Int, error: MosaicException): LongArray {
        uiError = error
        writeError(inst, outPtr, outCap, "${error.code}: ${error.message}")
        return longArrayOf(-1)
    }

    private fun clockTimeGet(inst: Instance, outPtr: Int): LongArray {
        val nanos = System.currentTimeMillis() * 1_000_000L
        memory(inst).writeLong(outPtr, nanos)
        return longArrayOf(0)
    }

    // --- exported functions -------------------------------------------------------

    fun init() {
        if (started) return
        val inst = requireInstance()
        val result = inst.export("mb_wren_init").apply()[0].toInt()
        if (result != 0) {
            throw MosaicException(ErrorCodes.WREN_LOAD_ERROR, "Failed to initialize the Wren VM (memory allocation failed)")
        }
        started = true
    }

    val isStarted: Boolean get() = started

    fun version(): Triple<Int, Int, Int>? {
        val inst = instance ?: return null
        val number = inst.export("mb_version").apply()[0].toInt()
        return Triple(number / 1_000_000, (number / 1_000) % 1_000, number % 1_000)
    }

    private fun alloc(inst: Instance, bytes: ByteArray): Int {
        val ptr = inst.export("mb_alloc").apply(maxOf(bytes.size, 1).toLong())[0].toInt()
        if (ptr == 0) throw MosaicException(ErrorCodes.WREN_RUNTIME_ERROR, "WebAssembly memory allocation failed (out of memory)")
        if (bytes.isNotEmpty()) memory(inst).write(ptr, bytes)
        return ptr
    }

    private fun <T> withStrings(strings: List<String>, block: (IntArray, IntArray) -> T): T {
        val inst = requireInstance()
        val encoded = strings.map { it.toByteArray(Charsets.UTF_8) }
        val ptrs = IntArray(encoded.size)
        try {
            encoded.forEachIndexed { index, bytes -> ptrs[index] = alloc(inst, bytes) }
            return block(ptrs, IntArray(encoded.size) { encoded[it].size })
        } finally {
            for (ptr in ptrs) {
                if (ptr != 0) runCatching { inst.export("mb_free").apply(ptr.toLong()) }
            }
        }
    }

    fun interpret(module: String, source: String, fileLabel: String) {
        init()
        errorEntries = ArrayList()
        val result = withStrings(listOf(module, source)) { ptrs, lens ->
            requireInstance().export("mb_wren_interpret")
                .apply(ptrs[0].toLong(), lens[0].toLong(), ptrs[1].toLong(), lens[1].toLong())[0].toInt()
        }
        when (result) {
            0 -> return
            1 -> throw buildError(ErrorCodes.WREN_COMPILE_ERROR, fileLabel)
            2 -> throw buildError(ErrorCodes.WREN_RUNTIME_ERROR, fileLabel)
            else -> throw MosaicException(
                ErrorCodes.WREN_LOAD_ERROR,
                "Wren interpret failed at the bridge level (code $result)",
                file = fileLabel,
            )
        }
    }

    fun hasVariable(module: String, name: String): Boolean = withStrings(listOf(module, name)) { ptrs, lens ->
        requireInstance().export("mb_wren_has_variable")
            .apply(ptrs[0].toLong(), lens[0].toLong(), ptrs[1].toLong(), lens[1].toLong())[0].toInt() == 1
    }

    fun instantiate(className: String, fileLabel: String = "main.wren") {
        errorEntries = ArrayList()
        uiError = null
        val result = withStrings(listOf(className)) { ptrs, lens ->
            requireInstance().export("mb_wren_instantiate").apply(ptrs[0].toLong(), lens[0].toLong())[0].toInt()
        }
        when (result) {
            0 -> return
            2 -> throw buildError(ErrorCodes.WREN_APP_INSTANTIATION_ERROR, fileLabel)
            -20 -> throw MosaicException(
                ErrorCodes.WREN_APP_NOT_FOUND,
                "Class '$className' is not defined in module main",
                file = fileLabel,
            )
            else -> throw MosaicException(
                ErrorCodes.WREN_APP_INSTANTIATION_ERROR,
                "Failed to instantiate class '$className' (bridge code $result)",
                file = fileLabel,
            )
        }
    }

    fun hasInstance(): Boolean = instance?.export("mb_wren_has_instance")?.apply()?.get(0)?.toInt() == 1

    fun hasMethod(className: String, signature: String, isStatic: Boolean = false): Boolean =
        withStrings(listOf(className, signature)) { ptrs, lens ->
            requireInstance().export("mb_wren_has_method")
                .apply(ptrs[0].toLong(), lens[0].toLong(), ptrs[1].toLong(), lens[1].toLong(), if (isStatic) 1L else 0L)[0].toInt() == 1
        }

    /** Stack-safe check for a method on the instantiated App class. */
    fun hasAppMethod(signature: String): Boolean = withStrings(listOf(signature)) { ptrs, lens ->
        requireInstance().export("mb_wren_has_app_method").apply(ptrs[0].toLong(), lens[0].toLong())[0].toInt() == 1
    }

    fun callApp(methodName: String, fileLabel: String = "main.wren") {
        errorEntries = ArrayList()
        uiError = null
        val result = withStrings(listOf(methodName)) { ptrs, lens ->
            requireInstance().export("mb_wren_call").apply(ptrs[0].toLong(), lens[0].toLong())[0].toInt()
        }
        when (result) {
            0 -> return
            2 -> throw buildError(ErrorCodes.WREN_RUNTIME_ERROR, fileLabel)
            else -> throw MosaicException(ErrorCodes.WREN_RUNTIME_ERROR, "Failed to call '$methodName' (bridge code $result)", file = fileLabel)
        }
    }

    fun callAppWithString(methodName: String, arg: String, fileLabel: String = "main.wren") {
        errorEntries = ArrayList()
        uiError = null
        val result = withStrings(listOf(methodName, arg)) { ptrs, lens ->
            requireInstance().export("mb_wren_call_string")
                .apply(ptrs[0].toLong(), lens[0].toLong(), ptrs[1].toLong(), lens[1].toLong())[0].toInt()
        }
        when (result) {
            0 -> return
            2 -> throw buildError(ErrorCodes.WREN_RUNTIME_ERROR, fileLabel)
            else -> throw MosaicException(ErrorCodes.WREN_RUNTIME_ERROR, "Failed to call '$methodName' (bridge code $result)", file = fileLabel)
        }
    }

    val lastUiError: MosaicException? get() = uiError

    fun shutdown() {
        val inst = instance ?: return
        runCatching { inst.export("mb_wren_shutdown").apply() }
        started = false
    }

    private fun stripModulePrefix(message: String, module: String): String {
        if (module.isEmpty()) return message
        val prefix = "[$module"
        if (!message.startsWith(prefix)) return message
        val close = message.indexOf(']')
        return if (close >= 0) message.substring(close + 1).trim() else message
    }

    private fun buildError(defaultCode: String, fileLabel: String): MosaicException {
        val compile = errorEntries.filter { it.type == "compile" }
        val runtime = errorEntries.firstOrNull { it.type == "runtime" }
        val stack = errorEntries.filter { it.type == "stack" }

        if (compile.isNotEmpty()) {
            val first = compile.first()
            val firstMessage = stripModulePrefix(first.message, first.module.ifEmpty { "main" })
            val message = if (compile.size > 1) {
                "$firstMessage (+${compile.size - 1} more compile error${if (compile.size > 2) "s" else ""})"
            } else {
                firstMessage
            }
            return MosaicException(
                ErrorCodes.WREN_COMPILE_ERROR,
                message,
                file = fileLabel,
                line = first.line.takeIf { it >= 0 },
            )
        }

        val runtimeMessage = runtime?.let { stripModulePrefix(it.message, it.module.ifEmpty { "main" }) }
            ?: "Wren runtime error"
        var line: Int? = null
        for (entry in stack) {
            val isPreludeWrapper = Regex("^get_?\\(").containsMatchIn(entry.message)
            if (entry.line > 0 && !isPreludeWrapper) { line = entry.line; break }
        }
        val ui = uiError
        if (ui != null) {
            return MosaicException(
                ui.code.ifEmpty { ErrorCodes.WREN_RUNTIME_ERROR },
                ui.message,
                file = fileLabel,
                line = line,
                element = ui.element,
                cause = MosaicException(ErrorCodes.WREN_RUNTIME_ERROR, runtimeMessage),
            )
        }
        return MosaicException(defaultCode, runtimeMessage, file = fileLabel, line = line)
    }
}
