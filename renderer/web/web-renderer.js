// Web renderer: converts the runtime's UI tree into native DOM elements.
// It never reads .ui files, never evaluates Wren, and only touches the DOM
// nodes that changed for a targeted update.
//
// Visual language: Material 3 Expressive built on one brand primary colour
// (see theme.js). Every widget below owns its own M3 look and motion, so a .ui
// file never carries CSS: <select> is a real M3 menu, <checkbox> draws its own
// check mark, <tabs> slides its indicator, <sidebar> slides over a scrim.

import { DEFAULT_PRIMARY, applyTheme, deriveTheme } from './theme.js';
import {
  DURATION,
  EASING,
  animate,
  collapse,
  createScrim,
  drawCheck,
  expand,
  fade,
  fadeTextChange,
  finished,
  pop,
  prefersReducedMotion,
  ripple,
  stagger,
  transformIn,
  transformOut,
} from './motion.js';

const DIMENSION_STYLES = {
  width: 'width',
  height: 'height',
  padding: 'padding',
  spacing: 'gap',
  size: 'fontSize',
};

const SVG_NS = 'http://www.w3.org/2000/svg';

function textOf(node) {
  let text = '';
  for (const child of node.children ?? []) {
    if (child.type === 'text') text += child.value;
  }
  return text.trim();
}

function elementChildren(node) {
  return (node.children ?? []).filter((child) => child.type === 'element');
}

function svgIcon(doc, pathData, { viewBox = '0 0 24 24', className = '' } = {}) {
  const svg = doc.createElementNS(SVG_NS, 'svg');
  svg.setAttribute('viewBox', viewBox);
  svg.setAttribute('aria-hidden', 'true');
  svg.setAttribute('focusable', 'false');
  if (className) svg.setAttribute('class', className);
  const path = doc.createElementNS(SVG_NS, 'path');
  path.setAttribute('d', pathData);
  path.setAttribute('fill', 'none');
  path.setAttribute('stroke', 'currentColor');
  path.setAttribute('stroke-width', '2');
  path.setAttribute('stroke-linecap', 'round');
  path.setAttribute('stroke-linejoin', 'round');
  svg.appendChild(path);
  return svg;
}

const ICON = {
  back: 'M15 5l-7 7 7 7',
  chevronDown: 'M6 9l6 6 6-6',
  chevronRight: 'M9 6l6 6-6 6',
  plus: 'M12 5v14M5 12h14',
  check: 'M5 12.5l4.2 4.3L19 7',
};

export class WebRenderer {
  /**
   * @param {object} options
   * @param {HTMLElement} options.container where the app root is mounted
   * @param {Document} [options.document]
   */
  constructor({ container, document: doc = globalThis.document } = {}) {
    if (!container) throw new Error('WebRenderer requires a container element');
    this.container = container;
    this.document = doc;
    this.root = null;
    this.nodeMap = new Map();
    this.listeners = [];
    this.errorPanel = null;
    this.callbacks = null;
    this._alertQueue = [];
    this.activeDialog = null;
    this._originStack = [];
    this._pendingOrigin = null;
    this._transient = new Set();
    this._idNodes = new Map();
    this._openSelect = null;
    this.currentTheme = deriveTheme(DEFAULT_PRIMARY);
    this._bodyListeners = [];
  }

  // --- mounting -----------------------------------------------------------------

  /** Mounts the UI tree into the container. Replaces any previously mounted tree. */
  mount(rootNode, callbacks = {}) {
    if (!rootNode || rootNode.type !== 'element') {
      throw new Error('WebRenderer.mount expects a UI element node');
    }
    this.destroy();
    this.callbacks = callbacks;
    const appTheme = deriveTheme(callbacks.themePrimary || DEFAULT_PRIMARY);
    // The page shell (and anything portaled to <body>: menus, dialogs) uses the
    // app theme; a <window primary="..."> only re-themes its own subtree.
    this.currentTheme = deriveTheme(rootNode.attrs?.primary || callbacks.themePrimary || DEFAULT_PRIMARY);
    applyTheme(this.document.documentElement, appTheme);
    applyTheme(this.container, appTheme);
    if (this.document.body) applyTheme(this.document.body, appTheme);

    let element;
    try {
      element = this._createElement(rootNode, { depth: 0 });
      this.root = element;
      this.container.appendChild(element);
    } catch (err) {
      this.destroy();
      throw err;
    }

    const direction = callbacks.direction ?? 'initial';
    if (direction === 'initial') this._originStack = [];
    // Tab panels are declarative: the selected tab shows its panel, the rest stay
    // collapsed. Applied before paint so no panel flashes open.
    for (const [node, el] of this.nodeMap) {
      if (node.tag === 'tabs') this._applyTabPanels(el, false);
    }
    if (direction === 'forward') {
      const origin = this._pendingOrigin;
      this._pendingOrigin = null;
      this._originStack.push(origin);
      const scrim = createScrim(this.document);
      this._track(scrim);
      this.container.insertBefore(scrim, element);
      const animation = transformIn(element, { origin, scrim });
      finished(animation).then(() => {
        fade(scrim, [Number(scrim.style.opacity || 0.32), 0], DURATION.fast);
        window.setTimeout(() => scrim.remove(), 200);
      });
    } else if (direction === 'initial') {
      fade(element, [0.65, 1], DURATION.standard);
    }
  }

  _track(element) {
    if (!element) return element;
    this._transient.add(element);
    return element;
  }

  _listen(el, type, listener, options) {
    el.addEventListener(type, listener, options);
    this.listeners.push({ el, type, listener, options });
  }

  _listenBody(type, listener, options) {
    this.document.addEventListener(type, listener, options);
    this._bodyListeners.push({ el: this.document, type, listener, options });
  }

  _appendChildren(el, node) {
    for (const child of elementChildren(node)) el.appendChild(this._createElement(child));
    return el;
  }

  _emit(node, type = 'click', event = null) {
    if (this.callbacks?.onEvent) this.callbacks.onEvent(node, type, event);
  }

  /** Makes a non-button element behave like a button (Enter/Space/click). */
  _interactive(el, node, { role = 'button' } = {}) {
    el.setAttribute('role', role);
    el.tabIndex = 0;
    el.classList.add('mb-interactive');
    const activate = (event) => {
      ripple(el, event, { color: 'var(--mb-on-surface)' });
      this._emit(node, 'click', event);
    };
    this._listen(el, 'click', activate);
    this._listen(el, 'keydown', (event) => {
      if (event.key === 'Enter' || event.key === ' ' || event.key === 'Spacebar') {
        event.preventDefault();
        activate(event);
      }
    });
    return el;
  }

  // --- element factory ------------------------------------------------------------

