import test from 'node:test';
import assert from 'node:assert/strict';

import { StateStore } from '../core/state.js';
import { ErrorCodes } from '../core/errors.js';
import { errorFields } from './helpers.mjs';

test('define, get, set and has work on typed keys', () => {
  const state = new StateStore();
  assert.equal(state.define('count', '0'), '0');
  assert.equal(state.has('count'), true);
  assert.equal(state.get('count'), '0');
  assert.equal(state.typeOf('count'), 'string');
  assert.equal(state.set('count', '1'), true);
  assert.equal(state.get('count'), '1');
  assert.deepEqual(state.keys(), ['count']);

  state.define('volume', 3);
  state.define('enabled', false);
  assert.equal(state.get('volume'), 3);
  assert.equal(state.get('enabled'), false);
  assert.equal(state.set('volume', 4), true);
  assert.equal(state.typeOf('volume'), 'number');
});

test('setting the same value does not notify subscribers', () => {
  const state = new StateStore();
  state.define('name', 'a');
  const calls = [];
  const unsubscribe = state.subscribe('name', (value, previous, key) => calls.push({ value, previous, key }));

  assert.equal(state.set('name', 'a'), false);
  assert.equal(calls.length, 0);

  assert.equal(state.set('name', 'b'), true);
  assert.deepEqual(calls, [{ value: 'b', previous: 'a', key: 'name' }]);

  state.set('name', 'b');
  assert.equal(calls.length, 1);

  unsubscribe();
  state.set('name', 'c');
  assert.equal(calls.length, 1);
  assert.equal(state.get('name'), 'c');
});

test('multiple subscribers each receive changes; unsubscribe is independent', () => {
  const state = new StateStore();
  state.define('k', '0');
  const a = [];
  const b = [];
  const unsubA = state.subscribe('k', (v) => a.push(v));
  state.subscribe('k', (v) => b.push(v));
  state.set('k', '1');
  unsubA();
  state.set('k', '2');
  assert.deepEqual(a, ['1']);
  assert.deepEqual(b, ['1', '2']);
});

test('undefined state access is an error', () => {
  const state = new StateStore();
  assert.throws(() => state.get('missing'), (err) => {
    const fields = errorFields(err);
    assert.equal(fields.code, ErrorCodes.UI_STATE_NOT_FOUND);
    assert.match(fields.message, /State 'missing' is not defined/);
    return true;
  });
  assert.throws(() => state.set('missing', 'x'), (err) => errorFields(err).code === ErrorCodes.UI_STATE_NOT_FOUND);
  assert.throws(() => state.subscribe('missing', () => {}), (err) => errorFields(err).code === ErrorCodes.UI_STATE_NOT_FOUND);
});

test('type mismatches are rejected on set and redefine', () => {
  const state = new StateStore();
  state.define('count', '0');
  assert.throws(() => state.set('count', 42), (err) => {
    const fields = errorFields(err);
    assert.equal(fields.code, ErrorCodes.UI_STATE_TYPE_MISMATCH);
    assert.match(fields.message, /State 'count' expects string, got number \(42\)/);
    return true;
  });
  assert.throws(() => state.set('count', true), (err) => errorFields(err).code === ErrorCodes.UI_STATE_TYPE_MISMATCH);
  assert.throws(() => state.set('count', null), (err) => errorFields(err).code === ErrorCodes.UI_STATE_TYPE_MISMATCH);
  assert.throws(() => state.define('count', 1), (err) => errorFields(err).code === ErrorCodes.UI_STATE_TYPE_MISMATCH);
  assert.equal(state.get('count'), '0', 'failed writes do not change state');
});

test('redefining a key with the same type preserves its current value', () => {
  const state = new StateStore();
  state.define('note', '');
  state.set('note', 'hello');
  assert.equal(state.define('note', 'ignored initial'), 'hello');
  assert.equal(state.get('note'), 'hello');
});

test('subscribers see the previous value and failure in one listener does not stop others', () => {
  const state = new StateStore();
  state.define('x', 'a');
  const seen = [];
  state.subscribe('x', () => { throw new Error('listener boom'); });
  state.subscribe('x', (value, previous) => seen.push([previous, value]));
  assert.throws(() => state.set('x', 'b'), /listener boom/);
  assert.deepEqual(seen, [['a', 'b']]);
});
