// JavaScript side of the official Wren VM (compiled to WebAssembly by
// wren/build.sh). Handles string marshalling and maps low-level callback
// payloads into MosaicError instances. No DOM or Node APIs are used here.

import { MosaicError, ErrorCodes } from './errors.js';

/** Wren prelude declaring the UI API. Interpreted into module "main" before main.wren. */
export const UI_PRELUDE = `class UI {
  foreign static set(id, value)
  foreign static get(id)
  foreign static show(id)
  foreign static hide(id)
  foreign static navigate(screen)
  foreign static alert(message)
  foreign static log(message)
  foreign static back()
  foreign static canBack()
  foreign static toast_(message, action)

  // UI.toast(message) shows a snackbar; the optional second argument names a
  // method on the App that runs when the action is pressed.
  static toast(message) { toast_(message, null) }
  static toast(message, action) { toast_(message, action) }
  static snackbar(message) { toast_(message, null) }
  static snackbar(message, action) { toast_(message, action) }
}

class Storage {
  foreign static set(key, value)
  foreign static get(key)
  foreign static remove(key)
  foreign static clear()
}

class HTTP {
  foreign static get_(url, onSuccess, onError)
  static get(url, onSuccess) { get_(url, onSuccess, null) }
  static get(url, onSuccess, onError) { get_(url, onSuccess, onError) }
}

class I18n {
  foreign static locale_()
  foreign static setLocale_(locale)
  foreign static t_(key)
  foreign static has_(key)

  // Active locale tag, e.g. "ja".
  static locale { locale_() }
  // Switches language and re-localises the mounted screen.
  static setLocale(locale) { setLocale_(locale) }
  // Looks up a resource key, falling back to the default locale then the key.
  static t(key) { t_(key) }
  static has(key) { has_(key) }
}
`;

const ERROR_TYPE_NAMES = ['compile', 'runtime', 'stack'];
const encoder = new TextEncoder();
const decoder = new TextDecoder();

export class WrenEngine {
  constructor({ onOutput = null, onError = null } = {}) {
    this.onOutput = onOutput;
    this.onError = onError;
    this.instance = null;
    this.exports = null;
    this.memory = null;
    this.ui = null;
    this._started = false;
    this._errorEntries = [];
    this._uiError = null;
    this._outputBuffer = '';
  }

  /**
   * Fetches and instantiates the wasm module.
   * @param {string} url
   * @param {{onOutput?: Function}} [options]
   */
  static async load(url, options = {}) {
    let response;
    try {
      response = await fetch(url);
    } catch (err) {
      throw new MosaicError(ErrorCodes.WREN_LOAD_ERROR, `Failed to fetch Wren WebAssembly module: ${url}`, {
        cause: err?.message ?? String(err),
      });
    }
    if (!response.ok) {
      throw new MosaicError(
        ErrorCodes.WREN_LOAD_ERROR,
        `Failed to load Wren WebAssembly module: ${url} (HTTP ${response.status})`,
      );
    }
    const bytes = await response.arrayBuffer();
    return WrenEngine.fromBytes(bytes, options);
  }