  _createElement(node, context = {}) {
    const doc = this.document;
    let el;

    switch (node.tag) {
      // Layout -------------------------------------------------------------------
      case 'window': {
        el = this._createWindow(node, context);
        break;
      }
      case 'column':
      case 'row':
      case 'scroll':
      case 'frame':
      case 'grid': {
        el = doc.createElement('div');
        el.className = `mb-${node.tag}`;
        this._appendChildren(el, node);
        break;
      }
      case 'card': {
        el = this._createCard(node);
        break;
      }
      case 'embed': {
        el = doc.createElement('div');
        el.className = 'mb-embed';
        this._appendChildren(el, node);
        break;
      }
      case 'divider': {
        el = doc.createElement('div');
        el.className = 'mb-divider';
        el.setAttribute('role', 'separator');
        break;
      }
      case 'space': {
        el = doc.createElement('div');
        el.className = 'mb-space';
        el.setAttribute('aria-hidden', 'true');
        break;
      }

      // Display ------------------------------------------------------------------
      case 'text': {
        el = doc.createElement('span');
        el.className = 'mb-text';
        el.textContent = node.value ?? '';
        break;
      }
      case 'badge': {
        el = doc.createElement('span');
        el.className = 'mb-badge';
        el.textContent = node.value ?? '';
        break;
      }
      case 'image': {
        el = doc.createElement('img');
        el.className = 'mb-image';
        el.draggable = false;
        const src = node.attrs.src;
        el.src = this.callbacks?.resolveAsset ? this.callbacks.resolveAsset(src) : src;
        el.alt = '';
        break;
      }

      // Actions / inputs ---------------------------------------------------------
      case 'button':
      case 'chip': {
        el = doc.createElement('button');
        el.type = 'button';
        if (node.tag === 'button') {
          el.className = `mb-button mb-button-${node.attrs.variant ?? 'filled'}`;
        } else {
          el.className = 'mb-chip';
        }
        const label = doc.createElement('span');
        label.className = 'mb-label';
        label.textContent = node.value ?? '';
        el.appendChild(label);
        if (node.to !== null || node.toggle !== null) el.classList.add('mb-button-navigates');
        this._listen(el, 'click', (event) => {
          ripple(el, event);
          this._emit(node, 'click', event);
        });
        break;
      }
      case 'input': {
        el = doc.createElement('input');
        el.type = 'text';
        el.className = 'mb-input';
        el.value = node.value ?? '';
        if (node.attrs.placeholder !== undefined) el.placeholder = node.attrs.placeholder;
        this._listen(el, 'input', () => {
          if (this.callbacks?.onInput) this.callbacks.onInput(node, el.value);
        });
        if (node.changeHandler !== null) {
          this._listen(el, 'change', () => {
            if (this.callbacks?.onEvent) this.callbacks.onEvent(node, 'change');
          });
        }
        break;
      }
      case 'textarea': {
        el = doc.createElement('textarea');
        el.className = 'mb-textarea';
        el.rows = node.attrs.rows !== undefined ? Number(node.attrs.rows) : 3;
        el.value = node.value ?? '';
        if (node.attrs.placeholder !== undefined) el.placeholder = node.attrs.placeholder;
        this._listen(el, 'input', () => {
          if (this.callbacks?.onInput) this.callbacks.onInput(node, el.value);
        });
        if (node.changeHandler !== null) {
          this._listen(el, 'change', () => {
            if (this.callbacks?.onEvent) this.callbacks.onEvent(node, 'change');
          });
        }
        break;
      }
      case 'checkbox': {
        el = this._createCheckbox(node);
        break;
      }
      case 'switch': {
        el = this._createSwitch(node);
        break;
      }
      case 'radio-group': {
        el = this._createRadioGroup(node);
        break;
      }
      case 'select': {
        el = this._createSelect(node);
        break;
      }
      case 'slider': {
        el = doc.createElement('input');
        el.type = 'range';
        el.className = 'mb-slider';
        el.min = node.attrs.min !== undefined ? node.attrs.min : '0';
        el.max = node.attrs.max !== undefined ? node.attrs.max : '100';
        el.step = node.attrs.step !== undefined ? node.attrs.step : '1';
        el.value = String(node.value ?? 0);
        this._listen(el, 'input', () => {
          if (this.callbacks?.onInput) this.callbacks.onInput(node, Number(el.value));
        });
        if (node.changeHandler !== null) {
          this._listen(el, 'change', () => {
            if (this.callbacks?.onEvent) this.callbacks.onEvent(node, 'change');
          });
        }
        break;
      }
      case 'progress': {
        el = this._createProgress(node);
        break;
      }

      // Expressive widgets -------------------------------------------------------
      case 'list': {
        el = doc.createElement('div');
        el.className = 'mb-list';
        el.setAttribute('role', 'list');
        this._appendChildren(el, node);
        break;
      }
      case 'list-item': {
        el = this._createListItem(node);
        break;
      }
      case 'accordion': {
        el = doc.createElement('div');
        el.className = 'mb-accordion';
        this._appendChildren(el, node);
        break;
      }
      case 'accordion-item': {
        el = this._createAccordionItem(node);
        break;
      }
      case 'sidebar': {
        el = this._createSidebar(node);
        break;
      }
      case 'fab': {
        el = this._createFab(node);
        break;
      }
      case 'fab-action': {
        el = doc.createElement('button');
        el.type = 'button';
        el.className = 'mb-fab-action';
        const label = doc.createElement('span');
        label.className = 'mb-label';
        label.textContent = node.attrs.label ?? '';
        el.appendChild(label);
        break;
      }
      case 'tabs': {
        el = this._createTabs(node);
        break;
      }
      case 'tab':
      case 'option': {
        // Rendered by their parent widget (tabs / select).
        el = doc.createElement('span');
        el.className = `mb-${node.tag}`;
        el.textContent = textOf(node);
        break;
      }
      case 'radio': {
        el = doc.createElement('label');
        el.className = 'mb-radio';
        el.textContent = textOf(node);
        break;
      }
      default:
        throw new Error(`WebRenderer cannot render unknown component <${node.tag}>`);
    }

    el.setAttribute('data-mb-component', node.tag);
    if (node.uid) el.setAttribute('data-mb-uid', node.uid);
    if (node.id !== null && node.id !== undefined) {
      el.setAttribute('data-mb-id', node.id);
      this._idNodes.set(node.id, node);
    }

    // Layout attributes only: width, height, padding, spacing, size.
    // A sidebar's width belongs to its panel, not to the full-screen scrim box.
    for (const [attr, cssProperty] of Object.entries(DIMENSION_STYLES)) {
      if (node.tag === 'sidebar') break;
      const value = node.attrs?.[attr];
      if (value !== undefined) el.style[cssProperty] = `${value}px`;
    }
    if (node.tag === 'grid' && node.attrs.columns !== undefined) {
      el.style.gridTemplateColumns = `repeat(${Number(node.attrs.columns)}, minmax(0, 1fr))`;
    }
    if (node.tag === 'divider' && node.attrs.height !== undefined) {
      el.style.height = `${node.attrs.height}px`;
    }

    if (node.visible === false && !['accordion-item', 'sidebar', 'fab'].includes(node.tag)) {
      el.hidden = true;
    }

    this.nodeMap.set(node, el);
    return el;
  }

  // --- window ---------------------------------------------------------------------

