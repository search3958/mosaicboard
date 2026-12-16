// Platform-independent runtime: loads an app, parses and validates the UI tree,
// owns state, binds events, drives the Wren VM and asks the renderer for
// targeted updates. Renderers never parse UI files; the runtime never touches
// the DOM.

import { MosaicError, ErrorCodes, asMosaicError } from './errors.js';
import { Logger, isLogLevel } from './logger.js';
import { parseUi } from './parser.js';
import {
  validateUiTree,
  walkElements,
  textContent,
  elementLabel,
  listOrderKeys,
  BIND_TYPES,
  VALUE_BEARING,
  COLLAPSIBLE,
  DEFAULT_TRANSITION,
} from './validator.js';
import { StateStore } from './state.js';
import { EventManager } from './events.js';
import { UI_PRELUDE } from './wren-engine.js';
import { createFetchHttpClient } from './http.js';
import { StorageStore, storageNamespace } from './storage.js';
import { I18nCatalog, isLocaleTag, hasStringRefs, validateLocaleResource } from './i18n.js';

const MANIFEST_FIELDS = new Set(['name', 'version', 'description', 'entry', 'runtime', 'screens', 'theme', 'transition', 'defaultLocale', 'locales']);
const MAX_EMBED_DEPTH = 5;
const HEX_COLOR = /^#(?:[0-9a-fA-F]{3}|[0-9a-fA-F]{6})$/;
const TRANSITION_MODES = new Set(['smooth', 'fullscreen', 'instant']);
// Components whose visible text starts from text content and can be localised.
const TEXT_LOCALIZABLE = new Set(['text', 'badge', 'button', 'chip', 'list-item', 'chat-bubble']);

/**
 * Validates manifest.json. It only carries app metadata, entry points and
 * runtime settings — never UI structure or program logic.
 */
export function validateManifest(manifest, { file = 'manifest.json' } = {}) {
  const fail = (message) => { throw new MosaicError(ErrorCodes.MANIFEST_INVALID, message, { file }); };
  if (!manifest || typeof manifest !== 'object' || Array.isArray(manifest)) {
    fail('manifest.json must contain a JSON object');
  }
  for (const key of Object.keys(manifest)) {
    if (!MANIFEST_FIELDS.has(key)) fail(`Unknown manifest field '${key}'`);
  }
  if (typeof manifest.name !== 'string' || manifest.name.trim().length === 0) {
    fail(`Manifest field 'name' must be a non-empty string`);
  }
  if (manifest.version !== undefined && typeof manifest.version !== 'string') {
    fail(`Manifest field 'version' must be a string`);
  }
  if (manifest.description !== undefined && typeof manifest.description !== 'string') {
    fail(`Manifest field 'description' must be a string`);
  }
  if (!manifest.entry || typeof manifest.entry !== 'object' || Array.isArray(manifest.entry)) {
    fail(`Manifest field 'entry' must be an object with 'ui' and 'wren' paths`);
  }
  for (const key of Object.keys(manifest.entry)) {
    if (key !== 'ui' && key !== 'wren') fail(`Unknown field 'entry.${key}' in manifest.json`);
  }
  for (const key of ['ui', 'wren']) {
    if (typeof manifest.entry[key] !== 'string' || manifest.entry[key].trim().length === 0) {
      fail(`Manifest field 'entry.${key}' must be a non-empty string`);
    }
  }
  if (manifest.screens !== undefined) {
    if (!manifest.screens || typeof manifest.screens !== 'object' || Array.isArray(manifest.screens)) {
      fail(`Manifest field 'screens' must be an object mapping screen names to UI paths`);
    }
    for (const [name, path] of Object.entries(manifest.screens)) {
      if (name === 'main') fail(`Manifest field 'screens' must not redefine the default screen 'main'`);
      if (typeof path !== 'string' || path.trim().length === 0) {
        fail(`Manifest field 'screens.${name}' must be a non-empty string path`);
      }
    }
  }
  if (manifest.runtime !== undefined) {
    if (!manifest.runtime || typeof manifest.runtime !== 'object' || Array.isArray(manifest.runtime)) {
      fail(`Manifest field 'runtime' must be an object`);
    }
    for (const key of Object.keys(manifest.runtime)) {
      if (key !== 'logLevel' && key !== 'appClass') fail(`Unknown field 'runtime.${key}' in manifest.json`);
    }
    if (manifest.runtime.logLevel !== undefined && !isLogLevel(manifest.runtime.logLevel)) {
      fail(`Manifest field 'runtime.logLevel' must be one of debug, info, warn, error`);
    }
    if (manifest.runtime.appClass !== undefined && (typeof manifest.runtime.appClass !== 'string' || !/^[A-Za-z_][A-Za-z0-9_]*$/.test(manifest.runtime.appClass))) {
      fail(`Manifest field 'runtime.appClass' must be a valid Wren class name`);
    }
  }
  if (manifest.theme !== undefined) {
    if (!manifest.theme || typeof manifest.theme !== 'object' || Array.isArray(manifest.theme)) {
      fail(`Manifest field 'theme' must be an object`);
    }
    for (const key of Object.keys(manifest.theme)) {
      if (key !== 'primary') fail(`Unknown field 'theme.${key}' in manifest.json`);
    }
    if (manifest.theme.primary !== undefined && (typeof manifest.theme.primary !== 'string' || !HEX_COLOR.test(manifest.theme.primary))) {
      fail(`Manifest field 'theme.primary' must be a hex colour (#RGB or #RRGGBB)`);
    }
  }
  if (manifest.transition !== undefined) {
    if (typeof manifest.transition !== 'string' || !TRANSITION_MODES.has(manifest.transition)) {
      fail(`Manifest field 'transition' must be "smooth", "fullscreen" or "instant"`);
    }
  }
  if (manifest.defaultLocale !== undefined && !isLocaleTag(manifest.defaultLocale)) {
    fail(`Manifest field 'defaultLocale' must be a locale tag such as "en" or "ja-JP"`);
  }
  if (manifest.locales !== undefined) {
    if (!manifest.locales || typeof manifest.locales !== 'object' || Array.isArray(manifest.locales)) {
      fail(`Manifest field 'locales' must be an object mapping locale tags to JSON paths`);
    }
    const entries = Object.entries(manifest.locales);
    if (entries.length === 0) fail(`Manifest field 'locales' must list at least one locale`);
    for (const [locale, path] of entries) {
      if (!isLocaleTag(locale)) {
        fail(`Manifest field 'locales' has an invalid locale tag '${locale}'`);
      }
      if (typeof path !== 'string' || path.trim().length === 0) {
        fail(`Manifest field 'locales.${locale}' must be a non-empty string path`);
      }
    }
    if (manifest.defaultLocale !== undefined && !Object.prototype.hasOwnProperty.call(manifest.locales, manifest.defaultLocale)) {
      fail(`Manifest field 'defaultLocale' ('${manifest.defaultLocale}') must be one of the locales`);
    }
  }
  return manifest;
}

function eventAttribute(type) {
  return type === 'click' ? 'on-click' : `on-${type}`;
}

