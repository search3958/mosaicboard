// Web renderer: converts the runtime's UI tree into native DOM elements.
// It never reads .ui files, never evaluates Wren, and only touches the DOM
// nodes that changed for a targeted update.

const DIMENSION_STYLES = {
  width: 'width',
  height: 'height',
  padding: 'padding',
  spacing: 'gap',
  size: 'fontSize',
};

function textOf(node) {
  let text = '';
  for (const child of node.children ?? []) {
    if (child.type === 'text') text += child.value;
  }
  return text.trim();
}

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
  }

  /** Mounts the UI tree into the container. Replaces any previously mounted tree. */
  mount(rootNode, callbacks = {}) {
    if (!rootNode || rootNode.type !== 'element') {
      throw new Error('WebRenderer.mount expects a UI element node');
    }
    this.destroy();
    this.callbacks = callbacks;
    try {
      const element = this._createElement(rootNode);
      this.root = element;
      this.container.appendChild(element);
    } catch (err) {
      this.destroy();
      throw err;
    }
  }

  _listen(el, type, listener) {
    el.addEventListener(type, listener);
    this.listeners.push({ el, type, listener });
  }

  _appendChildren(el, node) {
    for (const child of node.children ?? []) {
      if (child.type === 'element') el.appendChild(this._createElement(child));
    }
  }

  _createElement(node) {
    const doc = this.document;
    let el;

    switch (node.tag) {
      case 'window': {
        el = doc.createElement('div');
        el.className = 'mb-window';
        el.setAttribute('role', 'application');
        if (node.attrs.title !== undefined) {
          const title = doc.createElement('div');
          title.className = 'mb-window-title';
          title.textContent = node.attrs.title;
          el.appendChild(title);
        }
        const content = doc.createElement('div');
        content.className = 'mb-window-content';
        this._appendChildren(content, node);
        el.appendChild(content);
        break;
      }
      case 'column':
      case 'row':
      case 'card':
      case 'scroll':
      case 'frame':
      case 'grid': {
        el = doc.createElement('div');
        el.className = `mb-${node.tag}`;
        this._appendChildren(el, node);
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
      case 'button': {
        el = doc.createElement('button');
        el.type = 'button';
        el.className = 'mb-button';
        el.textContent = node.value ?? '';
        this._listen(el, 'click', () => {
          if (this.callbacks?.onEvent) this.callbacks.onEvent(node, 'click');
        });
        break;
      }
      case 'chip': {
        el = doc.createElement('button');
        el.type = 'button';
        el.className = 'mb-chip';
        el.textContent = node.value ?? '';
        this._listen(el, 'click', () => {
          if (this.callbacks?.onEvent) this.callbacks.onEvent(node, 'click');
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
        el = doc.createElement('label');
        el.className = 'mb-checkbox';
        const input = doc.createElement('input');
        input.type = 'checkbox';
        input.className = 'mb-control-input mb-checkbox-input';
        input.checked = node.value === true;
        el.appendChild(input);
        const labelText = textOf(node);
        if (labelText.length > 0) {
          const span = doc.createElement('span');
          span.className = 'mb-checkbox-label';
          span.textContent = labelText;
          el.appendChild(span);
        }
        this._listen(input, 'change', () => {
          if (this.callbacks?.onChange) this.callbacks.onChange(node, input.checked);
        });
        break;
      }
      case 'switch': {
        el = doc.createElement('label');
        el.className = 'mb-switch';
        const input = doc.createElement('input');
        input.type = 'checkbox';
        input.className = 'mb-control-input mb-switch-input';
        input.checked = node.value === true;
        el.appendChild(input);
        const labelText = textOf(node);
        if (labelText.length > 0) {
          const span = doc.createElement('span');
          span.className = 'mb-switch-label';
          span.textContent = labelText;
          el.appendChild(span);
        }
        this._listen(input, 'change', () => {
          if (this.callbacks?.onChange) this.callbacks.onChange(node, input.checked);
        });
        break;
      }
      case 'radio-group': {
        el = doc.createElement('div');
        el.className = 'mb-radio-group';
        const name = `mb-radio-${node.uid ?? Math.random().toString(36).slice(2)}`;
        for (const child of node.children ?? []) {
          if (child.type !== 'element' || child.tag !== 'radio') continue;
          const label = doc.createElement('label');
          label.className = 'mb-radio';
          label.setAttribute('data-mb-component', 'radio');
          label.setAttribute('data-mb-value', child.attrs.value);
          const input = doc.createElement('input');
          input.type = 'radio';
          input.className = 'mb-control-input mb-radio-input';
          input.name = name;
          input.value = child.attrs.value;
          input.checked = String(node.value) === String(child.attrs.value);
          label.appendChild(input);
          const text = textOf(child);
          const span = doc.createElement('span');
          span.className = 'mb-radio-label';
          span.textContent = text.length > 0 ? text : child.attrs.value;
          label.appendChild(span);
          this._listen(input, 'change', () => {
            if (input.checked && this.callbacks?.onChange) this.callbacks.onChange(node, input.value);
          });
          el.appendChild(label);
        }
        break;
      }
      case 'radio': {
        el = doc.createElement('label');
        el.className = 'mb-radio';
        const input = doc.createElement('input');
        input.type = 'radio';
        input.value = node.attrs.value;
        el.appendChild(input);
        const span = doc.createElement('span');
        span.className = 'mb-radio-label';
        span.textContent = textOf(node);
        el.appendChild(span);
        break;
      }
      case 'select': {
        el = doc.createElement('select');
        el.className = 'mb-select';
        for (const child of node.children ?? []) {
          if (child.type !== 'element' || child.tag !== 'option') continue;
          const option = doc.createElement('option');
          option.value = child.attrs.value;
          option.textContent = textOf(child);
          option.setAttribute('data-mb-component', 'option');
          if (child.attrs.selected === 'true') option.selected = true;
          el.appendChild(option);
        }
        el.value = String(node.value ?? '');
        this._listen(el, 'change', () => {
          if (this.callbacks?.onChange) this.callbacks.onChange(node, el.value);
        });
        break;
      }
      case 'option': {
        el = doc.createElement('option');
        el.value = node.attrs.value;
        el.textContent = textOf(node);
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
        el = doc.createElement('div');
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
      case 'space': {
        el = doc.createElement('div');
        el.className = 'mb-space';
        el.setAttribute('aria-hidden', 'true');
        break;
      }
      default:
        throw new Error(`WebRenderer cannot render unknown component <${node.tag}>`);
    }

    el.setAttribute('data-mb-component', node.tag);
    if (node.uid) el.setAttribute('data-mb-uid', node.uid);
    if (node.id !== null && node.id !== undefined) el.setAttribute('data-mb-id', node.id);

    // Layout attributes only: width, height, padding, spacing, size.
    for (const [attr, cssProperty] of Object.entries(DIMENSION_STYLES)) {
      const value = node.attrs?.[attr];
      if (value !== undefined) el.style[cssProperty] = `${value}px`;
    }
    if (node.tag === 'grid' && node.attrs.columns !== undefined) {
      el.style.gridTemplateColumns = `repeat(${Number(node.attrs.columns)}, minmax(0, 1fr))`;
    }
    if (node.tag === 'divider' && node.attrs.height !== undefined) {
      el.style.height = `${node.attrs.height}px`;
    }

    if (node.visible === false) el.hidden = true;

    this.nodeMap.set(node, el);
    return el;
  }

  _progressPercent(node) {
    const max = node.attrs?.max !== undefined ? Number(node.attrs.max) : 100;
    const value = typeof node.value === 'number' ? node.value : Number(node.value ?? 0);
    if (!Number.isFinite(max) || max <= 0 || !Number.isFinite(value)) return 0;
    return Math.max(0, Math.min(100, (value / max) * 100));
  }

  _applyValue(node, el, rawValue) {
    switch (node.tag) {
      case 'checkbox':
      case 'switch': {
        const input = el.querySelector('input');
        if (input) input.checked = Boolean(rawValue);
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
        for (const input of el.querySelectorAll('input[type="radio"]')) {
          input.checked = input.value === target;
        }
        break;
      }
      case 'select': {
        const value = String(rawValue ?? '');
        if (el.value !== value) el.value = value;
        break;
      }
      case 'input':
      case 'textarea': {
        const value = String(rawValue ?? '');
        if (el.value !== value) el.value = value;
        break;
      }
      default: {
        const value = String(rawValue ?? '');
        if (el.textContent !== value) el.textContent = value;
      }
    }
  }

  /** Applies a targeted patch to one element's DOM node. */
  updateElement(node, patch) {
    const el = this.nodeMap.get(node);
    if (!el) throw new Error(`WebRenderer has no DOM node for element ${node.uid}`);
    if (Object.prototype.hasOwnProperty.call(patch, 'value')) {
      this._applyValue(node, el, patch.value);
    }
    if (Object.prototype.hasOwnProperty.call(patch, 'visible')) {
      el.hidden = !patch.visible;
    }
    if (Object.prototype.hasOwnProperty.call(patch, 'attrs')) {
      // Deliberately unsupported: attribute changes are not part of the runtime.
      throw new Error('WebRenderer.updateElement does not support attribute patches');
    }
  }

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
      if (backdrop.parentNode) backdrop.parentNode.removeChild(backdrop);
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
    for (const { el, type, listener } of this.listeners) {
      el.removeEventListener(type, listener);
    }
    this.listeners = [];
    this.nodeMap.clear();
    this._closeDialogs();
    if (this.root && this.root.parentNode) this.root.parentNode.removeChild(this.root);
    this.root = null;
    this.callbacks = null;
  }
}