  _shouldShowBack(node) {
    const mode = node.attrs?.back ?? 'auto';
    if (mode === 'true') return true;
    if (mode === 'false') return false;
    return Boolean(this.callbacks?.canBack);
  }

  _createWindow(node, context = {}) {
    const doc = this.document;
    const depth = context.depth ?? 0;
    const el = doc.createElement('div');
    el.className = 'mb-window';
    el.setAttribute('role', 'application');
    if (depth > 0) el.classList.add('mb-window-embedded');

    if (node.attrs.primary) applyTheme(el, deriveTheme(node.attrs.primary));

    const bar = doc.createElement('div');
    bar.className = 'mb-window-bar';
    const showBack = depth === 0 && this._shouldShowBack(node);
    if (showBack) {
      const back = doc.createElement('button');
      back.type = 'button';
      back.className = 'mb-window-back';
      back.setAttribute('aria-label', 'Back');
      back.setAttribute('data-mb-back', '');
      back.appendChild(svgIcon(doc, ICON.back, { className: 'mb-icon' }));
      this._listen(back, 'click', (event) => {
        ripple(back, event);
        if (this.callbacks?.onBack) this.callbacks.onBack();
      });
      bar.appendChild(back);
    }
    if (node.attrs.title !== undefined) {
      const title = doc.createElement('span');
      title.className = 'mb-window-title';
      title.textContent = node.attrs.title;
      bar.appendChild(title);
    }
    if (bar.childNodes.length > 0) el.appendChild(bar);

    const content = doc.createElement('div');
    content.className = 'mb-window-content';
    el.appendChild(content);

    const overlays = doc.createElement('div');
    overlays.className = 'mb-window-overlays';
    el.appendChild(overlays);

    const fabLayer = doc.createElement('div');
    fabLayer.className = 'mb-fab-layer';
    el.appendChild(fabLayer);

    for (const child of elementChildren(node)) {
      if (child.tag === 'sidebar') overlays.appendChild(this._createElement(child, { depth: depth + 1 }));
      else if (child.tag === 'fab') fabLayer.appendChild(this._createElement(child, { depth: depth + 1 }));
      else content.appendChild(this._createElement(child, { depth: depth + 1 }));
    }
    return el;
  }

  // --- containers ------------------------------------------------------------------

  _createCard(node) {
    const doc = this.document;
    const el = doc.createElement('div');
    el.className = 'mb-card';
    const children = elementChildren(node);
    const mediaIndex = children.findIndex((child) => child.tag === 'image');
    if (mediaIndex === -1) {
      this._appendChildren(el, node);
      return el;
    }
    // Photo card: the image bleeds to the card edges, everything else keeps
    // the normal padding inside a body block.
    el.classList.add('mb-card-media');
    const media = doc.createElement('div');
    media.className = 'mb-card-media-frame';
    const body = doc.createElement('div');
    body.className = 'mb-card-body';
    for (const child of children) {
      if (child.tag === 'image' && media.childNodes.length === 0) {
        const image = this._createElement(child);
        image.classList.add('mb-card-image');
        media.appendChild(image);
      } else {
        body.appendChild(this._createElement(child));
      }
    }
    el.appendChild(media);
    if (body.childNodes.length > 0) el.appendChild(body);
    return el;
  }

  // --- text-like value elements ----------------------------------------------------

  _labelOf(el) {
    return el.querySelector('.mb-label') ?? el;
  }

  _setLabelText(el, value) {
    const label = this._labelOf(el);
    const value_ = String(value ?? '');
    if (label.textContent === value_) return;
    fadeTextChange(label, () => { label.textContent = value_; });
  }

  // --- inputs & controls ------------------------------------------------------------

  _createCheckbox(node) {
    const doc = this.document;
    const el = doc.createElement('label');
    el.className = 'mb-checkbox';

    const input = doc.createElement('input');
    input.type = 'checkbox';
    input.className = 'mb-checkbox-input';
    input.checked = node.value === true;
    el.appendChild(input);

    const box = doc.createElement('span');
    box.className = 'mb-checkbox-box';
    box.setAttribute('aria-hidden', 'true');
    const mark = doc.createElementNS(SVG_NS, 'svg');
    mark.setAttribute('viewBox', '0 0 24 24');
    mark.setAttribute('class', 'mb-checkbox-mark');
    mark.setAttribute('aria-hidden', 'true');
    const path = doc.createElementNS(SVG_NS, 'path');
    path.setAttribute('d', ICON.check);
    path.setAttribute('fill', 'none');
    path.setAttribute('stroke', 'currentColor');
    path.setAttribute('stroke-width', '2.6');
    path.setAttribute('stroke-linecap', 'round');
    path.setAttribute('stroke-linejoin', 'round');
    mark.appendChild(path);
    box.appendChild(mark);
    el.appendChild(box);
    el._mbCheckPath = path;
    el._mbInput = input;

    const labelText = textOf(node);
    if (labelText.length > 0) {
      const span = doc.createElement('span');
      span.className = 'mb-label';
      span.textContent = labelText;
      el.appendChild(span);
    }
    if (node.value === true) {
      el.classList.add('mb-checkbox-on');
      path.style.strokeDashoffset = '0';
    }

    this._listen(input, 'change', (event) => {
      el.classList.toggle('mb-checkbox-on', input.checked);
      this._animateCheck(el, input.checked);
      if (this.callbacks?.onChange) this.callbacks.onChange(node, input.checked, event);
    });
    return el;
  }

  _animateCheck(el, checked) {
    const box = el.querySelector('.mb-checkbox-box');
    if (checked) {
      pop(box, { from: 0.82 });
      drawCheck(el._mbCheckPath);
      ripple(box, null, { color: 'var(--mb-primary)' });
    } else {
      animate(box, [{ transform: 'scale(1)' }, { transform: 'scale(0.88)' }, { transform: 'scale(1)' }], {
        duration: DURATION.fast + 40,
        easing: EASING.spring,
      });
    }
  }

  _createSwitch(node) {
    const doc = this.document;
    const el = doc.createElement('label');
    el.className = 'mb-switch';
    const input = doc.createElement('input');
    input.type = 'checkbox';
    input.className = 'mb-switch-input';
    input.checked = node.value === true;
    el.appendChild(input);
    const track = doc.createElement('span');
    track.className = 'mb-switch-track';
    track.setAttribute('aria-hidden', 'true');
    const handle = doc.createElement('span');
    handle.className = 'mb-switch-handle';
    track.appendChild(handle);
    el.appendChild(track);
    el._mbInput = input;
    el._mbHandle = handle;
    if (input.checked) el.classList.add('mb-switch-on');

    const labelText = textOf(node);
    if (labelText.length > 0) {
      const span = doc.createElement('span');
      span.className = 'mb-label';
      span.textContent = labelText;
      el.appendChild(span);
    }
    this._listen(input, 'change', (event) => {
      el.classList.toggle('mb-switch-on', input.checked);
      pop(handle, { from: 0.86, duration: DURATION.fast });
      if (this.callbacks?.onChange) this.callbacks.onChange(node, input.checked, event);
    });
    return el;
  }

