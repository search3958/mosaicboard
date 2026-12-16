import test from 'node:test';
import assert from 'node:assert/strict';

import { EventManager } from '../core/events.js';
import { parseUi } from '../core/parser.js';
import { validateUiTree, walkElements } from '../core/validator.js';
import { ErrorCodes } from '../core/errors.js';
import { errorFields } from './helpers.mjs';

function treeWithButtons() {
  const root = validateUiTree(parseUi(`<window>
    <column>
      <button id="a" on-click="increment">+</button>
      <button id="b" on-click="decrement">-</button>
    </column>
  </window>`, { file: 'app/main.ui' }), { file: 'app/main.ui' });
  const buttons = [];
  walkElements(root, (node) => { if (node.tag === 'button') buttons.push(node); });
  return { root, a: buttons[0], b: buttons[1] };
}

test('registers and looks up event bindings', () => {
  const { a, b } = treeWithButtons();
  const events = new EventManager();
  const binding = events.register(a, 'click', 'increment');
  assert.equal(binding.handler, 'increment');
  assert.equal(binding.file, 'app/main.ui');
  assert.equal(binding.line, 3);
  assert.equal(events.has(a, 'click'), true);
  assert.equal(events.has(b, 'click'), false);
  assert.equal(events.get(a, 'click').handler, 'increment');
  assert.equal(events.get(a, 'input'), null);
  events.register(b, 'click', 'decrement');
  assert.equal(events.size, 2);
});

test('prevents duplicate registration for the same element and event', () => {
  const { a } = treeWithButtons();
  const events = new EventManager();
  events.register(a, 'click', 'increment');
  assert.throws(() => events.register(a, 'click', 'decrement'), (err) => {
    const fields = errorFields(err);
    assert.equal(fields.code, ErrorCodes.UI_EVENT_DUPLICATE);
    assert.match(fields.message, /Event 'click' is already registered/);
    assert.equal(fields.element, '<button id="a">');
    return true;
  });
  assert.equal(events.size, 1);
  assert.equal(events.get(a, 'click').handler, 'increment');
});

test('allows different event types on one element and same handler on different elements', () => {
  const { a, b } = treeWithButtons();
  const events = new EventManager();
  events.register(a, 'click', 'increment');
  events.register(a, 'input', 'changed');
  events.register(b, 'click', 'increment');
  assert.equal(events.size, 3);
  assert.equal(events.remove(a, 'input'), true);
  assert.equal(events.has(a, 'input'), false);
  assert.equal(events.has(a, 'click'), true);
});

test('removeElement unregisters every binding for that element only', () => {
  const { a, b } = treeWithButtons();
  const events = new EventManager();
  events.register(a, 'click', 'increment');
  events.register(a, 'input', 'changed');
  events.register(b, 'click', 'decrement');
  const removed = events.removeElement(a);
  assert.equal(removed, 2);
  assert.equal(events.has(a, 'click'), false);
  assert.equal(events.has(a, 'input'), false);
  assert.equal(events.get(b, 'click').handler, 'decrement');
  events.clear();
  assert.equal(events.size, 0);
});

test('rejects missing or empty handler names', () => {
  const { a } = treeWithButtons();
  const events = new EventManager();
  assert.throws(() => events.register(a, 'click', ''), (err) => errorFields(err).code === ErrorCodes.UI_EVENT_HANDLER_NOT_FOUND);
  assert.throws(() => events.register(a, 'click', null), (err) => errorFields(err).code === ErrorCodes.UI_EVENT_HANDLER_NOT_FOUND);
  assert.equal(events.size, 0);
});
