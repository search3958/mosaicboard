import { readFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import path from 'node:path';

import { WrenEngine } from '../core/wren-engine.js';
import { Logger } from '../core/logger.js';
import { MosaicRuntime } from '../core/runtime.js';
import { createMemoryLoader, resolvePath } from '../core/loader.js';

export const REPO_ROOT = path.resolve(fileURLToPath(new URL('..', import.meta.url)));
export const WASM_PATH = path.join(REPO_ROOT, 'wren', 'dist', 'mosaicboard-wren.wasm');
export const WASM_BYTES = readFileSync(WASM_PATH);

export function examplePath(...parts) {
  return path.join(REPO_ROOT, 'examples', ...parts);
}

/** Loader that reads files from the repository using absolute filesystem paths. */
export function createNodeLoader() {
  return {
    resolve: resolvePath,
    async loadText(url) {
      const filePath = url.startsWith('file://') ? fileURLToPath(url) : url;
      try {
        return readFileSync(filePath, 'utf8');
      } catch (err) {
        if (err.code === 'ENOENT') throw new Error(`File not found: ${filePath}`);
        throw err;
      }
    },
  };
}

/** Renderer stand-in that records every call for assertions. */
export class FakeRenderer {
  constructor() {
    this.mounts = [];
    this.updates = [];
    this.errors = [];
    this.alerts = [];
    this.toasts = [];
    this.destroyCount = 0;
    this.origins = [];
    this.mounted = false;
    this.callbacks = null;
    this.refreshed = [];
    this.inserted = [];
    this.removed = [];
    this.boundEvents = [];
    this.textUpdates = [];
  }

  mount(tree, callbacks) {
    if (this.mounted) throw new Error('FakeRenderer: mount called while already mounted');
    this.mounts.push(tree);
    this.callbacks = callbacks;
    this.mounted = true;
  }

  updateElement(node, patch) {
    if (!this.mounted) throw new Error('FakeRenderer: updateElement called while not mounted');
    this.updates.push({ node, patch });
  }

  showAlert(message) {
    this.alerts.push(message);
  }

  showToast(message, options = {}) {
    this.toasts.push({ message, ...options });
    return () => {};
  }

  captureOrigin(node) {
    this.origins.push(node);
  }

  clearOrigin() {}

  refreshElement(node) { this.refreshed.push(node); }

  insertSubtrees(parent, nodes, anchor = null) { this.inserted.push({ parent, nodes, anchor }); }

  removeSubtreeDom(node) { this.removed.push(node); }

  bindEvent(node, type) { this.boundEvents.push([node, type]); }

  updateTextNode(node) { this.textUpdates.push(node); }

  showError(error) {
    this.errors.push(error);
  }

  destroy() {
    this.mounted = false;
    this.destroyCount += 1;
    this.callbacks = null;
  }

  click(node) {
    return this.callbacks.onEvent(node, 'click');
  }

  input(node, value) {
    this.callbacks.onInput(node, value);
  }
}

/** Creates a logger that records entries instead of printing. */
export function createRecordingLogger(level = 'debug') {
  const entries = [];
  const logger = new Logger({ level, sink: (entry) => entries.push(entry), scope: 'test' });
  return { logger, entries };
}

/**
 * Builds a runtime backed by an in-memory loader. `files` maps memory paths to
 * file contents; manifestUrl defaults to '/mem/manifest.json'.
 */
export function createMemoryRuntime(files, { manifestUrl = '/mem/manifest.json', logLevel = 'debug', renderer = null, storageBackend = null, storage = null, preferredLanguages = [], platform = null, httpClient = null } = {}) {
  const engine = WrenEngine.fromBytes(WASM_BYTES, {});
  const fakeRenderer = renderer ?? new FakeRenderer();
  const { logger, entries } = createRecordingLogger(logLevel);
  const runtime = new MosaicRuntime({
    loader: createMemoryLoader(files),
    renderer: fakeRenderer,
    engine,
    logger,
    storageBackend,
    storage,
    preferredLanguages,
    platform,
    httpClient,
  });
  return { runtime, engine, renderer: fakeRenderer, logger, logEntries: entries, manifestUrl };
}

/** Builds a runtime that reads the real example apps from the repository. */
export function createExampleRuntime(exampleName, options = {}) {
  const engine = WrenEngine.fromBytes(WASM_BYTES, {});
  const renderer = options.renderer ?? new FakeRenderer();
  const { logger, entries } = createRecordingLogger(options.logLevel ?? 'debug');
  const runtime = new MosaicRuntime({
    loader: createNodeLoader(),
    renderer,
    engine,
    logger,
    preferredLanguages: options.preferredLanguages ?? [],
    platform: options.platform ?? null,
  });
  const manifestUrl = examplePath(exampleName, 'manifest.json');
  return { runtime, engine, renderer, logger, logEntries: entries, manifestUrl };
}

export function findNodeByTag(root, predicate = () => true) {
  const queue = [root];
  while (queue.length > 0) {
    const node = queue.shift();
    if (node.tag && predicate(node)) return node;
    for (const child of node.children ?? []) {
      if (child.type === 'element') queue.push(child);
    }
  }
  return null;
}

export function findAllNodes(root, predicate = () => true) {
  const out = [];
  const visit = (node) => {
    if (node.tag && predicate(node)) out.push(node);
    for (const child of node.children ?? []) {
      if (child.type === 'element') visit(child);
    }
  };
  visit(root);
  return out;
}

export function errorFields(error) {
  return {
    code: error.code,
    message: error.message,
    file: error.file,
    line: error.line,
    column: error.column,
    element: error.element,
    attribute: error.attribute,
    cause: typeof error.cause === 'string' ? error.cause : error.cause?.message ?? null,
  };
}
