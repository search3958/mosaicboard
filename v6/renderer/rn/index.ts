// mosaicboard v6 — React Native / Expo host entry.

export { createRnHostRenderer } from './host.ts';
export { RnHostRenderer, buildDescriptor } from './rn-renderer.ts';
export type { RnHostRendererOptions } from './rn-renderer.ts';
export { deriveTheme, DEFAULT_PRIMARY } from './theme.ts';
export {
  createExpoWrenEngine,
  detectNativeWrenBridge,
  adaptNativeBridge,
  isWrenEngineLike,
  WREN_BRIDGE_METHODS,
} from './wren-bridge.ts';
export type { WrenBridgeNative, WrenEngineLike, ExpoWrenOptions } from './wren-bridge.ts';
export { MosaicHost } from './components.tsx';
export type { MosaicHostProps, IconRenderer } from './components.tsx';
export type {
  HostCallbacks,
  HostInfo,
  MosaicAttrs,
  MosaicNode,
  RnDescriptor,
  RnPrimitive,
  RnSnapshot,
  Theme,
} from './types.ts';