  _createRadioGroup(node) {
    const doc = this.document;
    const el = doc.createElement('div');
    el.className = 'mb-radio-group';
    el.setAttribute('role', 'radiogroup');
    const name = `mb-radio-${node.uid ?? Math.random().toString(36).slice(2)}`;
    el._mbRadios = [];
    for (const child of elementChildren(node)) {
      if (child.tag !== 'radio') continue;
      const label = doc.createElement('label');
      label.className = 'mb-radio';
      label.setAttribute('data-mb-component', 'radio');
      label.setAttribute('data-mb-value', child.attrs.value);
      const input = doc.createElement('input');
      input.type = 'radio';
      input.className = 'mb-radio-input';
      input.name = name;
      input.value = child.attrs.value;
      const checked = String(node.value) === String(child.attrs.value);
      input.checked = checked;
      label.classList.toggle('mb-radio-on', checked);
      label.appendChild(input);
      const circle = doc.createElement('span');
      circle.className = 'mb-radio-circle';
      circle.setAttribute('aria-hidden', 'true');
      const dot = doc.createElement('span');
      dot.className = 'mb-radio-dot';
      circle.appendChild(dot);
      label.appendChild(circle);
      const text = textOf(child);
      const span = doc.createElement('span');
      span.className = 'mb-label';
      span.textContent = text.length > 0 ? text : child.attrs.value;
      label.appendChild(span);
      label._mbDot = dot;
      this._listen(input, 'change', (event) => {
        if (!input.checked) return;
        for (const other of el._mbRadios) other.label.classList.toggle('mb-radio-on', other.input.checked);
        pop(dot, { from: 0.3, duration: DURATION.fast });
        if (this.callbacks?.onChange) this.callbacks.onChange(node, input.value, event);
      });
      el._mbRadios.push({ label, input, value: child.attrs.value });
      el.appendChild(label);
    }
    return el;
  }

  _createSelect(node) {
    const doc = this.document;
    const el = doc.createElement('div');
    el.className = 'mb-select';
    el.setAttribute('role', 'combobox');
    el.setAttribute('aria-haspopup', 'listbox');
    el.setAttribute('aria-expanded', 'false');
    el.tabIndex = 0;
    el._mbOptions = elementChildren(node)
      .filter((child) => child.tag === 'option')
      .map((child) => ({ value: child.attrs.value, label: textOf(child), node: child }));
    el._mbValue = node.value ?? '';

    const value = doc.createElement('span');
    value.className = 'mb-select-value';
    value.textContent = this._optionLabel(el, node.value ?? '');
    el.appendChild(value);
    const chevron = svgIcon(doc, ICON.chevronDown, { className: 'mb-icon mb-select-chevron' });
    el.appendChild(chevron);
    el._mbValueEl = value;

    this._listen(el, 'click', (event) => {
      ripple(el, event, { color: 'var(--mb-on-surface)' });
      this._toggleSelectMenu(node, el);
    });
    this._listen(el, 'keydown', (event) => {
      if (this._openSelect && this._openSelect.trigger === el) {
        this._handleSelectKey(event, node, el);
        return;
      }
      if (['Enter', ' ', 'Spacebar', 'ArrowDown', 'ArrowUp'].includes(event.key)) {
        event.preventDefault();
        this._openSelectMenu(node, el);
        if (event.key === 'ArrowUp') this._moveSelectActive(el, -1);
      }
    });
    return el;
  }

  _optionLabel(trigger, value) {
    const option = (trigger._mbOptions ?? []).find((entry) => String(entry.value) === String(value));
    return option ? option.label : String(value ?? '');
  }

  _setSelectValue(node, el, value) {
    const next = String(value ?? '');
    if (String(el._mbValue) === next && el._mbValueEl.textContent === this._optionLabel(el, next)) return;
    el._mbValue = next;
    fadeTextChange(el._mbValueEl, () => { el._mbValueEl.textContent = this._optionLabel(el, next); });
    if (this._openSelect && this._openSelect.trigger === el) this._highlightSelect(el);
  }

  _toggleSelectMenu(node, el) {
    if (this._openSelect && this._openSelect.trigger === el) this._closeSelectMenu();
    else this._openSelectMenu(node, el);
  }

  _openSelectMenu(node, el) {
    if (this._openSelect) this._closeSelectMenu();
    const doc = this.document;
    const menu = doc.createElement('div');
    menu.className = 'mb-menu';
    menu.setAttribute('role', 'listbox');
    applyTheme(menu, this.currentTheme);
    const items = [];
    (el._mbOptions ?? []).forEach((option, index) => {
      const item = doc.createElement('div');
      item.className = 'mb-menu-item';
      item.setAttribute('role', 'option');
      item.setAttribute('data-mb-component', 'option');
      item.setAttribute('data-mb-value', option.value);
      item.setAttribute('id', `${node.uid ?? 'select'}-option-${index}`);
      item.tabIndex = -1;
      item.textContent = option.label;
      item._mbActive = false;
      this._listen(item, 'click', () => this._chooseSelectOption(node, el, option.value));
      this._listen(item, 'mousemove', () => this._setSelectActive(el, index, false));
      items.push(item);
      menu.appendChild(item);
    });
    const rect = el.getBoundingClientRect();
    const estimated = Math.min(items.length * 44 + 12, 320);
    const below = rect.bottom + estimated + 12 <= (globalThis.innerHeight ?? 768);
    menu.style.minWidth = `${Math.max(rect.width, 180)}px`;
    if (below) menu.style.top = `${rect.bottom + 6}px`;
    else menu.style.top = `${Math.max(8, rect.top - 6 - Math.min(items.length * 44 + 12, 320))}px`;
    menu.style.left = `${Math.min(rect.left, (globalThis.innerWidth ?? 1024) - Math.max(rect.width, 180) - 12)}px`;

    this._track(menu);
    doc.body.appendChild(menu);
    const animation = animate(menu, [
      { opacity: 0, transform: 'scale(0.92) translateY(-6px)' },
      { opacity: 1, transform: 'none' },
    ], { duration: DURATION.menu, easing: EASING.emphasizedIn });
    if (!animation) menu.style.opacity = '1';

    this._openSelect = { trigger: el, node, menu, items, active: -1 };
    el.setAttribute('aria-expanded', 'true');
    el.classList.add('mb-select-open');
    this._highlightSelect(el);
    const selectedIndex = (el._mbOptions ?? []).findIndex((option) => String(option.value) === String(el._mbValue));
    this._setSelectActive(el, selectedIndex >= 0 ? selectedIndex : 0, true);

    const onPointerDown = (event) => {
      if (menu.contains(event.target) || el.contains(event.target)) return;
      this._closeSelectMenu();
    };
    const onKey = (event) => {
      if (event.key === 'Escape') {
        event.preventDefault();
        event.stopPropagation();
        this._closeSelectMenu();
        el.focus();
      }
    };
    this._listenBody('pointerdown', onPointerDown, true);
    this._listenBody('keydown', onKey, true);
    this._selectDocListeners = true;
  }