export class MosaicRuntime {
  /**
   * @param {object} options
   * @param {{resolve: Function, loadText: Function}} options.loader
   * @param {object} options.renderer Renderer implementation (e.g. WebRenderer)
   * @param {import('./wren-engine.js').WrenEngine} options.engine
   * @param {Logger} [options.logger]
   * @param {(error: MosaicError) => void} [options.onError]
   * @param {{get: (url: string) => Promise<string>}} [options.httpClient]
   */
  constructor({ loader, renderer, engine, logger = null, onError = null, httpClient = null, storage = null, storageBackend = null, preferredLanguages = null }) {
    if (!loader) throw new TypeError('MosaicRuntime requires a loader');
    if (!engine) throw new TypeError('MosaicRuntime requires a WrenEngine');
    this.loader = loader;
    this.renderer = renderer ?? null;
    this.engine = engine;
    this.logger = logger ?? new Logger({ scope: 'mosaicboard' });
    this.onError = onError;
    this.httpClient = httpClient ?? createFetchHttpClient();
    this.storageBackend = storageBackend;
    this.storage = storage;
    this.preferredLanguages = preferredLanguages;
    this.i18n = new I18nCatalog();

    this.state = new StateStore();
    this.events = new EventManager();
    this.errors = [];
    this.history = [];
    // Parallel to `history`: { screen, transition, scroll } for each entry so
    // going back can replay the same mode and restore the scroll position.
    this._historyEntries = [];

    this.manifest = null;
    this.manifestUrl = null;
    this.manifestFile = 'manifest.json';
    this.appClass = 'App';
    this.uiFile = null;
    this.wrenFile = null;
    this.uiUrl = null;
    this.wrenUrl = null;
    this.currentScreen = 'main';

    this.tree = null;
    this.idIndex = new Map();
    this.bindings = new Map();
    this._unsubscribers = [];
    this._mounted = false;
    this._started = false;
    this._pendingAction = null;

    this._uiApi = {
      set: (id, value, kind) => this._uiSet(id, value, kind),
      get: (id) => this._uiGet(id),
      show: (id) => this._uiSetVisible(id, true),
      hide: (id) => this._uiSetVisible(id, false),
      navigate: (screen) => this._uiNavigate(screen),
      alert: (message) => this._uiAlert(message),
      toast: (message, action) => this._uiToast(message, action),
      log: (message) => this._uiLog(message),
      back: () => this._uiBack(),
      canBack: () => this._uiCanBack(),
      http: (url, onSuccess, onError) => this._uiHttp(url, onSuccess, onError),
      storage: {
        set: (key, value, kind) => this.storage.set(key, value, kind),
        get: (key) => this.storage.get(key),
        remove: (key) => this.storage.remove(key),
        clear: () => this.storage.clear(),
      },
      i18n: {
        locale: () => this.i18n.locale,
        setLocale: (locale) => this.setLocale(locale),
        t: (key) => this.i18n.t(key),
        has: (key) => this.i18n.has(key),
      },
    };
  }

  get started() {
    return this._started;
  }

  /** Loads manifest.json and boots the application. Throws MosaicError on failure. */
  async start(manifestUrl) {
    this.manifestUrl = manifestUrl;
    this.history = [];
    this._historyEntries = [];
    this._pendingAction = null;
    const manifestText = await this._loadText(
      manifestUrl,
      ErrorCodes.MANIFEST_NOT_FOUND,
      `Manifest file not found: ${this.manifestFile}`,
      { file: this.manifestFile },
    );
    let manifest;
    try {
      manifest = JSON.parse(manifestText);
    } catch (err) {
      throw new MosaicError(ErrorCodes.MANIFEST_INVALID, `manifest.json is not valid JSON: ${err.message}`, {
        file: this.manifestFile,
        cause: err,
      });
    }
    validateManifest(manifest, { file: this.manifestFile });
    this.manifest = manifest;
    if (manifest.runtime?.logLevel) this.logger.setLevel(manifest.runtime.logLevel);
    if (manifest.runtime?.appClass) this.appClass = manifest.runtime.appClass;

    this.uiFile = manifest.entry.ui;
    this.wrenFile = manifest.entry.wren;
    this.uiUrl = this.loader.resolve(manifestUrl, this.uiFile);
    this.wrenUrl = this.loader.resolve(manifestUrl, this.wrenFile);
    this.currentScreen = 'main';

    await this._loadLocales(manifest);

    if (!this.storage) {
      this.storage = new StorageStore({
        namespace: storageNamespace(manifest),
        backend: this.storageBackend,
      });
    }

    const [uiSource, wrenSource] = await Promise.all([
      this._loadText(this.uiUrl, ErrorCodes.UI_FILE_NOT_FOUND, `UI file not found: ${this.uiFile}`, { file: this.uiFile }),
      this._loadText(this.wrenUrl, ErrorCodes.WREN_FILE_NOT_FOUND, `Wren file not found: ${this.wrenFile}`, { file: this.wrenFile }),
    ]);

    await this._boot(uiSource, wrenSource);
  }

  async _loadText(url, missingCode, message, details = {}) {
    try {
      return await this.loader.loadText(url);
    } catch (err) {
      if (err instanceof MosaicError) throw err;
      throw new MosaicError(missingCode, message, { ...details, cause: err?.message ?? String(err) });
    }
  }

  _preferredLanguages() {
    if (Array.isArray(this.preferredLanguages)) return this.preferredLanguages;
    if (typeof this.preferredLanguages === 'string') return [this.preferredLanguages];
    if (typeof navigator !== 'undefined') {
      if (Array.isArray(navigator.languages) && navigator.languages.length > 0) return [...navigator.languages];
      if (typeof navigator.language === 'string' && navigator.language.length > 0) return [navigator.language];
    }
    return [];
  }

  /** Loads every locale JSON declared in manifest.json and selects the first match. */
  async _loadLocales(manifest) {
    const resources = {};
    const declared = manifest.locales ?? {};
    for (const [locale, rel] of Object.entries(declared)) {
      const url = this.loader.resolve(this.manifestUrl, rel);
      const source = await this._loadText(url, ErrorCodes.LOCALE_NOT_FOUND, `Locale file not found: ${rel}`, { file: rel });
      let data;
      try {
        data = JSON.parse(source);
      } catch (err) {
        throw new MosaicError(ErrorCodes.LOCALE_INVALID, `Locale file ${rel} is not valid JSON: ${err.message}`, {
          file: rel,
          cause: err,
        });
      }
      try {
        resources[locale] = validateLocaleResource(data, { file: rel, locale });
      } catch (err) {
        throw new MosaicError(ErrorCodes.LOCALE_INVALID, err.message, { file: rel, cause: err });
      }
    }
    this.i18n = new I18nCatalog({
      defaultLocale: manifest.defaultLocale ?? 'en',
      resources,
      preferred: this._preferredLanguages(),
    });
  }

