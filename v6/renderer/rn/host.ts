// mosaicboard v6 — React Native / Expo host adapter.
//
// Wraps RnHostRenderer with the v6 HostRenderer contract (same validator the
// Web host uses) and attaches `renderer.host = { apiVersion: 6, kind:
// 'react-native', capabilities }`.

import { createHostRenderer, HOST_KINDS } from '../../core/host.js';
import { RnHostRenderer } from './rn-renderer.ts';
import type { RnHostRendererOptions } from './rn-renderer.ts';

export type { RnHostRendererOptions };

/** Creates the React Native host renderer used by the Expo app. */
export function createRnHostRenderer(options: RnHostRendererOptions = {}): RnHostRenderer {
  const renderer = new RnHostRenderer(options);
  return createHostRenderer({
    kind: HOST_KINDS.REACT_NATIVE,
    renderer,
    capabilities: { platform: 'react-native', primitives: true, wrenBridge: true },
  }) as RnHostRenderer;
}
