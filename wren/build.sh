#!/bin/sh
# Builds the official Wren VM + mosaicboard bridge into a WebAssembly module.
#
# Requirements: a wasi-sdk toolchain (https://github.com/WebAssembly/wasi-sdk).
# Set WASI_SDK_PATH to the extracted toolchain directory, e.g.
#   WASI_SDK_PATH=/opt/wasi-sdk ./wren/build.sh
# The resulting dist/mosaicboard-wren.wasm is committed so the web runtime runs
# without any toolchain or network access.
set -eu

here=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
WASI_SDK_PATH=${WASI_SDK_PATH:-/opt/wasi-sdk}
CC="$WASI_SDK_PATH/bin/clang"

# The shared web module is the default. MB_ANDROID=1 builds the Android host
# module, which keeps the same Wren VM and bridge and adds the AppLauncher
# foreign methods (package launching and visibility) used by the Compose host.
OUT_NAME=mosaicboard-wren.wasm
EXTRA_DEFS=
if [ "${MB_ANDROID:-0}" = "1" ]; then
  OUT_NAME=mosaicboard-wren-android.wasm
  EXTRA_DEFS=-DMB_ANDROID=1
fi

if [ ! -x "$CC" ]; then
  echo "wren/build.sh: clang not found at $CC (set WASI_SDK_PATH)" >&2
  exit 1
fi

VENDOR="$here/vendor/wren/src/vm"
mkdir -p "$here/dist"

# shellcheck disable=SC2086
"$CC" \
  --target=wasm32-wasip1 \
  -O2 -DNDEBUG $EXTRA_DEFS \
  -DWREN_OPT_META=0 -DWREN_OPT_RANDOM=0 -DWREN_COMPUTED_GOTO=0 \
  -D_WASI_EMULATED_PROCESS_CLOCKS \
  -I"$here/vendor/wren/include" -I"$VENDOR" \
  -mexec-model=reactor \
  -Wl,--export-memory \
  -Wl,--initial-memory=1048576 \
  -Wl,--max-memory=16777216 \
  -Wl,-z,stack-size=131072 \
  -Wl,--export=mb_version \
  -Wl,--export=mb_alloc \
  -Wl,--export=mb_free \
  -Wl,--export=mb_wren_init \
  -Wl,--export=mb_wren_interpret \
  -Wl,--export=mb_wren_has_variable \
  -Wl,--export=mb_wren_instantiate \
  -Wl,--export=mb_wren_has_instance \
  -Wl,--export=mb_wren_has_app_method \
  -Wl,--export=mb_wren_has_method \
  -Wl,--export=mb_wren_call \
  -Wl,--export=mb_wren_call_string \
  -Wl,--export=mb_opt_random \
  -Wl,--export=mb_opt_meta \
  -Wl,--export=mb_wren_shutdown \
  "$here/bridge.c" \
  "$VENDOR/wren_compiler.c" \
  "$VENDOR/wren_core.c" \
  "$VENDOR/wren_debug.c" \
  "$VENDOR/wren_primitive.c" \
  "$VENDOR/wren_utils.c" \
  "$VENDOR/wren_value.c" \
  "$VENDOR/wren_vm.c" \
  -lm -lwasi-emulated-process-clocks \
  -o "$here/dist/$OUT_NAME"

echo "built: $here/dist/$OUT_NAME ($(wc -c < "$here/dist/$OUT_NAME") bytes)"