  /**
   * Switches the active language, updates every localized string in the
   * mounted screen and refreshes the renderer. Called from I18n.setLocale in Wren.
   */
  setLocale(locale) {
    let next;
    try {
      next = this.i18n.setLocale(locale);
    } catch (err) {
      throw new MosaicError(ErrorCodes.UI_API_ERROR, `I18n.setLocale: ${err?.message ?? err}`, {
        file: this.wrenFile,
      });
    }
    if (this.tree) this._relocalizeTree(this.tree);
    return next;
  }

  /**
   * Walks the tree once, remembers strings that contain `@string/key` and
   * writes the current translation in their place (both text and attributes).
   */
  _localizeTree(root) {
    walkElements(root, (node) => {
      const origin = { attrs: {}, text: [] };
      let hasAny = false;
      for (const [name, value] of Object.entries(node.attrs ?? {})) {
        if (hasStringRefs(value)) {
          origin.attrs[name] = value;
          node.attrs[name] = this.i18n.translate(value);
          hasAny = true;
        }
      }
      for (const child of node.children ?? []) {
        if (child.type === 'text' && hasStringRefs(child.value)) {
          origin.text.push({ child, raw: child.value });
          child.value = this.i18n.translate(child.value);
          hasAny = true;
        }
      }
      node._i18nOrigin = hasAny ? origin : null;
    });
  }

  /** Re-translates a tree that was already localized (locale switch). */
  _relocalizeTree(root) {
    walkElements(root, (node) => {
      const origin = node._i18nOrigin;
      if (!origin) return;
      for (const [name, raw] of Object.entries(origin.attrs)) {
        node.attrs[name] = this.i18n.translate(raw);
      }
      for (const entry of origin.text) {
        entry.child.value = this.i18n.translate(entry.raw);
      }
      // Unbound text-like components hold their label in node.value.
      if (node.bind === null && TEXT_LOCALIZABLE.has(node.tag)) {
        node.value = textContent(node);
      }
    });
    // Composite widgets (select, tabs, bottom-nav, radio-group, …) render
    // their children's labels themselves, so every node is offered to the
    // renderer; it refreshes only what it owns.
    if (this._mounted && this.renderer && typeof this.renderer.updateLocale === 'function') {
      walkElements(root, (node) => {
        try {
          this.renderer.updateLocale(node);
        } catch (err) {
          this.logger.error(`Renderer failed to update locale for <${node.tag}>: ${err?.message ?? err}`);
        }
      });
    }
  }

  async _boot(uiSource, wrenSource) {
    const root = parseUi(uiSource, { file: this.uiFile });
    validateUiTree(root, { file: this.uiFile });
    await this._loadEmbeds(root, ['main']);
    this._validateRuntimeTree(root, this.uiFile);
    this._localizeTree(root);

    // Install the tree and state bindings first so UI API calls made from the
    // App constructor already see elements and state.
    this._installTree(root);

    this.engine.init();
    this.engine.attachUi(this._uiApi);
    this.engine.interpret('main', UI_PRELUDE, 'UI prelude');
    this.engine.interpret('main', wrenSource, this.wrenFile);

    if (!this.engine.hasVariable('main', this.appClass)) {
      throw new MosaicError(
        ErrorCodes.WREN_APP_NOT_FOUND,
        `${this.wrenFile} must define class '${this.appClass}'`,
        { file: this.wrenFile },
      );
    }

    this._validateHandlers(root, this.uiFile);

    if (!this.engine.hasMethod(this.appClass, 'new()', true)) {
      throw new MosaicError(
        ErrorCodes.WREN_APP_INSTANTIATION_ERROR,
        `Class '${this.appClass}' must define a constructor 'construct new()'`,
        { file: this.wrenFile },
      );
    }
    this.engine.instantiate(this.appClass, this.wrenFile);

    this._bindEvents(root);
    this._mountRenderer();
    this._started = true;

    let elementCount = 0;
    walkElements(root, () => { elementCount += 1; });
    this.logger.info(
      `Loaded app "${this.manifest.name}": ${elementCount} elements, ${this.events.size} event handlers, ${this.state.keys().length} state keys (${this.uiFile}, ${this.wrenFile})`,
    );

    if (this._pendingAction) {
      const action = this._pendingAction;
      this._pendingAction = null;
      await this._runAction(action);
    }
  }

  // --- tree, state bindings and events ---------------------------------------------

  _initialValue(node) {
    switch (node.tag) {
      case 'text':
      case 'button':
      case 'badge':
      case 'chip':
      case 'textarea':
      case 'list-item':
      case 'chat-bubble':
        return textContent(node);
      case 'input':
        return '';
      case 'checkbox':
      case 'switch':
        return node.attrs.checked === 'true';
      case 'accordion-item':
      case 'sidebar':
      case 'bottom-sheet':
        return node.attrs.open === 'true';
      case 'bottom-nav': {
        const items = (node.children ?? []).filter((c) => c.type === 'element' && c.tag === 'bottom-nav-item');
        return items[0]?.attrs.value ?? '';
      }
      case 'list':
        return listOrderKeys(node).join(',');
      case 'tabs': {
        const tabs = (node.children ?? []).filter((c) => c.type === 'element' && c.tag === 'tab');
        return tabs[0]?.attrs.value ?? '';
      }
      case 'radio-group': {
        const radios = (node.children ?? []).filter((c) => c.type === 'element' && c.tag === 'radio');
        const checked = radios.find((r) => r.attrs.checked === 'true');
        return checked ? checked.attrs.value : (radios[0]?.attrs.value ?? '');
      }
      case 'select': {
        const options = (node.children ?? []).filter((c) => c.type === 'element' && c.tag === 'option');
        const selected = options.find((o) => o.attrs.selected === 'true');
        return selected ? selected.attrs.value : (options[0]?.attrs.value ?? '');
      }
      case 'slider': {
        if (node.attrs.value !== undefined) return Number(node.attrs.value);
        return node.attrs.min !== undefined ? Number(node.attrs.min) : 0;
      }
      case 'progress':
        return node.attrs.value !== undefined ? Number(node.attrs.value) : 0;
      default:
        return '';
    }
  }

  /**
   * Checks runtime-level constraints across the whole tree (including
   * embedded screens): globally unique ids and bind types compatible with
   * existing state. Runs before any teardown so a failure keeps the old screen.
   */
  _validateRuntimeTree(root, fileLabel) {
    const seen = new Map();
    walkElements(root, (node) => {
      if (node.id !== null) {
        if (seen.has(node.id)) {
          const loc = node.attrLocations?.id ?? node.location ?? {};
          const prev = seen.get(node.id);
          throw new MosaicError(
            ErrorCodes.UI_DUPLICATE_ID,
            `Duplicate id '${node.id}': already used by <${prev.tag}>${prev.location?.file && prev.location.file !== (loc.file ?? fileLabel) ? ` in ${prev.location.file}` : ''} at line ${prev.location?.line ?? '?'}, column ${prev.location?.column ?? '?'}`,
            {
              file: loc.file ?? fileLabel,
              line: loc.line ?? null,
              column: loc.column ?? null,
              element: elementLabel(node),
              attribute: 'id',
            },
          );
        }
        seen.set(node.id, node);
      }
      if (node.bind === null) return;
      const expected = BIND_TYPES[node.tag] ?? 'string';
      if (this.state.has(node.bind) && this.state.typeOf(node.bind) !== expected) {
        const loc = node.attrLocations?.bind ?? node.location ?? {};
        throw new MosaicError(
          ErrorCodes.UI_STATE_TYPE_MISMATCH,
          `State '${node.bind}' is ${this.state.typeOf(node.bind)} and cannot be bound to <${node.tag}> (expects ${expected})`,
          {
            file: loc.file ?? fileLabel,
            line: loc.line ?? null,
            column: loc.column ?? null,
            element: elementLabel(node),
            attribute: 'bind',
          },
        );
      }
    });
  }