  _highlightSelect(trigger) {
    const open = this._openSelect;
    if (!open || open.trigger !== trigger) return;
    open.items.forEach((item, index) => {
      item.setAttribute('aria-selected', item.getAttribute('data-mb-value') === String(trigger._mbValue) ? 'true' : 'false');
      item.classList.toggle('mb-menu-item-selected', item.getAttribute('data-mb-value') === String(trigger._mbValue));
      void index;
    });
  }

  _setSelectActive(trigger, index, scroll) {
    const open = this._openSelect;
    if (!open || open.trigger !== trigger) return;
    const clamped = Math.max(0, Math.min(open.items.length - 1, index));
    open.active = clamped;
    open.items.forEach((item, i) => {
      item.classList.toggle('mb-menu-item-active', i === clamped);
    });
    trigger.setAttribute('aria-activedescendant', open.items[clamped]?.id ?? '');
    if (scroll) open.items[clamped]?.scrollIntoView({ block: 'nearest' });
  }

  _moveSelectActive(trigger, delta) {
    const open = this._openSelect;
    if (!open || open.trigger !== trigger) return;
    this._setSelectActive(trigger, open.active + delta, true);
  }

  _handleSelectKey(event, node, el) {
    const open = this._openSelect;
    if (!open) return;
    switch (event.key) {
      case 'ArrowDown':
        event.preventDefault();
        this._moveSelectActive(el, 1);
        break;
      case 'ArrowUp':
        event.preventDefault();
        this._moveSelectActive(el, -1);
        break;
      case 'Home':
        event.preventDefault();
        this._setSelectActive(el, 0, true);
        break;
      case 'End':
        event.preventDefault();
        this._setSelectActive(el, open.items.length - 1, true);
        break;
      case 'Enter':
      case ' ':
      case 'Spacebar': {
        event.preventDefault();
        const item = open.items[open.active];
        if (item) this._chooseSelectOption(node, el, item.getAttribute('data-mb-value'));
        break;
      }
      case 'Tab':
        this._closeSelectMenu();
        break;
      default:
        break;
    }
  }

  _chooseSelectOption(node, el, value) {
    this._closeSelectMenu();
    el.focus();
    const next = String(value);
    this._setSelectValue(node, el, next);
    if (this.callbacks?.onChange) this.callbacks.onChange(node, next);
  }

  _closeSelectMenu() {
    const open = this._openSelect;
    if (!open) return;
    this._openSelect = null;
    open.trigger.setAttribute('aria-expanded', 'false');
    open.trigger.removeAttribute('aria-activedescendant');
    open.trigger.classList.remove('mb-select-open');
    if (this._selectDocListeners) {
      for (const { el, type, listener, options } of this._bodyListeners) {
        el.removeEventListener(type, listener, options);
      }
      this._bodyListeners = [];
      this._selectDocListeners = false;
    }
    const menu = open.menu;
    const animation = animate(menu, [
      { opacity: 1, transform: 'none' },
      { opacity: 0, transform: 'scale(0.94)' },
    ], { duration: DURATION.fast, easing: EASING.emphasizedOut });
    finished(animation).then(() => {
      menu.remove();
      this._transient.delete(menu);
    });
  }

  _createProgress(node) {
    const doc = this.document;
    const el = doc.createElement('div');
    el.className = 'mb-progress';
    el.setAttribute('role', 'progressbar');
    el.setAttribute('aria-valuemin', '0');
    el.setAttribute('aria-valuemax', String(node.attrs.max !== undefined ? Number(node.attrs.max) : 100));
    if (node.attrs.indeterminate === 'true') {
      el.classList.add('mb-progress-indeterminate');
      const spinner = doc.createElement('span');
      spinner.className = 'mb-progress-spinner';
      el.appendChild(spinner);
    } else {
      const track = doc.createElement('div');
      track.className = 'mb-progress-track';
      const bar = doc.createElement('div');
      bar.className = 'mb-progress-bar';
      track.appendChild(bar);
      el.appendChild(track);
      el.setAttribute('aria-valuenow', String(node.value ?? 0));
      bar.style.width = `${this._progressPercent(node)}%`;
    }
    return el;
  }

  _progressPercent(node) {
    const max = node.attrs?.max !== undefined ? Number(node.attrs.max) : 100;
    const value = typeof node.value === 'number' ? node.value : Number(node.value ?? 0);
    if (!Number.isFinite(max) || max <= 0 || !Number.isFinite(value)) return 0;
    return Math.max(0, Math.min(100, (value / max) * 100));
  }

  // --- expressive widgets -------------------------------------------------------------

  _createListItem(node) {
    const doc = this.document;
    const el = doc.createElement('div');
    el.className = 'mb-list-item';
    const interactive = node.handler !== null || node.to !== null || node.toggle !== null;
    if (interactive) el.classList.add('mb-list-item-interactive');
    const label = doc.createElement('span');
    label.className = 'mb-label mb-list-item-label';
    label.textContent = node.value ?? '';
    el.appendChild(label);
    const trailing = doc.createElement('span');
    trailing.className = 'mb-list-item-trailing';
    for (const child of elementChildren(node)) trailing.appendChild(this._createElement(child));
    if (trailing.childNodes.length > 0) {
      el.appendChild(trailing);
      el.classList.add('mb-list-item-rich');
    } else {
      el.appendChild(svgIcon(doc, ICON.chevronRight, { className: 'mb-icon mb-list-item-chevron' }));
    }
    if (interactive) this._interactive(el, node, { role: 'button' });
    return el;
  }

  _createAccordionItem(node) {
    const doc = this.document;
    const el = doc.createElement('div');
    el.className = 'mb-accordion-item';
    const open = node.visible !== false;
    el.dataset.open = String(open);
    if (!open) el.classList.add('mb-collapsed');

    const header = doc.createElement('button');
    header.type = 'button';
    header.className = 'mb-accordion-header';
    header.setAttribute('aria-expanded', String(open));
    const title = doc.createElement('span');
    title.className = 'mb-accordion-title';
    title.textContent = node.attrs.title ?? '';
    header.appendChild(title);
    const chevron = svgIcon(doc, ICON.chevronDown, { className: 'mb-icon mb-accordion-chevron' });
    header.appendChild(chevron);

    const body = doc.createElement('div');
    body.className = 'mb-accordion-body';
    body.setAttribute('role', 'region');
    if (!open) body.hidden = true;
    const content = doc.createElement('div');
    content.className = 'mb-accordion-content';
    for (const child of elementChildren(node)) content.appendChild(this._createElement(child));
    body.appendChild(content);
    el._mbBody = body;
    el._mbContent = content;
    el._mbHeader = header;

    this._listen(header, 'click', (event) => {
      ripple(header, event, { color: 'var(--mb-on-surface)' });
      const next = el.dataset.open !== 'true';
      // A bound accordion is driven by the state subscription so that every
      // bound element agrees; an unbound one animates right here.
      if (node.bind !== null) {
        if (this.callbacks?.onChange) this.callbacks.onChange(node, next, event);
        return;
      }
      this._applyCollapsible(node, el, next);
      if (this.callbacks?.onChange) this.callbacks.onChange(node, next, event);
    });

    el.appendChild(header);
    el.appendChild(body);
    return el;
  }

