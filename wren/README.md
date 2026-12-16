# Wren VM WebAssembly build

`vendor/wren` is the official Wren source (https://github.com/wren-lang/wren),
MIT License, version 0.4.0, commit `99d2f0b8fc2686134b32b18166e037639f7e9f2c`.
Only the VM sources under `src/vm` and `include/wren.h` are vendored, unmodified.

`bridge.c` is the small C bridge that:

- creates the `WrenVM` with `wrenInitConfiguration` (custom allocator = libc realloc/free),
- forwards `System.print` output and compile/runtime/stack-trace errors to the host,
- binds the `UI` foreign static methods (`set`, `get`, `show`, `hide`, `navigate`, `alert`, `log`, `back`, `canBack`),
- binds the `HTTP` foreign static method `get_(url, onSuccess, onError)` used by the Wren `HTTP.get` wrapper,
- exposes `mb_wren_*` functions for the JavaScript engine (`core/wren-engine.js`).

## Build

```sh
WASI_SDK_PATH=/path/to/wasi-sdk sh wren/build.sh
```

Tested with wasi-sdk 35 (clang 23.1.6, target `wasm32-wasip1`). The output
`wren/dist/mosaicboard-wren.wasm` (about 420 KB) is committed so the web
runtime runs without a toolchain or network access.

Flags / notes:

- `-DWREN_OPT_META=0 -DWREN_OPT_RANDOM=0` — optional modules are not compiled in.
- `-DWREN_COMPUTED_GOTO=0` — avoids computed-goto dispatch on wasm.
- `-mexec-model=reactor`, `-Wl,--export-memory`, `--initial-memory=1048576`,
  `--max-memory=16777216`, stack 128 KiB.
- `System.clock()` uses POSIX `clock()`, so the build links
  `-D_WASI_EMULATED_PROCESS_CLOCKS -lwasi-emulated-process-clocks`.
- No Wren source changes were needed to compile for wasm32-wasip1.

## Module interface

Exports (`spectest`-free):

| Export | Purpose |
|---|---|
| `memory` | linear memory (grows on demand up to 16 MiB) |
| `_initialize` | WASI reactor initializer |
| `mb_version` | `WREN_VERSION_NUMBER` (0.4.0 → 4000) |
| `mb_alloc`, `mb_free` | allocate/free UTF-8 buffers for the JS side |
| `mb_wren_init` | create VM (0 = ok) |
| `mb_wren_interpret(module, len, src, len)` | 0 ok / 1 compile error / 2 runtime error |
| `mb_wren_has_variable(module, len, name, len)` | 1/0 |
| `mb_wren_instantiate(class, len)` | calls `ClassName.new()` and keeps the instance |
| `mb_wren_has_instance` | 1/0 |
| `mb_wren_has_method(class, len, sig, len, is_static)` | 1/0 (uses Wren method table internals) |
| `mb_wren_call(method, len)` | calls zero-arg method on the instance |
| `mb_wren_call_string(method, len, arg, len)` | calls a one-argument method on the instance with a string argument (HTTP callbacks) |
| `mb_wren_has_app_method(sig, len)` | 1/0; checks a method on the instantiated App class without touching the VM API stack (safe inside host imports) |
| `mb_wren_shutdown` | release handles and free the VM |

Imports:

- `env.mb_host_output(ptr, len)` — write callback (`System.print`).
- `env.mb_host_error(type, modulePtr, moduleLen, line, msgPtr, msgLen)` — compile/runtime/stack-trace diagnostics.
- `env.mb_host_ui(op, aPtr, aLen, bPtr, bLen, kindPtr, kindLen, outPtr, outCap)` — UI / Storage / I18n API bridge (op 0..8 = set, get, show, hide, navigate, alert, log, back, canBack; 9 = toast; 10..13 = storage set/get/remove/clear; 14..17 = I18n locale/setLocale/t/has). Returns bytes written to `out` for string/boolean-returning ops, 0 for others, or -1 after writing a NUL-terminated error message (the C side then calls `wrenAbortFiber`).
- `env.mb_host_http(urlPtr, urlLen, okPtr, okLen, errPtr, errLen, outPtr, outCap)` — starts an asynchronous HTTP GET from the host; returns 0 on scheduling, or -1 after writing a NUL-terminated error message. The host later invokes the App callbacks through `mb_wren_call_string`.
- `wasi_snapshot_preview1.clock_time_get`, `wasi_snapshot_preview1.poll_oneoff` — stubbed in JS (clock uses `Date.now()` nanoseconds).