  _installTree(root) {
    this._clearBindings();
    this.tree = root;
    this.idIndex = new Map();
    this.bindings = new Map();

    walkElements(root, (node) => {
      if (node.id !== null) this.idIndex.set(node.id, node);
      node.value = this._initialValue(node);
      if (COLLAPSIBLE.has(node.tag)) node.visible = Boolean(node.value);

      if (node.bind === null) return;

      const expectedType = BIND_TYPES[node.tag] ?? 'string';
      if (!this.state.has(node.bind)) {
        this.state.define(node.bind, node.value);
      } else if (this.state.typeOf(node.bind) !== expectedType) {
        const loc = node.attrLocations.bind ?? node.location;
        throw new MosaicError(
          ErrorCodes.UI_STATE_TYPE_MISMATCH,
          `State '${node.bind}' is ${this.state.typeOf(node.bind)} and cannot be bound to <${node.tag}> (expects ${expectedType})`,
          {
            file: loc.file ?? this.uiFile,
            line: loc.line ?? null,
            column: loc.column ?? null,
            element: elementLabel(node),
            attribute: 'bind',
          },
        );
      }
      node.value = this.state.get(node.bind);
      if (COLLAPSIBLE.has(node.tag)) node.visible = Boolean(node.value);
      const unsubscribe = this.state.subscribe(node.bind, (value) => this._onStateChange(node, value));
      this._unsubscribers.push(unsubscribe);
      if (!this.bindings.has(node.bind)) this.bindings.set(node.bind, []);
      this.bindings.get(node.bind).push(node);
    });
  }

  _clearBindings() {
    for (const unsubscribe of this._unsubscribers) unsubscribe();
    this._unsubscribers = [];
  }

  _validateHandlers(root, fileLabel) {
    const missing = [];
    walkElements(root, (node) => {
      const candidates = [
        ['on-click', node.handler],
        ['on-change', node.changeHandler],
      ];
      for (const [attr, handler] of candidates) {
        if (!handler) continue;
        if (!this.engine.hasMethod(this.appClass, `${handler}()`, false)) {
          const loc = node.attrLocations?.[attr] ?? node.location;
          missing.push({ handler, node, loc, attr, file: loc.file ?? fileLabel });
        }
      }
    });
    if (missing.length === 0) return;
    const list = missing
      .map((m) => `'${m.handler}' (${m.file}:${m.loc.line}:${m.loc.column})`)
      .join(', ');
    const first = missing[0];
    throw new MosaicError(
      ErrorCodes.UI_EVENT_HANDLER_NOT_FOUND,
      `Event handler${missing.length > 1 ? 's' : ''} not defined in class ${this.appClass}: ${list}`,
      {
        file: first.file,
        line: first.loc.line,
        column: first.loc.column,
        element: elementLabel(first.node),
        attribute: first.attr,
        details: {
          missing: missing.map((m) => ({
            handler: m.handler,
            line: m.loc.line,
            column: m.loc.column,
            element: elementLabel(m.node),
            attribute: m.attr,
          })),
        },
      },
    );
  }

  _bindEvents(root) {
    walkElements(root, (node) => {
      if (node.handler !== null) this.events.register(node, 'click', node.handler);
      if (node.changeHandler !== null) this.events.register(node, 'change', node.changeHandler);
    });
  }

  _mountRenderer(transition = {}) {
    if (!this.renderer) return;
    const mode = transition.mode
      ?? this.tree?.attrs?.transition
      ?? this.manifest?.transition
      ?? DEFAULT_TRANSITION;
    try {
      this.renderer.mount(this.tree, {
        onEvent: (node, type) => { void this.dispatch(node, type); },
        onInput: (node, value) => this.handleInput(node, value),
        onChange: (node, value) => { void this.handleChange(node, value); },
        onBack: () => {
          void this.back().catch((err) => {
            this._report(asMosaicError(err, ErrorCodes.UI_NAVIGATE_FAILED, 'Back navigation failed', {
              file: this.uiFile,
            }));
          });
        },
        resolveAsset: (src) => this.loader.resolve(this.uiUrl, src),
        appName: this.manifest?.name ?? '',
        appVersion: this.manifest?.version ?? null,
        direction: transition.direction ?? 'initial',
        transition: mode,
        canBack: this.history.length > 0,
        themePrimary: this.manifest?.theme?.primary ?? null,
      });
      this._mounted = true;
    } catch (err) {
      this._mounted = false;
      throw new MosaicError(
        ErrorCodes.RENDER_ERROR,
        `Renderer failed to render <${this.tree?.tag ?? '?'}>: ${err?.message ?? err}`,
        { cause: err, file: this.uiFile },
      );
    }
  }

  // --- state and input -------------------------------------------------------------

  _onStateChange(node, value) {
    if (Object.is(node.value, value)) return;
    node.value = value;
    if (COLLAPSIBLE.has(node.tag)) {
      node.visible = Boolean(value);
      this._renderUpdate(node, { value, visible: node.visible });
      return;
    }
    this._renderUpdate(node, { value });
  }

  _renderUpdate(node, patch) {
    if (!this._mounted || !this.renderer || typeof this.renderer.updateElement !== 'function') return;
    try {
      this.renderer.updateElement(node, patch);
    } catch (err) {
      this._report(new MosaicError(
        ErrorCodes.RENDER_ERROR,
        `Renderer failed to update <${node.tag}>: ${err?.message ?? err}`,
        {
          file: this.uiFile,
          line: node.location?.line ?? null,
          column: node.location?.column ?? null,
          element: elementLabel(node),
          cause: err,
        },
      ));
    }
  }

  _coerceControlValue(node, rawValue) {
    switch (node.tag) {
      case 'checkbox':
      case 'switch':
      case 'accordion-item':
      case 'sidebar':
      case 'bottom-sheet':
        if (typeof rawValue === 'boolean') return rawValue;
        return rawValue === 'true' || rawValue === 1 || rawValue === '1';
      case 'slider':
      case 'progress': {
        const number = typeof rawValue === 'number' ? rawValue : Number(rawValue);
        return Number.isFinite(number) ? number : (typeof node.value === 'number' ? node.value : 0);
      }
      default:
        return String(rawValue);
    }
  }