  /** Instantiates the wasm module from raw bytes (browser, Node, tests). */
  static fromBytes(bytes, options = {}) {
    const engine = new WrenEngine(options);
    const imports = {
      env: {
        mb_host_output: (ptr, len) => engine._hostOutput(ptr, len),
        mb_host_error: (type, modulePtr, moduleLen, line, msgPtr, msgLen) => {
          engine._hostError(type, modulePtr, moduleLen, line, msgPtr, msgLen);
        },
        mb_host_ui: (op, aPtr, aLen, bPtr, bLen, kindPtr, kindLen, outPtr, outCap) => (
          engine._hostUi(op, aPtr, aLen, bPtr, bLen, kindPtr, kindLen, outPtr, outCap)
        ),
        mb_host_http: (urlPtr, urlLen, okPtr, okLen, errPtr, errLen, outPtr, outCap) => (
          engine._hostHttp(urlPtr, urlLen, okPtr, okLen, errPtr, errLen, outPtr, outCap)
        ),
      },
      wasi_snapshot_preview1: {
        clock_time_get: (clockId, precision, outPtr) => engine._wasiClockTimeGet(outPtr),
        poll_oneoff: () => 0,
      },
    };
    let instance;
    try {
      const module = new WebAssembly.Module(bytes);
      instance = new WebAssembly.Instance(module, imports);
    } catch (err) {
      throw new MosaicError(ErrorCodes.WREN_LOAD_ERROR, 'Failed to instantiate Wren WebAssembly module', {
        cause: err?.message ?? String(err),
      });
    }
    engine.instance = instance;
    engine.exports = instance.exports;
    engine.memory = instance.exports.memory;
    if (typeof instance.exports._initialize === 'function') instance.exports._initialize();
    return engine;
  }

  /** Attaches the runtime UI API implementation (object with set/get/show/...). */
  attachUi(ui) {
    this.ui = ui;
  }

  init() {
    if (this._started) return;
    if (!this.exports) throw new MosaicError(ErrorCodes.WREN_LOAD_ERROR, 'Wren module is not instantiated');
    const result = this.exports.mb_wren_init();
    if (result !== 0) {
      throw new MosaicError(ErrorCodes.WREN_LOAD_ERROR, 'Failed to initialize the Wren VM (memory allocation failed)');
    }
    this._started = true;
  }

  get started() {
    return this._started;
  }

  version() {
    if (!this.exports) return null;
    const number = this.exports.mb_version();
    return {
      major: Math.floor(number / 1000000),
      minor: Math.floor(number / 1000) % 1000,
      patch: number % 1000,
    };
  }

  // --- wasm memory helpers ---------------------------------------------------------

  _view() {
    return new Uint8Array(this.memory.buffer);
  }

  _readString(ptr, len) {
    if (len <= 0) return '';
    const bytes = new Uint8Array(this.memory.buffer, ptr, len);
    return decoder.decode(bytes);
  }

  _writeBytes(ptr, bytes) {
    new Uint8Array(this.memory.buffer, ptr, bytes.length).set(bytes);
  }

  _alloc(bytesOrLength) {
    const length = typeof bytesOrLength === 'number' ? bytesOrLength : bytesOrLength.length;
    const ptr = this.exports.mb_alloc(Math.max(length, 1));
    if (!ptr) {
      throw new MosaicError(ErrorCodes.WREN_RUNTIME_ERROR, 'WebAssembly memory allocation failed (out of memory)', {});
    }
    return ptr;
  }

  /** Calls fn(ptrs, lengths) with NUL-free UTF-8 buffers placed in wasm memory. */
  _withStrings(strings, fn) {
    const encoded = strings.map((text) => encoder.encode(text));
    const ptrs = [];
    try {
      for (const bytes of encoded) {
        const ptr = this._alloc(bytes);
        ptrs.push(ptr);
        if (bytes.length > 0) this._writeBytes(ptr, bytes);
      }
      return fn(ptrs, encoded.map((b) => b.length));
    } finally {
      for (const ptr of ptrs) {
        try { this.exports.mb_free(ptr); } catch { /* module already shut down */ }
      }
    }
  }

  // --- host callbacks ---------------------------------------------------------------

  _hostOutput(ptr, len) {
    this._outputBuffer += this._readString(ptr, len);
    const lines = this._outputBuffer.split('\n');
    this._outputBuffer = lines.pop() ?? '';
    if (typeof this.onOutput === 'function') {
      for (const line of lines) this.onOutput(line);
    }
  }

  _hostError(type, modulePtr, moduleLen, line, msgPtr, msgLen) {
    const entry = {
      type: ERROR_TYPE_NAMES[type] ?? `unknown(${type})`,
      module: this._readString(modulePtr, moduleLen),
      line,
      message: this._readString(msgPtr, msgLen),
    };
    this._errorEntries.push(entry);
    if (typeof this.onError === 'function') this.onError(entry);
  }