  _createSidebar(node) {
    const doc = this.document;
    const el = doc.createElement('div');
    el.className = 'mb-sidebar';
    const open = node.visible === true;
    el.dataset.open = String(open);
    if (open) el.classList.add('mb-sidebar-open');

    const scrim = doc.createElement('div');
    scrim.className = 'mb-sidebar-scrim';
    scrim.setAttribute('aria-hidden', 'true');
    el.appendChild(scrim);

    const panel = doc.createElement('aside');
    panel.className = 'mb-sidebar-panel';
    panel.setAttribute('role', 'dialog');
    panel.setAttribute('aria-modal', 'true');
    panel.tabIndex = -1;
    if (node.attrs.width !== undefined) panel.style.width = `${node.attrs.width}px`;
    const content = doc.createElement('div');
    content.className = 'mb-sidebar-content';
    for (const child of elementChildren(node)) content.appendChild(this._createElement(child));
    panel.appendChild(content);
    el.appendChild(panel);
    el._mbPanel = panel;
    el._mbScrim = scrim;

    const requestClose = (event) => {
      if (el.dataset.open !== 'true') return;
      if (node.bind !== null) {
        if (this.callbacks?.onChange) this.callbacks.onChange(node, false, event);
      } else {
        this._applyCollapsible(node, el, false);
        if (this.callbacks?.onChange) this.callbacks.onChange(node, false, event);
      }
    };
    this._listen(scrim, 'click', requestClose);
    this._listen(panel, 'keydown', (event) => {
      if (event.key === 'Escape') {
        event.stopPropagation();
        requestClose(event);
      }
    });
    panel.setAttribute('aria-hidden', String(!open));
    panel.inert = !open;
    if (open) {
      window.requestAnimationFrame(() => {
        try { panel.focus({ preventScroll: true }); } catch { /* ignore */ }
      });
    }
    return el;
  }

  _createFab(node) {
    const doc = this.document;
    const host = doc.createElement('div');
    host.className = 'mb-fab-host';
    const actions = elementChildren(node).filter((child) => child.tag === 'fab-action');
    const labelText = textOf(node);

    if (actions.length > 0) {
      const actionList = doc.createElement('div');
      actionList.className = 'mb-fab-actions';
      actionList.hidden = true;
      for (const action of actions) {
        const button = doc.createElement('button');
        button.type = 'button';
        button.className = 'mb-fab-action';
        button.setAttribute('data-mb-component', 'fab-action');
        if (action.uid) button.setAttribute('data-mb-uid', action.uid);
        if (action.id) button.setAttribute('data-mb-id', action.id);
        const label = doc.createElement('span');
        label.className = 'mb-label';
        label.textContent = action.attrs.label ?? '';
        button.appendChild(label);
        this._listen(button, 'click', (event) => {
          ripple(button, event, { color: 'var(--mb-on-surface)' });
          this._setFabOpen(host, false);
          this._emit(action, 'click', event);
        });
        actionList.appendChild(button);
        this.nodeMap.set(action, button);
      }
      host.appendChild(actionList);
      host._mbActions = actionList;
    }

    const main = doc.createElement('button');
    main.type = 'button';
    main.className = 'mb-fab';
    if (labelText.length > 0) {
      main.classList.add('mb-fab-extended');
      const label = doc.createElement('span');
      label.className = 'mb-label';
      label.textContent = labelText;
      main.appendChild(label);
    } else {
      main.appendChild(svgIcon(doc, actions.length > 0 ? ICON.plus : ICON.plus, { className: 'mb-icon' }));
    }
    host._mbMain = main;
    this._listen(main, 'click', (event) => {
      ripple(main, event);
      if (actions.length > 0) {
        this._setFabOpen(host, host.dataset.open !== 'true');
        return;
      }
      this._emit(node, 'click', event);
    });
    host.appendChild(main);
    host.dataset.open = 'false';
    this._listen(host.ownerDocument, 'keydown', (event) => {
      if (event.key === 'Escape' && host.dataset.open === 'true') this._setFabOpen(host, false);
    });
    this.nodeMap.set(node, host);
    this.nodeMap.set(node, main);
    return host;
  }

  _setFabOpen(host, open) {
    if (!host || host.dataset.open === String(open)) return;
    host.dataset.open = String(open);
    host.classList.toggle('mb-fab-open', open);
    const actions = host._mbActions;
    if (!actions) return;
    if (open) {
      actions.hidden = false;
      stagger(actions.querySelectorAll('.mb-fab-action'), () => {});
    } else {
      const animation = animate(actions, [{ opacity: 1, transform: 'none' }, { opacity: 0, transform: 'translateY(8px)' }], {
        duration: DURATION.fast,
        easing: EASING.standard,
      });
      finished(animation).then(() => {
        if (host.dataset.open !== 'true') actions.hidden = true;
      });
      if (!animation) actions.hidden = true;
    }
  }

  _createTabs(node) {
    const doc = this.document;
    const el = doc.createElement('div');
    el.className = 'mb-tabs';
    el.setAttribute('role', 'tablist');
    const indicator = doc.createElement('span');
    indicator.className = 'mb-tab-indicator';
    indicator.setAttribute('aria-hidden', 'true');
    el._mbTabs = [];
    for (const child of elementChildren(node)) {
      if (child.tag !== 'tab') continue;
      const button = doc.createElement('button');
      button.type = 'button';
      button.className = 'mb-tab';
      button.setAttribute('role', 'tab');
      button.setAttribute('data-mb-component', 'tab');
      if (child.uid) button.setAttribute('data-mb-uid', child.uid);
      button.setAttribute('data-mb-value', child.attrs.value);
      button.textContent = textOf(child);
      this.nodeMap.set(child, button);
      el._mbTabs.push({ node: child, el: button, value: child.attrs.value, panel: child.attrs.panel ?? null });
      this._listen(button, 'click', (event) => {
        ripple(button, event, { color: 'var(--mb-primary)' });
        this._selectTab(node, el, child.attrs.value, { notify: true });
      });
      this._listen(button, 'keydown', (event) => {
        const index = el._mbTabs.findIndex((entry) => entry.el === button);
        let next = -1;
        if (event.key === 'ArrowRight') next = (index + 1) % el._mbTabs.length;
        else if (event.key === 'ArrowLeft') next = (index - 1 + el._mbTabs.length) % el._mbTabs.length;
        else if (event.key === 'Home') next = 0;
        else if (event.key === 'End') next = el._mbTabs.length - 1;
        if (next === -1) return;
        event.preventDefault();
        const target = el._mbTabs[next];
        this._selectTab(node, el, target.value, { notify: true });
        target.el.focus();
      });
      el.appendChild(button);
    }
    el.appendChild(indicator);
    el._mbIndicator = indicator;
    el._mbNode = node;
    this._applyTabSelection(node, el, node.value ?? '');
    window.requestAnimationFrame(() => this._positionTabIndicator(el, false));
    return el;
  }