  _syncInput(node, rawValue) {
    const value = this._coerceControlValue(node, rawValue);
    if (COLLAPSIBLE.has(node.tag)) node.visible = Boolean(value);
    if (node.bind !== null) {
      try {
        this.state.set(node.bind, value);
      } catch (err) {
        this._report(asMosaicError(err, ErrorCodes.UI_STATE_TYPE_MISMATCH, `Input on ${elementLabel(node)} failed`, {
          file: this.uiFile,
          line: node.location?.line ?? null,
          column: node.location?.column ?? null,
          element: elementLabel(node),
          attribute: 'bind',
        }));
        return false;
      }
      return true;
    }
    if (!Object.is(node.value, value)) node.value = value;
    return true;
  }

  /** Called by the renderer when an input-like control changes its value. */
  handleInput(node, rawValue) {
    return this._syncInput(node, rawValue);
  }

  /** Syncs the value and invokes the element's on-change handler, if any. */
  async handleChange(node, rawValue) {
    if (!this._syncInput(node, rawValue)) return false;
    if (node.changeHandler === null) return true;
    return this.dispatch(node, 'change');
  }

  // --- events ----------------------------------------------------------------------

  _reportActionFailure(err, action, node) {
    const base = asMosaicError(err, ErrorCodes.UI_NAVIGATE_FAILED, `Navigation failed`, {
      file: this.uiFile,
    });
    const label = action.type === 'back' ? 'UI.back()' : `UI.navigate('${action.screen}')`;
    this._report(new MosaicError(base.code, base.message, {
      file: base.file ?? this.uiFile,
      line: base.line,
      column: base.column,
      element: elementLabel(node),
      attribute: node.changeHandler !== null && action.fromEventType === 'change' ? 'on-change' : 'on-click',
      cause: base.cause ?? `${label} failed`,
      related: base.related,
      uiError: base.uiError,
      details: base.details,
    }));
  }

  /**
   * Invokes the Wren handler bound to (node, type). Runtime errors are reported
   * (logged and shown by the renderer) and never silently swallowed.
   * Elements carrying `to="screen"` or `toggle="id"` act without a handler.
   */
  async dispatch(node, type = 'click') {
    if (!this._started) {
      this._report(new MosaicError(ErrorCodes.RUNTIME_NOT_STARTED, `Cannot dispatch '${type}': runtime is not started`, {
        element: elementLabel(node),
      }));
      return false;
    }
    const binding = this.events.get(node, type);
    if (!binding) {
      if (type === 'click' && node.to !== null && node.to !== undefined) return this._activateNavigation(node);
      if (type === 'click' && node.toggle !== null && node.toggle !== undefined) return this._activateToggle(node);
      const loc = node.location ?? {};
      this._report(new MosaicError(ErrorCodes.UI_EVENT_HANDLER_NOT_FOUND, `No '${type}' event is registered on ${elementLabel(node)}`, {
        file: loc.file ?? this.uiFile,
        line: loc.line ?? null,
        column: loc.column ?? null,
        element: elementLabel(node),
      }));
      return false;
    }
    // Capture the pressed element's geometry before Wren can navigate away:
    // the container transform starts from that rectangle.
    this._captureOrigin(node, type);
    try {
      this.engine.callApp(binding.handler, this.wrenFile);
    } catch (err) {
      const base = asMosaicError(err, ErrorCodes.WREN_RUNTIME_ERROR, `Event handler '${binding.handler}' failed`, {
        file: this.wrenFile,
      });
      this._report(new MosaicError(base.code, base.message, {
        file: base.file ?? this.wrenFile,
        line: base.line,
        column: base.column,
        element: elementLabel(node),
        attribute: eventAttribute(type),
        cause: base.cause ?? null,
        related: base.related,
        uiError: base.uiError,
        details: base.details,
      }));
      this._clearOrigin();
      return false;
    }
    if (this._pendingAction) {
      const action = this._pendingAction;
      action.fromEventType = type;
      this._pendingAction = null;
      try {
        await this._runAction(action);
      } catch (err) {
        this._reportActionFailure(err, action, node);
        return false;
      }
    } else {
      this._clearOrigin();
    }
    return true;
  }

  _captureOrigin(node, type = 'click') {
    if (type !== 'click' || !node) return;
    if (this.renderer && typeof this.renderer.captureOrigin === 'function') {
      try {
        this.renderer.captureOrigin(node);
      } catch { /* geometry capture is best effort */ }
    }
  }

  _clearOrigin() {
    if (this.renderer && typeof this.renderer.clearOrigin === 'function') {
      try {
        this.renderer.clearOrigin();
      } catch { /* ignore */ }
    }
  }

  async _activateNavigation(node) {
    this._captureOrigin(node);
    try {
      await this.navigate(node.to);
    } catch (err) {
      this._reportActionFailure(err, { type: 'navigate', screen: node.to, fromEventType: 'click' }, node);
      return false;
    }
    return true;
  }

  async _activateToggle(node) {
    const target = this.idIndex.get(node.toggle);
    if (!target) {
      const loc = node.attrLocations?.toggle ?? node.location ?? {};
      this._report(new MosaicError(
        ErrorCodes.UI_ELEMENT_NOT_FOUND,
        `toggle="${node.toggle}": no element with that id`,
        {
          file: loc.file ?? this.uiFile,
          line: loc.line ?? null,
          column: loc.column ?? null,
          element: elementLabel(node),
          attribute: 'toggle',
        },
      ));
      return false;
    }
    if (!COLLAPSIBLE.has(target.tag)) {
      this._report(new MosaicError(
        ErrorCodes.UI_API_ERROR,
        `toggle="${node.toggle}": <${target.tag}> cannot be toggled (expected <sidebar> or <accordion-item>)`,
        { file: this.uiFile, element: elementLabel(node), attribute: 'toggle' },
      ));
      return false;
    }
    try {
      this._uiSetVisible(node.toggle, !target.visible);
    } catch (err) {
      this._report(asMosaicError(err, ErrorCodes.UI_API_ERROR, `toggle="${node.toggle}" failed`, {
        file: this.uiFile,
        element: elementLabel(node),
        attribute: 'toggle',
      }));
      return false;
    }
    // The widget reports its own state change, like a control the user touched.
    if (target.changeHandler !== null) await this.dispatch(target, 'change');
    return true;
  }

  // --- navigation and history -------------------------------------------------------

  _resolveScreen(screen, apiLabel = 'UI.navigate') {
    if (typeof screen !== 'string' || screen.length === 0) {
      throw new MosaicError(ErrorCodes.UI_SCREEN_NOT_FOUND, `${apiLabel}: screen name must be a non-empty string`, {
        file: this.uiFile,
      });
    }
    if (screen === 'main') return this.manifest.entry.ui;
    if (this.manifest.screens && Object.prototype.hasOwnProperty.call(this.manifest.screens, screen)) {
      return this.manifest.screens[screen];
    }
    const available = ['main', ...Object.keys(this.manifest.screens ?? {})].join(', ');
    throw new MosaicError(
      ErrorCodes.UI_SCREEN_NOT_FOUND,
      `${apiLabel}: unknown screen '${screen}' (available: ${available})`,
      { file: this.uiFile },
    );
  }

