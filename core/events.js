// Event binding table. Each (element, event type) pair can be bound once;
// bindings are removed when the element goes away or the screen changes so
// DOM listeners and handler references cannot accumulate.

import { MosaicError, ErrorCodes } from './errors.js';
import { elementLabel } from './validator.js';

export class EventManager {
  constructor() {
    /** @type {Map<string, {node: object, type: string, handler: string, file: string|null, line: number|null, column: number|null}>} */
    this.bindings = new Map();
  }

  static keyFor(node, type) {
    return `${node.uid}:${type}`;
  }

  register(node, type, handler) {
    if (!node || !node.uid) throw new TypeError('EventManager.register requires an element node');
    if (typeof type !== 'string' || type.length === 0) throw new TypeError('Event type must be a non-empty string');
    if (typeof handler !== 'string' || handler.length === 0) {
      throw new MosaicError(ErrorCodes.UI_EVENT_HANDLER_NOT_FOUND, `Event '${type}' on ${elementLabel(node)} has no handler`, {
        file: node.location?.file ?? null,
        line: node.location?.line ?? null,
        column: node.location?.column ?? null,
        element: elementLabel(node),
      });
    }
    const key = EventManager.keyFor(node, type);
    if (this.bindings.has(key)) {
      const existing = this.bindings.get(key);
      throw new MosaicError(
        ErrorCodes.UI_EVENT_DUPLICATE,
        `Event '${type}' is already registered on ${elementLabel(node)} (handler '${existing.handler}')`,
        {
          file: node.location?.file ?? null,
          line: node.location?.line ?? null,
          column: node.location?.column ?? null,
          element: elementLabel(node),
          attribute: type === 'click' ? 'on-click' : type,
        },
      );
    }
    const loc = node.attrLocations?.['on-click'] ?? node.location;
    const binding = {
      node,
      type,
      handler,
      file: loc?.file ?? null,
      line: loc?.line ?? null,
      column: loc?.column ?? null,
    };
    this.bindings.set(key, binding);
    return binding;
  }

  get(node, type) {
    return this.bindings.get(EventManager.keyFor(node, type)) ?? null;
  }

  has(node, type) {
    return this.bindings.has(EventManager.keyFor(node, type));
  }

  remove(node, type) {
    return this.bindings.delete(EventManager.keyFor(node, type));
  }

  /** Unregisters every event bound on this element (called when it is removed). */
  removeElement(node) {
    let removed = 0;
    for (const [key, binding] of this.bindings) {
      if (binding.node === node) {
        this.bindings.delete(key);
        removed += 1;
      }
    }
    return removed;
  }

  clear() {
    this.bindings.clear();
  }

  entries() {
    return [...this.bindings.values()];
  }

  get size() {
    return this.bindings.size;
  }
}
