// mosaicboard v6 — host renderer contract.
//
// The runtime is platform-independent: it parses .ui, owns state and drives
// Wren. Everything visual is drawn by a *host renderer* — a plain object that
// implements the methods below. v6 ships two hosts:
//
//   renderer/web/host.js  → DOM host (browsers, site tools)
//   renderer/rn/host.ts   → React Native host (Expo: Android / iOS / Web)
//
// Every host is normalised by createHostRenderer(), so the runtime always sees
// the same surface and callers can identify the mounted host via
// `renderer.host` (kind / apiVersion / capabilities).

import { ErrorCodes } from './errors.js';

/** Version of the HostRenderer contract itself. Bumped only on breaking changes. */
export const HOST_API_VERSION = 6;

/** Host identifiers used in `renderer.host.kind` and diagnostics. */
export const HOST_KINDS = Object.freeze({
  WEB: 'web',
  REACT_NATIVE: 'react-native',
});

/** Methods the runtime cannot work without. */
export const HOST_REQUIRED_METHODS = Object.freeze(['mount', 'destroy']);

/**
 * Methods the runtime calls when the host provides them. A host may omit any
 * of these; the runtime checks before calling.
 */
export const HOST_OPTIONAL_METHODS = Object.freeze([
  'updateElement',
  'updateTextNode',
  'refreshElement',
  'bindEvent',
  'updateLocale',
  'showAlert',
  'showToast',
  'showError',
  'captureScroll',
  'restoreScroll',
  'captureOrigin',
  'clearOrigin',
  'pendingTransition',
  'prepareSwap',
  'leaveScreen',
  'removeSubtreeDom',
  'insertSubtrees',
]);

const DEFAULT_CAPABILITIES = Object.freeze({
  [HOST_KINDS.WEB]: Object.freeze({
    nativeView: false,
    dom: true,
    dynamicDom: true,
    motion: true,
    squircle: true,
    overlays: true,
  }),
  [HOST_KINDS.REACT_NATIVE]: Object.freeze({
    nativeView: true,
    dom: false,
    dynamicDom: true,
    motion: 'native',
    squircle: 'approximated',
    overlays: true,
  }),
});

function fail(message, details = {}) {
  const error = new Error(message);
  error.code = ErrorCodes.RENDER_ERROR ?? 'MB_RENDER_ERROR';
  Object.assign(error, details);
  return error;
}

/**
 * Validates a host renderer implementation and attaches its v6 host metadata.
 * The same renderer instance is returned (not a copy), so host-specific
 * members stay reachable — existing apps that call renderer internals keep
 * working.
 *
 * @param {object} options
 * @param {string} options.kind one of HOST_KINDS
 * @param {object} options.renderer object implementing mount/destroy (+ optional members)
 * @param {object} [options.capabilities] host-specific capability overrides
 * @param {number} [options.apiVersion]
 * @returns {object} the decorated host renderer
 */
export function createHostRenderer({ kind, renderer, capabilities = {}, apiVersion = HOST_API_VERSION } = {}) {
  if (typeof kind !== 'string' || kind.trim().length === 0) {
    throw fail('createHostRenderer: kind must be a non-empty string (for example "web" or "react-native")');
  }
  if (!renderer || (typeof renderer !== 'object' && typeof renderer !== 'function')) {
    throw fail(`createHostRenderer(${kind}): renderer implementation is required`);
  }
  for (const method of HOST_REQUIRED_METHODS) {
    if (typeof renderer[method] !== 'function') {
      throw fail(`createHostRenderer(${kind}): host renderer is missing required method '${method}()'`);
    }
  }
  for (const method of HOST_OPTIONAL_METHODS) {
    if (renderer[method] !== undefined && typeof renderer[method] !== 'function') {
      throw fail(`createHostRenderer(${kind}): host renderer member '${method}' must be a function when present`);
    }
  }
  const base = DEFAULT_CAPABILITIES[kind] ?? {};
  const host = Object.freeze({
    apiVersion,
    kind,
    engine: 'mosaicboard v6',
    capabilities: Object.freeze({ ...base, ...capabilities }),
  });
  try {
    renderer.host = host;
  } catch {
    // A frozen renderer still works; callers can fall back to getHostInfo().
  }
  return renderer;
}

/** Returns the host metadata attached by createHostRenderer(), or null. */
export function getHostInfo(renderer) {
  return renderer && typeof renderer === 'object' && renderer.host ? renderer.host : null;
}

/** True when `value` looks like a v6 host renderer. */
export function isHostRenderer(value) {
  if (!value || (typeof value !== 'object' && typeof value !== 'function')) return false;
  const info = getHostInfo(value);
  if (!info || info.apiVersion !== HOST_API_VERSION || typeof info.kind !== 'string') return false;
  return HOST_REQUIRED_METHODS.every((method) => typeof value[method] === 'function');
}

/** Lists which optional contract methods a host renderer implements (for diagnostics). */
export function hostCapabilities(renderer) {
  const info = getHostInfo(renderer);
  if (!info) return null;
  const methods = {};
  for (const method of HOST_OPTIONAL_METHODS) methods[method] = typeof renderer[method] === 'function';
  return { ...info, methods };
}
