// Validates the UI tree against the Phase 1 component and attribute set.
// Unknown components/attributes are hard errors: the language stays small on
// purpose and unhandled markup must never be silently ignored.

import { MosaicError, ErrorCodes } from './errors.js';

export const COMPONENTS = Object.freeze({
  window: { kind: 'container', rootOnly: true, allowsText: false, attrs: ['title'] },
  column: { kind: 'container', allowsText: false, attrs: ['id', 'width', 'height', 'padding', 'spacing'] },
  row: { kind: 'container', allowsText: false, attrs: ['id', 'width', 'height', 'padding', 'spacing'] },
  text: { kind: 'leaf', allowsText: true, attrs: ['id', 'bind', 'size', 'width', 'height'] },
  button: { kind: 'leaf', allowsText: true, attrs: ['id', 'on-click', 'size', 'width', 'height'] },
  input: { kind: 'leaf', allowsText: false, attrs: ['id', 'bind', 'placeholder', 'size', 'width', 'height'] },
  image: { kind: 'leaf', allowsText: false, required: ['src'], attrs: ['id', 'src', 'width', 'height'] },
  space: { kind: 'leaf', allowsText: false, attrs: ['id', 'width', 'height'] },
});

const IDENTIFIER = /^[A-Za-z_][A-Za-z0-9_-]*$/;
const HANDLER_NAME = /^[A-Za-z_][A-Za-z0-9_]*$/;
const DIMENSION = /^\d+(\.\d+)?$/;
const DIMENSION_ATTRS = new Set(['width', 'height', 'padding', 'spacing', 'size']);

export function elementLabel(node) {
  let label = `<${node.tag}`;
  if (node.attrs && node.attrs.id) {
    label += ` id="${node.attrs.id}"`;
  } else if (node.attrs && node.attrs['on-click']) {
    label += ` on-click="${node.attrs['on-click']}"`;
  }
  return `${label}>`;
}

/** Returns the concatenated text content of a leaf node. */
export function textContent(node) {
  let text = '';
  for (const child of node.children ?? []) {
    if (child.type === 'text') text += child.value;
  }
  return text.trim();
}

function attrError(code, message, node, attrName, base) {
  const loc = node.attrLocations?.[attrName] ?? node.location;
  return new MosaicError(code, message, {
    file: loc.file ?? base?.file ?? null,
    line: loc.line ?? null,
    column: loc.column ?? null,
    element: elementLabel(node),
    attribute: attrName,
  });
}

/**
 * Validates a parsed UI tree and annotates nodes with runtime-friendly fields:
 * uid, id, bind, handler, visible, value.
 *
 * @param {object} root parsed UI tree (root must be <window>)
 * @param {{file?: string}} [options]
 * @returns {object} the same root, annotated
 */