  _hostUi(op, aPtr, aLen, bPtr, bLen, kindPtr, kindLen, outPtr, outCap) {
    const a = this._readString(aPtr, aLen);
    const b = this._readString(bPtr, bLen);
    const kind = this._readString(kindPtr, kindLen);
    try {
      if (!this.ui) {
        throw new MosaicError(ErrorCodes.RUNTIME_NOT_STARTED, 'UI API is not attached to the Wren engine');
      }
      switch (op) {
        case 0: this.ui.set(a, b, kind); return 0;
        case 1: {
          const value = String(this.ui.get(a));
          return this._writeOutString(outPtr, outCap, value);
        }
        case 2: this.ui.show(a); return 0;
        case 3: this.ui.hide(a); return 0;
        case 4: this.ui.navigate(a); return 0;
        case 5: this.ui.alert(a); return 0;
        case 6: this.ui.log(a); return 0;
        case 7: this.ui.back(); return 0;
        case 8: {
          const value = this.ui.canBack() ? 'true' : 'false';
          return this._writeOutString(outPtr, outCap, value);
        }
        case 9: this.ui.toast(a, b); return 0;
        case 10: this.ui.storage.set(a, b, kind); return 0;
        case 11: {
          const value = this.ui.storage.get(a);
          return this._writeOutString(outPtr, outCap, value === null || value === undefined ? '' : String(value));
        }
        case 12: this.ui.storage.remove(a); return 0;
        case 13: this.ui.storage.clear(); return 0;
        case 14: return this._writeOutString(outPtr, outCap, String(this.ui.i18n.locale()));
        case 15: this.ui.i18n.setLocale(a); return 0;
        case 16: return this._writeOutString(outPtr, outCap, String(this.ui.i18n.t(a)));
        case 17: {
          const value = this.ui.i18n.has(a) ? 'true' : 'false';
          return this._writeOutString(outPtr, outCap, value);
        }
        default:
          throw new MosaicError(ErrorCodes.UI_API_ERROR, `Unknown UI API operation: ${op}`);
      }
    } catch (err) {
      const mosaic = err instanceof MosaicError
        ? err
        : new MosaicError(ErrorCodes.UI_API_ERROR, err?.message ?? String(err), { cause: err });
      this._uiError = {
        code: mosaic.code,
        message: mosaic.message,
        file: mosaic.file,
        line: mosaic.line,
        column: mosaic.column,
        element: mosaic.element,
        attribute: mosaic.attribute,
        details: mosaic.details,
      };
      this._writeErrorString(outPtr, outCap, `${mosaic.code}: ${mosaic.message}`);
      return -1;
    }
  }

  _hostHttp(urlPtr, urlLen, okPtr, okLen, errPtr, errLen, outPtr, outCap) {
    const url = this._readString(urlPtr, urlLen);
    const ok = this._readString(okPtr, okLen);
    const err = this._readString(errPtr, errLen);
    try {
      if (!this.ui) {
        throw new MosaicError(ErrorCodes.RUNTIME_NOT_STARTED, 'HTTP API is not attached to the Wren engine');
      }
      if (typeof this.ui.http !== 'function') {
        throw new MosaicError(ErrorCodes.UI_API_ERROR, 'HTTP API is not available in this runtime');
      }
      this.ui.http(url, ok, err);
      return 0;
    } catch (error) {
      const mosaic = error instanceof MosaicError
        ? error
        : new MosaicError(ErrorCodes.HTTP_ERROR, error?.message ?? String(error), { cause: error });
      this._uiError = {
        code: mosaic.code,
        message: mosaic.message,
        file: mosaic.file,
        line: mosaic.line,
        column: mosaic.column,
        element: mosaic.element,
        attribute: mosaic.attribute,
        details: mosaic.details,
      };
      this._writeErrorString(outPtr, outCap, `${mosaic.code}: ${mosaic.message}`);
      return -1;
    }
  }

