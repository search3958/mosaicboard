// mosaicboard v6 — Web host adapter.
//
// Exposes the DOM WebRenderer (shared with the v5 look, motion and squircle
// corners) through the v6 HostRenderer contract. The returned object *is* the
// WebRenderer instance, decorated with `host` metadata, so pages that reach
// into renderer internals keep working unchanged.

import { WebRenderer } from './web-renderer.js';
import { createHostRenderer, HOST_KINDS } from '../../core/host.js';

/**
 * Creates the Web (DOM) host renderer for a mount container.
 *
 * @param {object} options
 * @param {HTMLElement} options.container element the app root is mounted into
 * @param {Document} [options.document]
 * @param {object} [options.capabilities]
 * @returns {WebRenderer & { host: object }}
 */
export function createWebHostRenderer({ container, document, capabilities = {} } = {}) {
  const renderer = new WebRenderer({ container, document });
  return createHostRenderer({
    kind: HOST_KINDS.WEB,
    renderer,
    capabilities: { platform: 'dom', ...capabilities },
  });
}

export { WebRenderer };