  /**
   * Loads embedded screens recursively and attaches their trees as children of
   * each <embed> node. Cycle and depth checks guard against runaway nesting.
   */
  async _loadEmbeds(root, stack) {
    const embeds = [];
    walkElements(root, (node) => {
      if (node.tag === 'embed' && !(node.children && node.children.length > 0)) embeds.push(node);
    });
    for (const node of embeds) {
      const screen = node.attrs.screen;
      const loc = node.attrLocations?.screen ?? node.location ?? {};
      if (stack.includes(screen)) {
        throw new MosaicError(
          ErrorCodes.UI_EMBED_CYCLE,
          `Embed cycle detected: ${[...stack, screen].join(' -> ')}`,
          {
            file: loc.file ?? this.uiFile,
            line: loc.line ?? null,
            column: loc.column ?? null,
            element: elementLabel(node),
            attribute: 'screen',
          },
        );
      }
      if (stack.length > MAX_EMBED_DEPTH) {
        throw new MosaicError(
          ErrorCodes.UI_EMBED_DEPTH,
          `Embed nesting is too deep (maximum ${MAX_EMBED_DEPTH} levels): ${[...stack, screen].join(' -> ')}`,
          {
            file: loc.file ?? this.uiFile,
            line: loc.line ?? null,
            column: loc.column ?? null,
            element: elementLabel(node),
            attribute: 'screen',
          },
        );
      }
      let rel;
      try {
        rel = this._resolveScreen(screen, 'UI.embed');
      } catch (err) {
        if (err instanceof MosaicError && !err.element) {
          err.element = elementLabel(node);
          err.attribute = 'screen';
          err.file = err.file ?? loc.file ?? this.uiFile;
          if (err.line == null) err.line = loc.line ?? null;
          if (err.column == null) err.column = loc.column ?? null;
        }
        throw err;
      }
      const url = this.loader.resolve(this.manifestUrl, rel);
      const source = await this._loadText(url, ErrorCodes.UI_FILE_NOT_FOUND, `UI file not found: ${rel}`, { file: rel });
      let embeddedRoot;
      try {
        embeddedRoot = parseUi(source, { file: rel });
        validateUiTree(embeddedRoot, { file: rel });
      } catch (err) {
        if (err instanceof MosaicError) {
          err.element = err.element ?? elementLabel(node);
          err.details = { ...err.details, embeddedScreen: screen, embeddedFile: rel };
        }
        throw err;
      }
      await this._loadEmbeds(embeddedRoot, [...stack, screen]);
      node.embeddedScreen = screen;
      node.embeddedFile = rel;
      node.children = [embeddedRoot];
    }
  }

  async _loadScreen(screen, stack = [screen]) {
    const rel = this._resolveScreen(screen);
    const url = this.loader.resolve(this.manifestUrl, rel);
    const source = await this._loadText(url, ErrorCodes.UI_FILE_NOT_FOUND, `UI file not found: ${rel}`, { file: rel });
    const root = parseUi(source, { file: rel });
    validateUiTree(root, { file: rel });
    await this._loadEmbeds(root, stack);
    this._validateRuntimeTree(root, rel);
    this._validateHandlers(root, rel);
    this._localizeTree(root);
    return { rel, url, root };
  }

  _defaultTransition(root) {
    return root?.attrs?.transition
      ?? this.manifest?.transition
      ?? DEFAULT_TRANSITION;
  }

  _captureScroll() {
    if (this.renderer && typeof this.renderer.captureScroll === 'function') {
      try {
        return this.renderer.captureScroll();
      } catch {
        return null;
      }
    }
    return null;
  }

  _pendingOriginTransition() {
    if (this.renderer && typeof this.renderer.pendingTransition === 'function') {
      try {
        return this.renderer.pendingTransition();
      } catch {
        return null;
      }
    }
    return null;
  }

  async _swapScreen(screen, { rel, url, root }, direction = 'forward', options = {}) {
    const transition = options.mode ?? this._defaultTransition(root);
    // A screen change with a transition keeps the outgoing screen on screen
    // for the duration of the animation: the renderer takes ownership of that
    // DOM (and drops its listeners) instead of tearing it down.
    let retained = false;
    if (this._mounted && this.renderer) {
      if (typeof this.renderer.prepareSwap === 'function') {
        try {
          retained = this.renderer.prepareSwap(direction, transition) === true;
        } catch (err) {
          this.logger.error(`Renderer transition preparation failed: ${err?.message ?? err}`);
          retained = false;
        }
      } else if (direction === 'back' && typeof this.renderer.leaveScreen === 'function') {
        try {
          await this.renderer.leaveScreen('back');
        } catch (err) {
          this.logger.error(`Renderer transition failed: ${err?.message ?? err}`);
        }
      }
    }
    // Tear down the whole screen: DOM, DOM listeners, event bindings and state
    // subscriptions. Navigation is a screen swap, not an incremental update.
    if (!retained && this._mounted && this.renderer && typeof this.renderer.destroy === 'function') {
      try {
        this.renderer.destroy();
      } catch (err) {
        throw new MosaicError(ErrorCodes.RENDER_ERROR, `Renderer failed while removing the previous screen: ${err?.message ?? err}`, {
          cause: err,
          file: rel,
        });
      }
    }
    this._mounted = false;
    this.events.clear();

    this.uiFile = rel;
    this.uiUrl = url;
    this.currentScreen = screen;
    this._installTree(root);
    this._bindEvents(root);
    this._mountRenderer({ direction, mode: transition });
    if (direction === 'back' && options.restoreScroll && this.renderer && typeof this.renderer.restoreScroll === 'function') {
      try {
        this.renderer.restoreScroll(options.restoreScroll);
      } catch (err) {
        this.logger.error(`Renderer failed to restore scroll position: ${err?.message ?? err}`);
      }
    }
    this.logger.info(`Navigated to screen '${screen}' (${rel}): ${this.events.size} event handlers`);
  }

  async navigate(screen) {
    const loaded = await this._loadScreen(screen);
    if (screen !== this.currentScreen) {
      const scroll = this._captureScroll();
      // A `transition` on the pressed element wins over the destination's own
      // default; record the mode used so going back can replay it in reverse.
      const mode = this._pendingOriginTransition() ?? this._defaultTransition(loaded.root);
      this.history.push(this.currentScreen);
      this._historyEntries.push({ screen: this.currentScreen, transition: mode, scroll });
      await this._swapScreen(screen, loaded, 'forward', { mode });
      return;
    }
    await this._swapScreen(screen, loaded, 'forward', { mode: this._pendingOriginTransition() ?? undefined });
  }

  async back() {
    if (this.history.length === 0) {
      throw new MosaicError(ErrorCodes.UI_HISTORY_EMPTY, 'UI.back: no previous screen in history', {
        file: this.uiFile,
      });
    }
    const target = this.history[this.history.length - 1];
    // Load first: a broken target must leave history untouched.
    const loaded = await this._loadScreen(target);
    const entry = this._historyEntries[this._historyEntries.length - 1] ?? null;
    this.history.pop();
    if (entry) this._historyEntries.pop();
    const mode = entry?.transition ?? this._defaultTransition(loaded.root);
    await this._swapScreen(target, loaded, 'back', {
      mode,
      restoreScroll: entry?.scroll ?? null,
    });
  }