  _writeOutString(outPtr, outCap, text) {
    const bytes = encoder.encode(text);
    if (bytes.length > outCap - 1) {
      this._writeErrorString(outPtr, outCap, `UI.get: returned value is too large (${bytes.length} bytes, limit ${outCap - 1})`);
      return -1;
    }
    this._view().set(bytes, outPtr);
    this._view()[outPtr + bytes.length] = 0;
    return bytes.length;
  }

  _writeErrorString(outPtr, outCap, message) {
    const full = encoder.encode(message);
    const length = Math.min(full.length, Math.max(outCap - 1, 0));
    if (length > 0) this._view().set(full.subarray(0, length), outPtr);
    if (outCap > 0) this._view()[outPtr + length] = 0;
  }

  _wasiClockTimeGet(outPtr) {
    const nowNanoseconds = BigInt(Date.now()) * 1000000n;
    new DataView(this.memory.buffer).setBigUint64(outPtr, nowNanoseconds, true);
    return 0;
  }

  // --- exported Wren functions ------------------------------------------------------

  interpret(module, source, fileLabel) {
    this.init();
    this._errorEntries = [];
    const result = this._withStrings([module, source], ([modulePtr, sourcePtr], [moduleLen, sourceLen]) => (
      this.exports.mb_wren_interpret(modulePtr, moduleLen, sourcePtr, sourceLen)
    ));
    if (result === 0) return;
    if (result === 1) throw this._buildError(ErrorCodes.WREN_COMPILE_ERROR, fileLabel);
    if (result === 2) throw this._buildError(ErrorCodes.WREN_RUNTIME_ERROR, fileLabel);
    throw new MosaicError(ErrorCodes.WREN_LOAD_ERROR, `Wren interpret failed at the bridge level (code ${result})`, {
      file: fileLabel,
    });
  }

  hasVariable(module, name) {
    const result = this._withStrings([module, name], ([m, n], [ml, nl]) => (
      this.exports.mb_wren_has_variable(m, ml, n, nl)
    ));
    return result === 1;
  }

  instantiate(className, fileLabel = 'main.wren') {
    this._errorEntries = [];
    this._uiError = null;
    const result = this._withStrings([className], ([ptr], [len]) => this.exports.mb_wren_instantiate(ptr, len));
    if (result === 0) return;
    if (result === 2) {
      throw this._buildError(ErrorCodes.WREN_APP_INSTANTIATION_ERROR, fileLabel);
    }
    if (result === -20) {
      throw new MosaicError(ErrorCodes.WREN_APP_NOT_FOUND, `Class '${className}' is not defined in module main`, {
        file: fileLabel,
      });
    }
    throw new MosaicError(
      ErrorCodes.WREN_APP_INSTANTIATION_ERROR,
      `Failed to instantiate class '${className}' (bridge code ${result})`,
      { file: fileLabel },
    );
  }

  hasInstance() {
    if (!this.exports) return false;
    return this.exports.mb_wren_has_instance() === 1;
  }

  hasMethod(className, signature, isStatic = false) {
    const result = this._withStrings([className, signature], ([c, s], [cl, sl]) => (
      this.exports.mb_wren_has_method(c, cl, s, sl, isStatic ? 1 : 0)
    ));
    return result === 1;
  }

  /**
   * Checks a method on the instantiated App class without touching the VM API
   * stack. Safe to call while Wren is executing (unlike hasMethod).
   */
  hasAppMethod(signature) {
    if (!this.exports || typeof this.exports.mb_wren_has_app_method !== 'function') return false;
    const result = this._withStrings([signature], ([s], [sl]) => (
      this.exports.mb_wren_has_app_method(s, sl)
    ));
    return result === 1;
  }

