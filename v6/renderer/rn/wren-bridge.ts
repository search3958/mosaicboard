// mosaicboard v6 — Wren engine bridge for Expo / React Native.
//
// The core runtime drives a Wren VM through a small engine interface:
//   init / attachUi / interpret / hasVariable / instantiate / hasMethod /
//   hasAppMethod / callApp / callAppWithString / shutdown
//
// On Expo Web (react-native-web) the official Wren wasm build inside
// core/wren-engine.js runs as-is. Hermes — the React Native JavaScript engine
// on Android/iOS — has no WebAssembly, so a native host plugs in a Wren bridge
// (for example an Expo Module backed by the same Chicory Wren 0.4.0 runtime the
// mosaicboard Android app uses). This module resolves whichever backend is
// available and validates its shape.

import { MosaicError, ErrorCodes } from '../../core/errors.js';

/** Methods a Wren engine (wasm or bridge) must provide for MosaicRuntime. */
export const WREN_BRIDGE_METHODS = Object.freeze([
  'init',
  'attachUi',
  'interpret',
  'hasVariable',
  'instantiate',
  'hasMethod',
  'callApp',
  'callAppWithString',
  'shutdown',
]);

/** Shape of a native Wren bridge (Expo Module / JS implementation). */
export interface WrenBridgeNative {
  init(): void;
  attachUi(ui: unknown): void;
  interpret(module: string, source: string, fileLabel?: string): void;
  hasVariable(module: string, name: string): boolean;
  instantiate(className: string, fileLabel?: string): void;
  hasMethod(className: string, signature: string, isStatic?: boolean): boolean;
  hasAppMethod?(signature: string): boolean;
  callApp(methodName: string, fileLabel?: string): void;
  callAppWithString(methodName: string, arg: string, fileLabel?: string): void;
  shutdown(): void;
  readonly started?: boolean;
}

/** The engine surface MosaicRuntime expects (see core/runtime.js). */
export interface WrenEngineLike {
  readonly started: boolean;
  init(): void;
  attachUi(ui: unknown): void;
  interpret(module: string, source: string, fileLabel?: string): void;
  hasVariable(module: string, name: string): boolean;
  instantiate(className: string, fileLabel?: string): void;
  hasMethod(className: string, signature: string, isStatic?: boolean): boolean;
  hasAppMethod?(signature: string): boolean;
  callApp(methodName: string, fileLabel?: string): void;
  callAppWithString(methodName: string, arg: string, fileLabel?: string): void;
  shutdown(): void;
}

export interface ExpoWrenOptions {
  /** URL of mosaicboard-wren.wasm (Expo Web). */
  wasmUrl?: string;
  /** Raw wasm bytes (already bundled asset / Node tests). */
  wasmBytes?: ArrayBuffer | Uint8Array;
  /** Explicit native/JS bridge implementation; takes precedence over wasm. */
  nativeBridge?: WrenBridgeNative | null;
  onOutput?: ((line: string) => void) | null;
  onError?: ((entry: unknown) => void) | null;
}

/** True when `value` implements the Wren engine interface (wasm engine or bridge). */
export function isWrenEngineLike(value: unknown): value is WrenEngineLike {
  if (!value || (typeof value !== 'object' && typeof value !== 'function')) return false;
  const candidate = value as Record<string, unknown>;
  return WREN_BRIDGE_METHODS.every((method) => typeof candidate[method] === 'function');
}

/**
 * Finds a Wren bridge registered by a native module.
 * An Expo Module can publish itself as `globalThis.__mosaicboardWrenNative`
 * (the `MosaicWren` module) or under the Expo modules registry.
 */
export function detectNativeWrenBridge(): WrenBridgeNative | null {
  const g = globalThis as unknown as Record<string, any>;
  const candidates = [
    g.__mosaicboardWrenNative,
    g.expo?.modules?.MosaicWren,
    g.nativeModuleProxy?.MosaicWren,
  ];
  for (const candidate of candidates) {
    if (candidate && typeof candidate.interpret === 'function') return candidate as WrenBridgeNative;
  }
  return null;
}

/** Adapts a raw native bridge to the exact WrenEngineLike surface. */
export function adaptNativeBridge(bridge: WrenBridgeNative): WrenEngineLike {
  if (!isWrenEngineLike(bridge) && typeof bridge.interpret !== 'function') {
    throw new MosaicError(ErrorCodes.WREN_LOAD_ERROR, 'Wren bridge does not implement the engine interface');
  }
  let appClass = 'App';
  const adapted: WrenEngineLike = {
    get started() { return bridge.started !== false; },
    init: () => bridge.init(),
    attachUi: (ui) => bridge.attachUi(ui),
    interpret: (module, source, fileLabel) => bridge.interpret(module, source, fileLabel),
    hasVariable: (module, name) => Boolean(bridge.hasVariable(module, name)),
    instantiate: (className, fileLabel) => {
      appClass = className;
      bridge.instantiate(className, fileLabel);
    },
    hasMethod: (className, signature, isStatic) => Boolean(bridge.hasMethod(className, signature, isStatic)),
    hasAppMethod: (signature) => (
      typeof bridge.hasAppMethod === 'function'
        ? Boolean(bridge.hasAppMethod(signature))
        : Boolean(bridge.hasMethod(appClass, signature, false))
    ),
    callApp: (methodName, fileLabel) => bridge.callApp(methodName, fileLabel),
    callAppWithString: (methodName, arg, fileLabel) => bridge.callAppWithString(methodName, arg, fileLabel),
    shutdown: () => bridge.shutdown(),
  };
  return adapted;
}

/**
 * Creates the Wren engine for an Expo host:
 *   1. an explicit `nativeBridge` (or a native module found on globalThis),
 *   2. otherwise the official wasm VM when WebAssembly exists (Expo Web, Node),
 *   3. otherwise a clear WREN_LOAD_ERROR explaining how to plug a bridge.
 */
export async function createExpoWrenEngine(options: ExpoWrenOptions = {}): Promise<WrenEngineLike> {
  const bridge = options.nativeBridge ?? detectNativeWrenBridge();
  if (bridge) return adaptNativeBridge(bridge);

  const canWasm = typeof WebAssembly !== 'undefined' && typeof WebAssembly.Instance === 'function';
  if (!canWasm) {
    throw new MosaicError(
      ErrorCodes.WREN_LOAD_ERROR,
      'No WebAssembly runtime on this platform: register a Wren bridge (Expo Module "MosaicWren" on globalThis.__mosaicboardWrenNative) or pass options.nativeBridge',
    );
  }

  const { WrenEngine } = await import('../../core/wren-engine.js');
  if (options.wasmBytes) {
    const bytes = options.wasmBytes instanceof Uint8Array
      ? options.wasmBytes
      : new Uint8Array(options.wasmBytes);
    return WrenEngine.fromBytes(bytes, { onOutput: options.onOutput ?? undefined, onError: options.onError ?? undefined });
  }
  if (options.wasmUrl) {
    return WrenEngine.load(options.wasmUrl, { onOutput: options.onOutput ?? undefined });
  }
  throw new MosaicError(
    ErrorCodes.WREN_LOAD_ERROR,
    'createExpoWrenEngine: provide wasmUrl, wasmBytes or a nativeBridge',
  );
}