  _applyTabSelection(node, el, value) {
    const target = String(value ?? '');
    let active = null;
    for (const entry of el._mbTabs ?? []) {
      const selected = String(entry.value) === target;
      entry.el.setAttribute('aria-selected', String(selected));
      entry.el.classList.toggle('mb-tab-active', selected);
      entry.el.tabIndex = selected ? 0 : -1;
      if (selected) active = entry;
    }
    if (!active && el._mbTabs?.length) {
      active = el._mbTabs[0];
      active.el.setAttribute('aria-selected', 'true');
      active.el.classList.add('mb-tab-active');
      active.el.tabIndex = 0;
    }
    el._mbActive = active;
    void node;
  }

  _selectTab(node, el, value, { notify = false } = {}) {
    if (String(el._mbActive?.value ?? '') === String(value)) return;
    this._applyTabSelection(node, el, value);
    this._positionTabIndicator(el, true);
    this._applyTabPanels(el, true);
    if (notify && this.callbacks?.onChange) this.callbacks.onChange(node, String(value));
  }

  /** Shows the selected tab's panel and collapses the others (`<tab panel="id">`). */
  _applyTabPanels(el, animateIt) {
    const active = el._mbActive;
    for (const entry of el._mbTabs ?? []) {
      if (!entry.panel) continue;
      const panelNode = this._idNodes.get(entry.panel);
      const panelEl = panelNode ? this.nodeMap.get(panelNode) : null;
      if (!panelEl) continue;
      const visible = entry === active;
      if (visible) {
        if (panelEl.hidden) {
          panelEl.hidden = false;
          if (animateIt) expand(panelEl);
        }
      } else if (!panelEl.hidden) {
        if (animateIt) collapse(panelEl);
        else panelEl.hidden = true;
      }
    }
  }

  _positionTabIndicator(el, animateIt = true) {
    const indicator = el._mbIndicator;
    const active = el._mbActive?.el;
    if (!indicator || !active) return;
    const left = active.offsetLeft;
    const width = active.offsetWidth;
    if (!animateIt || prefersReducedMotion()) {
      indicator.style.width = `${width}px`;
      indicator.style.transform = `translateX(${left}px)`;
      return;
    }
    animate(indicator, [
      { width: `${indicator.offsetWidth}px`, transform: indicator.style.transform || 'translateX(0)' },
      { width: `${width}px`, transform: `translateX(${left}px)` },
    ], { duration: DURATION.standard, easing: EASING.emphasizedIn });
    indicator.style.width = `${width}px`;
    indicator.style.transform = `translateX(${left}px)`;
  }

  // --- container transform hooks -------------------------------------------------------

  /** Records where the user pressed, so the next screen can grow from there. */
  captureOrigin(node) {
    const el = this.nodeMap.get(node);
    if (!el || typeof el.getBoundingClientRect !== 'function') return;
    const rect = el.getBoundingClientRect();
    if (rect.width === 0 && rect.height === 0) return;
    let radius = 16;
    try {
      const computed = globalThis.getComputedStyle ? globalThis.getComputedStyle(el) : null;
      const parsed = computed ? Number.parseFloat(computed.borderTopLeftRadius) : Number.NaN;
      if (Number.isFinite(parsed)) radius = parsed;
    } catch { /* keep default radius */ }
    this._pendingOrigin = {
      rect: { x: rect.x, y: rect.y, width: rect.width, height: rect.height },
      radius,
    };
  }

  clearOrigin() {
    this._pendingOrigin = null;
  }

  /** Plays the closing half of the container transform for UI.back / header back. */
  async leaveScreen(direction = 'back') {
    if (!this.root) return;
    if (direction !== 'back') return;
    const origin = this._originStack.pop() ?? null;
    await transformOut(this.root, { origin });
  }

  // --- value updates ----------------------------------------------------------------

  _applyValue(node, el, rawValue) {
    switch (node.tag) {
      case 'checkbox': {
        const input = el._mbInput ?? el.querySelector('input');
        if (!input) break;
        const checked = Boolean(rawValue);
        if (input.checked !== checked) {
          input.checked = checked;
          el.classList.toggle('mb-checkbox-on', checked);
          this._animateCheck(el, checked);
        }
        break;
      }
      case 'switch': {
        const input = el._mbInput ?? el.querySelector('input');
        if (!input) break;
        const checked = Boolean(rawValue);
        if (input.checked !== checked) {
          input.checked = checked;
          el.classList.toggle('mb-switch-on', checked);
          pop(el._mbHandle, { from: 0.86, duration: DURATION.fast });
        }
        break;
      }
      case 'slider': {
        const value = String(rawValue ?? 0);
        if (el.value !== value) el.value = value;
        break;
      }
      case 'progress': {
        el.setAttribute('aria-valuenow', String(rawValue ?? 0));
        const bar = el.querySelector('.mb-progress-bar');
        if (bar) bar.style.width = `${this._progressPercent(node)}%`;
        break;
      }
      case 'radio-group': {
        const target = String(rawValue ?? '');
        for (const { label, input, value } of el._mbRadios ?? []) {
          const checked = String(value) === target;
          if (input.checked !== checked) {
            input.checked = checked;
            if (checked) pop(label._mbDot, { from: 0.3, duration: DURATION.fast });
          }
          label.classList.toggle('mb-radio-on', checked);
        }
        break;
      }
      case 'select': {
        this._setSelectValue(node, el, rawValue);
        break;
      }
      case 'tabs': {
        this._selectTab(node, el, rawValue, { notify: false });
        break;
      }
      case 'accordion-item':
      case 'sidebar': {
        this._applyCollapsible(node, el, Boolean(rawValue));
        break;
      }
      case 'input':
      case 'textarea': {
        const value = String(rawValue ?? '');
        if (el.value !== value) el.value = value;
        break;
      }
      case 'fab':
        break;
      case 'list-item': {
        this._setLabelText(el, rawValue);
        break;
      }
      default: {
        if (el.classList.contains('mb-button') || el.classList.contains('mb-chip')
          || el.classList.contains('mb-text') || el.classList.contains('mb-badge')) {
          this._setLabelText(el, rawValue);
        } else {
          const value = String(rawValue ?? '');
          fadeTextChange(el, () => { el.textContent = value; });
        }
      }
    }
  }

  /** Opens/closes an accordion item or sidebar exactly once per state. */
  _applyCollapsible(node, el, open) {
    if (!el) return;
    if (el.dataset.open === String(open)) return;
    el.dataset.open = String(open);
    if (node.tag === 'accordion-item') {
      el.classList.toggle('mb-collapsed', !open);
      el._mbHeader?.setAttribute('aria-expanded', String(open));
      if (open) expand(el._mbBody, { content: el._mbContent });
      else collapse(el._mbBody, { content: el._mbContent });
      return;
    }
    // Sidebar: CSS transitions carry the slide and the scrim; the class is the
    // single source of the visual state.
    el.classList.toggle('mb-sidebar-open', open);
    const panel = el._mbPanel;
    if (panel) {
      panel.setAttribute('aria-hidden', String(!open));
      panel.inert = !open;
    }
    if (open) {
      try { panel?.focus({ preventScroll: true }); } catch { /* ignore */ }
    }
  }