  /** Calls a zero-argument method on the App instance. Throws MosaicError on failure. */
  callApp(methodName, fileLabel = 'main.wren') {
    this._errorEntries = [];
    this._uiError = null;
    const result = this._withStrings([methodName], ([ptr], [len]) => this.exports.mb_wren_call(ptr, len));
    if (result === 0) return;
    if (result === 2) throw this._buildError(ErrorCodes.WREN_RUNTIME_ERROR, fileLabel);
    throw new MosaicError(ErrorCodes.WREN_RUNTIME_ERROR, `Failed to call '${methodName}' (bridge code ${result})`, {
      file: fileLabel,
    });
  }

  /**
   * Calls a one-argument method on the App instance with a string argument.
   * Used by asynchronous HTTP completion callbacks.
   */
  callAppWithString(methodName, arg, fileLabel = 'main.wren') {
    this._errorEntries = [];
    this._uiError = null;
    const result = this._withStrings([methodName, String(arg ?? '')], ([m, a], [ml, al]) => (
      this.exports.mb_wren_call_string(m, ml, a, al)
    ));
    if (result === 0) return;
    if (result === 2) throw this._buildError(ErrorCodes.WREN_RUNTIME_ERROR, fileLabel);
    throw new MosaicError(ErrorCodes.WREN_RUNTIME_ERROR, `Failed to call '${methodName}' (bridge code ${result})`, {
      file: fileLabel,
    });
  }

  get lastUiError() {
    return this._uiError;
  }

  _stripModulePrefix(message, module) {
    if (!module) return message;
    const prefix = `[${module}`;
    if (!message.startsWith(prefix)) return message;
    const close = message.indexOf(']');
    return close >= 0 ? message.slice(close + 1).trim() : message;
  }

  _buildError(defaultCode, fileLabel) {
    const entries = this._errorEntries;
    const compile = entries.filter((e) => e.type === 'compile');
    const runtime = entries.find((e) => e.type === 'runtime') ?? null;
    const stack = entries.filter((e) => e.type === 'stack');
    const uiError = this._uiError;

    if (compile.length > 0) {
      const first = compile[0];
      const firstMessage = this._stripModulePrefix(first.message, first.module || 'main');
      const message = compile.length > 1
        ? `${firstMessage} (+${compile.length - 1} more compile error${compile.length > 2 ? 's' : ''})`
        : firstMessage;
      return new MosaicError(ErrorCodes.WREN_COMPILE_ERROR, message, {
        file: fileLabel,
        line: first.line >= 0 ? first.line : null,
        column: null,
        related: compile.slice(1).map((e) => `${e.message} (line ${e.line})`),
      });
    }

    const runtimeMessage = runtime
      ? this._stripModulePrefix(runtime.message, runtime.module || 'main')
      : 'Wren runtime error';
    const stackLines = stack.map((e) => {
      const moduleName = e.module || 'main';
      return `[${moduleName} line ${e.line}] in ${e.message}`;
    });
    // The first stack frame is the App method itself, reported as [main line N] in ...
    // Skip frames that belong to the Wren prelude wrappers (HTTP.get), which are
    // interpreted as their own source unit before main.wren.
    const isPreludeWrapper = (entry) => /^get_?\(/.test(entry.message ?? '');
    let line = null;
    for (const entry of stack) {
      if (entry.line > 0 && !isPreludeWrapper(entry)) { line = entry.line; break; }
    }

    if (uiError) {
      return new MosaicError(uiError.code ?? ErrorCodes.WREN_RUNTIME_ERROR, uiError.message, {
        file: fileLabel,
        line,
        column: null,
        cause: runtimeMessage,
        uiError,
        related: stackLines,
      });
    }
    return new MosaicError(defaultCode, runtimeMessage, {
      file: fileLabel,
      line,
      column: null,
      related: stackLines,
    });
  }

  shutdown() {
    if (!this.exports) return;
    try { this.exports.mb_wren_shutdown(); } catch { /* ignore double shutdown */ }
    this._started = false;
  }
}