export function validateUiTree(root, { file = '<ui>' } = {}) {
  if (!root || root.type !== 'element') {
    throw new MosaicError(ErrorCodes.UI_INVALID_ROOT, 'UI tree must have an element as its root', { file });
  }
  if (root.tag !== 'window') {
    throw new MosaicError(
      ErrorCodes.UI_INVALID_ROOT,
      `Root component must be <window>, found <${root.tag}>`,
      {
        file: root.location?.file ?? file,
        line: root.location?.line ?? null,
        column: root.location?.column ?? null,
        element: elementLabel(root),
      },
    );
  }

  const seenIds = new Map();
  let counter = 0;

  function visit(node, depth) {
    if (node.uid === undefined) node.uid = `e${++counter}`;
    const schema = COMPONENTS[node.tag];
    if (!schema) {
      throw new MosaicError(
        ErrorCodes.UI_UNKNOWN_COMPONENT,
        `Unknown component <${node.tag}>`,
        {
          file: node.location.file,
          line: node.location.line,
          column: node.location.column,
          element: elementLabel(node),
        },
      );
    }

    if (schema.rootOnly && depth > 0) {
      throw new MosaicError(
        ErrorCodes.UI_INVALID_CHILD,
        `Component <${node.tag}> can only be used as the root element`,
        {
          file: node.location.file,
          line: node.location.line,
          column: node.location.column,
          element: elementLabel(node),
        },
      );
    }

    // Attributes ---------------------------------------------------------------
    for (const [name, value] of Object.entries(node.attrs)) {
      if (!schema.attrs.includes(name)) {
        throw attrError(
          ErrorCodes.UI_UNKNOWN_ATTRIBUTE,
          `Unknown attribute '${name}' on <${node.tag}>`,
          node,
          name,
        );
      }
      if (name === 'id' || name === 'bind') {
        if (!IDENTIFIER.test(value)) {
          throw attrError(
            ErrorCodes.UI_INVALID_ATTRIBUTE_VALUE,
            `Attribute '${name}' on <${node.tag}> must be an identifier (letters, digits, '_' or '-'), got "${value}"`,
            node,
            name,
          );
        }
      } else if (name === 'on-click') {
        if (!HANDLER_NAME.test(value)) {
          throw attrError(
            ErrorCodes.UI_INVALID_ATTRIBUTE_VALUE,
            `Attribute 'on-click' on <${node.tag}> must be a Wren method name, got "${value}"`,
            node,
            'on-click',
          );
        }
      } else if (DIMENSION_ATTRS.has(name)) {
        if (!DIMENSION.test(value)) {
          throw attrError(
            ErrorCodes.UI_INVALID_ATTRIBUTE_VALUE,
            `Attribute '${name}' on <${node.tag}> must be a non-negative number, got "${value}"`,
            node,
            name,
          );
        }
      } else if (name === 'src') {
        if (value.trim().length === 0) {
          throw attrError(
            ErrorCodes.UI_INVALID_ATTRIBUTE_VALUE,
            `Attribute 'src' on <image> must not be empty`,
            node,
            'src',
          );
        }
      }
    }
    for (const required of schema.required ?? []) {
      if (!Object.prototype.hasOwnProperty.call(node.attrs, required)) {
        throw attrError(
          ErrorCodes.UI_MISSING_ATTRIBUTE,
          `Component <${node.tag}> requires attribute '${required}'`,
          node,
          required,
        );
      }
    }

    // Children -----------------------------------------------------------------
    for (const child of node.children) {
      const childLoc = child.location ?? node.location;
      if (child.type === 'text') {
        if (!schema.allowsText) {
          const preview = child.value.length > 24 ? `${child.value.slice(0, 24)}…` : child.value;
          throw new MosaicError(
            ErrorCodes.UI_INVALID_CHILD,
            `Component <${node.tag}> cannot contain text directly: "${preview}"`,
            {
              file: childLoc.file,
              line: childLoc.line,
              column: childLoc.column,
              element: elementLabel(node),
            },
          );
        }
      } else if (child.type === 'element') {
        if (schema.kind === 'leaf') {
          throw new MosaicError(
            ErrorCodes.UI_INVALID_CHILD,
            `Component <${node.tag}> cannot contain child elements (<${child.tag}>)`,
            {
              file: childLoc.file,
              line: childLoc.line,
              column: childLoc.column,
              element: elementLabel(node),
            },
          );
        }
        visit(child, depth + 1);
      }
    }

    // Runtime fields -----------------------------------------------------------
    if (node.uid === undefined) node.uid = `e${++counter}`;
    node.id = node.attrs.id ?? null;
    node.bind = node.attrs.bind ?? null;
    node.handler = node.attrs['on-click'] ?? null;
    node.visible = true;
    node.value = '';
    node.kind = schema.kind;

    if (node.id !== null) {
      const existing = seenIds.get(node.id);
      if (existing) {
        const loc = node.attrLocations.id;
        const prevLoc = existing.attrLocations.id;
        throw new MosaicError(
          ErrorCodes.UI_DUPLICATE_ID,
          `Duplicate id '${node.id}': already used by <${existing.tag}> at line ${prevLoc.line}, column ${prevLoc.column}`,
          {
            file: loc.file,
            line: loc.line,
            column: loc.column,
            element: elementLabel(node),
            attribute: 'id',
          },
        );
      }
      seenIds.set(node.id, node);
    }
  }

  visit(root, 0);
  return root;
}

/** Depth-first visit of every element node. */
export function walkElements(node, visitor) {
  visitor(node);
  for (const child of node.children ?? []) {
    if (child.type === 'element') walkElements(child, visitor);
  }
}