  /** Applies a targeted patch to one element's DOM node. */
  updateElement(node, patch) {
    const el = this.nodeMap.get(node);
    if (!el) throw new Error(`WebRenderer has no DOM node for element ${node.uid}`);
    const hasValue = Object.prototype.hasOwnProperty.call(patch, 'value');
    const hasVisible = Object.prototype.hasOwnProperty.call(patch, 'visible');
    if (node.tag === 'accordion-item' || node.tag === 'sidebar') {
      if (hasVisible) this._applyCollapsible(node, el, Boolean(patch.visible));
      else if (hasValue) this._applyCollapsible(node, el, Boolean(patch.value));
      return;
    }
    if (hasValue) this._applyValue(node, el, patch.value);
    if (hasVisible) this._toggleVisible(el, patch.visible);
    if (Object.prototype.hasOwnProperty.call(patch, 'attrs')) {
      // Deliberately unsupported: attribute changes are not part of the runtime.
      throw new Error('WebRenderer.updateElement does not support attribute patches');
    }
  }

  _toggleVisible(el, visible) {
    if (visible) {
      el.hidden = false;
      expand(el);
      return;
    }
    collapse(el);
  }

  // --- dialogs and errors ---------------------------------------------------------------

  /** In-app modal dialog for UI.alert(message). No browser window.alert() is used. */
  showAlert(message) {
    this._alertQueue.push(String(message));
    if (!this.activeDialog) this._showNextDialog();
  }

  _showNextDialog() {
    if (this._alertQueue.length === 0) {
      this.activeDialog = null;
      return;
    }
    const doc = this.document;
    const host = doc.body ?? this.container;
    const message = this._alertQueue.shift();

    const backdrop = doc.createElement('div');
    backdrop.className = 'mb-dialog-backdrop';
    applyTheme(backdrop, this.currentTheme);
    const dialog = doc.createElement('div');
    dialog.className = 'mb-dialog';
    dialog.setAttribute('role', 'alertdialog');
    dialog.setAttribute('aria-modal', 'true');
    const title = doc.createElement('h2');
    title.className = 'mb-dialog-title';
    title.textContent = this.callbacks?.appName ? String(this.callbacks.appName) : 'Notice';
    const body = doc.createElement('div');
    body.className = 'mb-dialog-message';
    body.textContent = message;
    const actions = doc.createElement('div');
    actions.className = 'mb-dialog-actions';
    const ok = doc.createElement('button');
    ok.type = 'button';
    ok.className = 'mb-dialog-button';
    ok.textContent = 'OK';
    ok.setAttribute('data-mb-dialog-ok', '');
    actions.appendChild(ok);
    dialog.appendChild(title);
    dialog.appendChild(body);
    dialog.appendChild(actions);
    backdrop.appendChild(dialog);
    host.appendChild(backdrop);
    animate(backdrop, [{ opacity: 0 }, { opacity: 1 }], { duration: DURATION.fast + 40 });
    animate(dialog, [
      { opacity: 0, transform: 'scale(0.92)' },
      { opacity: 1, transform: 'none' },
    ], { duration: DURATION.control + 40, easing: EASING.emphasizedIn });

    const previousFocus = doc.activeElement;
    let closed = false;
    const onKey = (event) => {
      if (event.key === 'Escape' || event.key === 'Enter') {
        event.preventDefault();
        event.stopPropagation();
        close();
      }
    };
    const close = () => {
      if (closed) return;
      closed = true;
      doc.removeEventListener('keydown', onKey, true);
      const animation = animate(dialog, [
        { opacity: 1, transform: 'none' },
        { opacity: 0, transform: 'scale(0.96)' },
      ], { duration: DURATION.fast, easing: EASING.standard });
      const remove = () => { if (backdrop.parentNode) backdrop.parentNode.removeChild(backdrop); };
      if (animation) finished(animation).then(remove);
      else remove();
      this.activeDialog = null;
      if (previousFocus && typeof previousFocus.focus === 'function') {
        try { previousFocus.focus(); } catch { /* ignore */ }
      }
      this._showNextDialog();
    };
    ok.addEventListener('click', close);
    doc.addEventListener('keydown', onKey, true);
    this.activeDialog = { backdrop, dialog, close };
    try { ok.focus(); } catch { /* ignore */ }
  }

  _closeDialogs() {
    this._alertQueue.length = 0;
    if (this.activeDialog) {
      const dialog = this.activeDialog;
      this.activeDialog = null;
      if (dialog.backdrop?.parentNode) dialog.backdrop.parentNode.removeChild(dialog.backdrop);
      dialog.close?.();
    }
  }

  /** Shows a persistent error panel with the cause of the failure. */
  showError(error) {
    const doc = this.document;
    if (!this.errorPanel) {
      this.errorPanel = doc.createElement('div');
      this.errorPanel.className = 'mb-error-panel';
      this.errorPanel.setAttribute('role', 'alert');
      const heading = doc.createElement('div');
      heading.className = 'mb-error-heading';
      heading.textContent = 'mosaicboard error';
      this.errorPanel.appendChild(heading);
      const list = doc.createElement('ul');
      list.className = 'mb-error-list';
      this.errorPanel.appendChild(list);
      this.container.appendChild(this.errorPanel);
    }
    const list = this.errorPanel.querySelector('.mb-error-list');
    const item = doc.createElement('li');
    item.className = 'mb-error-item';
    item.textContent = typeof error?.format === 'function' ? error.format() : String(error?.message ?? error);
    list.appendChild(item);
    this.errorPanel.hidden = false;
  }

  clearError() {
    if (!this.errorPanel) return;
    const list = this.errorPanel.querySelector('.mb-error-list');
    if (list) list.textContent = '';
    this.errorPanel.hidden = true;
  }

  /** Returns the DOM node for a UI tree node (used by tests and debugging). */
  getElement(node) {
    return this.nodeMap.get(node) ?? null;
  }

  /** Removes the mounted tree and all DOM listeners. */
  destroy() {
    for (const { el, type, listener, options } of this.listeners) {
      try { el.removeEventListener(type, listener, options); } catch { /* ignore */ }
    }
    this.listeners = [];
    for (const { el, type, listener, options } of this._bodyListeners) {
      try { el.removeEventListener(type, listener, options); } catch { /* ignore */ }
    }
    this._bodyListeners = [];
    this._selectDocListeners = false;
    this._openSelect = null;
    if (this.root && typeof this.root.getAnimations === 'function') {
      for (const animation of this.root.getAnimations()) {
        try { animation.cancel(); } catch { /* ignore */ }
      }
    }
    this.nodeMap.clear();
    this._idNodes.clear();
    this._closeDialogs();
    for (const element of this._transient) {
      if (element?.parentNode) element.parentNode.removeChild(element);
    }
    this._transient.clear();
    if (this.root && this.root.parentNode) this.root.parentNode.removeChild(this.root);
    this.root = null;
    this.callbacks = null;
  }
}
