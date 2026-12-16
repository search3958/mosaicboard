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

export class WebRenderer {
  /**
   * @param {object} options
   * @param {HTMLElement} options.container where the app root is mounted
   * @param {Document} [options.document]
   * @param {(message: string) => void} [options.alert] defaults to window.alert
   */
  constructor({ container, document: doc = globalThis.document, alert: alertFn = null } = {}) {
    if (!container) throw new Error('WebRenderer requires a container element');
    this.container = container;
    this.document = doc;
    this.alertFn = alertFn ?? ((message) => globalThis.alert(message));
    this.root = null;
    this.nodeMap = new Map();
    this.listeners = [];
    this.errorPanel = null;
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

  _createElement(node) {
    const doc = this.document;
    let el;
    switch (node.tag) {
      case 'window': {
        el = doc.createElement('div');
        el.className = 'mb-window';
        el.setAttribute('role', 'application');
        if (node.attrs.title) {
          const title = doc.createElement('div');
          title.className = 'mb-window-title';
          title.textContent = node.attrs.title;
          el.appendChild(title);
        }
        const content = doc.createElement('div');
        content.className = 'mb-window-content';
        for (const child of node.children ?? []) {
          if (child.type === 'element') content.appendChild(this._createElement(child));
        }
        el.appendChild(content);
        break;
      }
      case 'column':
      case 'row': {
        el = doc.createElement('div');
        el.className = node.tag === 'column' ? 'mb-column' : 'mb-row';
        for (const child of node.children ?? []) {
          if (child.type === 'element') el.appendChild(this._createElement(child));
        }
        break;
      }
      case 'text': {
        el = doc.createElement('span');
        el.className = 'mb-text';
        el.textContent = node.value ?? '';
        break;
      }
      case 'button': {
        el = doc.createElement('button');
        el.type = 'button';
        el.className = 'mb-button';
        el.textContent = node.value ?? '';
        const listener = () => {
          if (this.callbacks?.onEvent) this.callbacks.onEvent(node, 'click');
        };
        el.addEventListener('click', listener);
        this.listeners.push({ el, type: 'click', listener });
        break;
      }
      case 'input': {
        el = doc.createElement('input');
        el.type = 'text';
        el.className = 'mb-input';
        el.value = node.value ?? '';
        if (node.attrs.placeholder !== undefined) el.placeholder = node.attrs.placeholder;
        const listener = () => {
          if (this.callbacks?.onInput) this.callbacks.onInput(node, el.value);
        };
        el.addEventListener('input', listener);
        this.listeners.push({ el, type: 'input', listener });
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

    if (node.visible === false) el.hidden = true;

    this.nodeMap.set(node, el);
    return el;
  }

  /** Applies a targeted patch to one element's DOM node. */
  updateElement(node, patch) {
    const el = this.nodeMap.get(node);
    if (!el) throw new Error(`WebRenderer has no DOM node for element ${node.uid}`);
    if (Object.prototype.hasOwnProperty.call(patch, 'value')) {
      const value = String(patch.value ?? '');
      if (el.tagName === 'INPUT') {
        // Only write when it differs (typing already updated the DOM value).
        if (el.value !== value) el.value = value;
      } else if (el.textContent !== value) {
        el.textContent = value;
      }
    }
    if (Object.prototype.hasOwnProperty.call(patch, 'visible')) {
      el.hidden = !patch.visible;
    }
    if (Object.prototype.hasOwnProperty.call(patch, 'attrs')) {
      // Deliberately unsupported: attribute changes are not part of Phase 3.
      throw new Error('WebRenderer.updateElement does not support attribute patches');
    }
  }

  /** Standard browser dialog for UI.alert(message). */
  showAlert(message) {
    this.alertFn(String(message));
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
    if (this.root && this.root.parentNode) this.root.parentNode.removeChild(this.root);
    this.root = null;
    this.callbacks = null;
  }
}