  async _runAction(action) {
    if (action.type === 'navigate') await this.navigate(action.screen);
    else if (action.type === 'back') {
      this._clearOrigin();
      await this.back();
    }
  }

  // --- UI API host implementation (called from Wren through wasm) -------------------

  _decodeUiValue(rawValue, kind) {
    if (kind === 'string') return rawValue;
    if (kind === 'number') {
      const number = Number(rawValue);
      if (!Number.isFinite(number)) {
        throw new MosaicError(ErrorCodes.UI_STATE_TYPE_MISMATCH, `UI.set: invalid number value '${rawValue}'`);
      }
      return number;
    }
    if (kind === 'bool') return rawValue === 'true';
    throw new MosaicError(ErrorCodes.UI_API_ERROR, `UI.set: unsupported value kind '${kind}'`);
  }

  _uiSet(id, rawValue, kind) {
    const value = this._decodeUiValue(rawValue, kind);
    const node = this.idIndex.get(id);
    if (node) {
      if (node.bind !== null) {
        try {
          this.state.set(node.bind, value);
        } catch (err) {
          if (err instanceof MosaicError) {
            err.file = err.file ?? this.uiFile;
            err.details = { ...err.details, element: elementLabel(node) };
          }
          throw err;
        }
        return;
      }
      if (!VALUE_BEARING.has(node.tag)) {
        throw new MosaicError(
          ErrorCodes.UI_ELEMENT_NOT_VALUE_BEARING,
          `UI.set: element '${id}' (<${node.tag}>) does not hold a value`,
          { file: this.uiFile, element: elementLabel(node) },
        );
      }
      const expected = BIND_TYPES[node.tag] ?? 'string';
      if (typeof value !== expected) {
        throw new MosaicError(
          ErrorCodes.UI_STATE_TYPE_MISMATCH,
          `UI.set: element '${id}' (<${node.tag}>) expects a ${expected} value, got ${typeof value}`,
          { file: this.uiFile, element: elementLabel(node) },
        );
      }
      if (!Object.is(node.value, value)) {
        node.value = value;
        if (COLLAPSIBLE.has(node.tag)) {
          node.visible = Boolean(value);
          this._renderUpdate(node, { value, visible: node.visible });
          return;
        }
        this._renderUpdate(node, { value });
      }
      return;
    }
    if (this.state.has(id)) {
      try {
        this.state.set(id, value);
      } catch (err) {
        if (err instanceof MosaicError) err.file = err.file ?? this.uiFile;
        throw err;
      }
      return;
    }
    throw new MosaicError(ErrorCodes.UI_ELEMENT_NOT_FOUND, `UI.set: no element or state named '${id}'`, {
      file: this.uiFile,
    });
  }

  _uiGet(id) {
    const node = this.idIndex.get(id);
    if (node) {
      if (node.bind !== null) return String(this.state.get(node.bind));
      if (!VALUE_BEARING.has(node.tag)) {
        throw new MosaicError(
          ErrorCodes.UI_ELEMENT_NOT_VALUE_BEARING,
          `UI.get: element '${id}' (<${node.tag}>) does not hold a value`,
          { file: this.uiFile, element: elementLabel(node) },
        );
      }
      return String(node.value ?? '');
    }
    if (this.state.has(id)) return String(this.state.get(id));
    throw new MosaicError(
      ErrorCodes.UI_ELEMENT_NOT_FOUND,
      `UI.get: no element or state named '${id}'`,
      { file: this.uiFile },
    );
  }

  _uiSetVisible(id, visible) {
    const node = this.idIndex.get(id);
    if (!node) {
      throw new MosaicError(
        ErrorCodes.UI_ELEMENT_NOT_FOUND,
        `UI.${visible ? 'show' : 'hide'}: element '${id}' not found`,
        { file: this.uiFile },
      );
    }
    if (COLLAPSIBLE.has(node.tag) && node.bind !== null) {
      // Bound widgets keep their open state in the state store so every bound
      // element (a toggle switch, the sidebar itself) stays in sync.
      this.state.set(node.bind, visible);
      return;
    }
    if (node.visible === visible) return;
    node.visible = visible;
    if (COLLAPSIBLE.has(node.tag)) {
      node.value = visible;
      this._renderUpdate(node, { visible, value: visible });
      return;
    }
    this._renderUpdate(node, { visible });
  }

  _uiNavigate(screen) {
    // Validate now so an unknown screen surfaces as a Wren runtime error at the
    // call site; the actual async screen load happens after the handler returns.
    this._resolveScreen(screen);
    this._pendingAction = { type: 'navigate', screen };
  }

  _uiBack() {
    if (this.history.length === 0) {
      throw new MosaicError(ErrorCodes.UI_HISTORY_EMPTY, 'UI.back: no previous screen in history', {
        file: this.uiFile,
      });
    }
    this._pendingAction = { type: 'back' };
  }

  _uiCanBack() {
    return this.history.length > 0;
  }

  _resolveHttpUrl(url) {
    if (typeof url !== 'string' || url.trim().length === 0) {
      throw new MosaicError(ErrorCodes.UI_API_ERROR, 'HTTP.get: url must be a non-empty string', {
        file: this.wrenFile,
      });
    }
    const trimmed = url.trim();
    if (/^https?:\/\//i.test(trimmed)) return trimmed;
    if (/^[A-Za-z][A-Za-z0-9+.-]*:/.test(trimmed)) {
      throw new MosaicError(ErrorCodes.UI_API_ERROR, `HTTP.get: unsupported URL scheme in '${trimmed}' (only http and https are allowed)`, {
        file: this.wrenFile,
      });
    }
    return this.loader.resolve(this.manifestUrl, trimmed);
  }

  _checkCallbackHandler(name, role) {
    if (typeof name !== 'string' || name.length === 0) {
      throw new MosaicError(ErrorCodes.UI_API_ERROR, `HTTP.get: ${role} callback name must be a non-empty string`, {
        file: this.wrenFile,
      });
    }
    // Runs inside a Wren foreign call: use the stack-safe hasAppMethod check.
    const exists = typeof this.engine.hasAppMethod === 'function'
      ? this.engine.hasAppMethod(`${name}(_)`)
      : this.engine.hasMethod(this.appClass, `${name}(_)`, false);
    if (!exists) {
      throw new MosaicError(
        ErrorCodes.UI_EVENT_HANDLER_NOT_FOUND,
        `HTTP.get: ${role} callback '${name}' is not defined in class ${this.appClass}`,
        { file: this.wrenFile },
      );
    }
  }

  _uiHttp(url, onSuccess, onError) {
    const resolved = this._resolveHttpUrl(url);
    this._checkCallbackHandler(onSuccess, 'success');
    const hasErrorHandler = typeof onError === 'string' && onError.length > 0;
    if (hasErrorHandler) this._checkCallbackHandler(onError, 'error');

    let pending;
    try {
      pending = Promise.resolve(this.httpClient.get(resolved));
    } catch (err) {
      pending = Promise.reject(err);
    }
    pending.then(
      (body) => this._deliverHttp(onSuccess, body === undefined || body === null ? '' : String(body), resolved),
      (err) => {
        if (!this._started) return;
        const reason = err?.message ? err.message : String(err);
        if (hasErrorHandler) {
          return this._deliverHttp(onError, reason, resolved, true);
        }
        this._report(new MosaicError(ErrorCodes.HTTP_ERROR, `HTTP.get failed for ${resolved}: ${reason}`, {
          file: this.wrenFile,
        }));
      },
    ).catch((err) => {
      this.logger.error(`HTTP callback handling failed: ${err?.message ?? err}`);
    });
  }

  async _deliverHttp(handler, payload, url, isError = false) {
    if (!this._started) return;
    try {
      this.engine.callAppWithString(handler, payload, this.wrenFile);
    } catch (err) {
      const base = asMosaicError(err, ErrorCodes.WREN_RUNTIME_ERROR, `HTTP callback '${handler}' failed`, {
        file: this.wrenFile,
      });
      this._report(new MosaicError(base.code, base.message, {
        file: base.file ?? this.wrenFile,
        line: base.line,
        column: base.column,
        cause: base.cause ?? `${isError ? 'HTTP error' : 'HTTP response'} callback '${handler}' for ${url} failed`,
        related: base.related,
        uiError: base.uiError,
        details: base.details,
      }));
      return;
    }
    if (this._pendingAction) {
      const action = this._pendingAction;
      this._pendingAction = null;
      try {
        await this._runAction(action);
      } catch (err) {
        this._report(asMosaicError(err, ErrorCodes.UI_NAVIGATE_FAILED, `Navigation failed after HTTP callback '${handler}'`, {
          file: this.uiFile,
        }));
      }
    }
  }

  _uiAlert(message) {
    if (!this.renderer || typeof this.renderer.showAlert !== 'function') {
      throw new MosaicError(ErrorCodes.RENDER_ERROR, 'UI.alert: the renderer does not implement showAlert(message)', {
        file: this.uiFile,
      });
    }
    try {
      this.renderer.showAlert(String(message));
    } catch (err) {
      throw new MosaicError(ErrorCodes.RENDER_ERROR, `UI.alert failed: ${err?.message ?? err}`, {
        file: this.uiFile,
        cause: err,
      });
    }
  }

  /** Turns a Wren method name into a snackbar action label: `markRead` -> "Mark read". */
  _actionLabel(handler) {
    const spaced = String(handler)
      .replace(/[_-]+/g, ' ')
      .replace(/([a-z0-9])([A-Z])/g, '$1 $2')
      .replace(/\s+/g, ' ')
      .trim();
    if (spaced.length === 0) return 'Action';
    return spaced.charAt(0).toUpperCase() + spaced.slice(1).toLowerCase();
  }

  _uiToast(message, action = '') {
    if (!this.renderer || typeof this.renderer.showToast !== 'function') {
      throw new MosaicError(ErrorCodes.RENDER_ERROR, 'UI.toast: the renderer does not implement showToast(message)', {
        file: this.uiFile,
      });
    }
    if (typeof message !== 'string' || message.trim().length === 0) {
      throw new MosaicError(ErrorCodes.UI_API_ERROR, 'UI.toast: message must be a non-empty string', {
        file: this.wrenFile,
      });
    }
    const handler = typeof action === 'string' ? action.trim() : '';
    // eslint-disable-next-line no-control-regex
    if (/[\u0000-\u0008\u000b\u000c\u000e-\u001f]/.test(message)) {
      throw new MosaicError(ErrorCodes.UI_API_ERROR, 'UI.toast: message contains control characters', {
        file: this.wrenFile,
      });
    }
    if (handler.length > 0) {
      const exists = typeof this.engine.hasAppMethod === 'function'
        ? this.engine.hasAppMethod(`${handler}()`)
        : this.engine.hasMethod(this.appClass, `${handler}()`, false);
      if (!exists) {
        throw new MosaicError(
          ErrorCodes.UI_EVENT_HANDLER_NOT_FOUND,
          `UI.toast: action '${handler}' is not defined in class ${this.appClass}`,
          { file: this.wrenFile },
        );
      }
    }
    try {
      return this.renderer.showToast(message, {
        action: handler.length > 0 ? this._actionLabel(handler) : null,
        onAction: handler.length > 0 ? () => this._runToastAction(handler) : null,
      });
    } catch (err) {
      throw new MosaicError(ErrorCodes.RENDER_ERROR, `UI.toast failed: ${err?.message ?? err}`, {
        file: this.uiFile,
        cause: err,
      });
    }
  }

  _runToastAction(handler) {
    try {
      this.engine.callApp(handler, this.wrenFile);
    } catch (err) {
      const base = asMosaicError(err, ErrorCodes.WREN_RUNTIME_ERROR, `Toast action '${handler}' failed`, {
        file: this.wrenFile,
      });
      this._report(new MosaicError(base.code, base.message, {
        file: base.file ?? this.wrenFile,
        line: base.line,
        column: base.column,
        cause: base.cause ?? null,
        related: base.related,
        uiError: base.uiError,
        details: base.details,
      }));
      return;
    }
    if (this._pendingAction) {
      const action = this._pendingAction;
      this._pendingAction = null;
      void this._runAction(action).catch((err) => {
        this._report(asMosaicError(err, ErrorCodes.UI_NAVIGATE_FAILED, `Navigation failed after toast action '${handler}'`, {
          file: this.uiFile,
        }));
      });
    }
  }

  _uiLog(message) {
    this.logger.info(`[UI] ${message}`);
  }

  // --- error reporting and lifecycle -----------------------------------------------

  _report(error) {
    const mosaic = asMosaicError(error, ErrorCodes.WREN_RUNTIME_ERROR, 'Unknown runtime error');
    this.errors.push(mosaic);
    this.logger.error(mosaic.format());
    if (this.renderer && typeof this.renderer.showError === 'function') {
      try {
        this.renderer.showError(mosaic);
      } catch (err) {
        this.logger.error(`Failed to display error in renderer: ${err?.message ?? err}`);
      }
    }
    if (typeof this.onError === 'function') {
      try {
        this.onError(mosaic);
      } catch (err) {
        this.logger.error(`onError callback failed: ${err?.message ?? err}`);
      }
    }
  }

  /** Tears down DOM, events, subscriptions and the Wren VM. */
  dispose() {
    this._clearBindings();
    this.events.clear();
    if (this._mounted && this.renderer && typeof this.renderer.destroy === 'function') {
      try { this.renderer.destroy(); } catch { /* teardown best effort */ }
    }
    this._mounted = false;
    this._started = false;
    this._pendingAction = null;
    if (this.engine && this.engine.started) this.engine.shutdown();
  }
}
