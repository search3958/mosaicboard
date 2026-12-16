import test from 'node:test';
import assert from 'node:assert/strict';

import { WrenEngine, UI_PRELUDE } from '../core/wren-engine.js';
import { MosaicError, ErrorCodes } from '../core/errors.js';
import { WASM_BYTES, errorFields } from './helpers.mjs';

function makeEngine(uiOverrides = {}) {
  const outputs = [];
  const uiCalls = [];
  const engine = WrenEngine.fromBytes(WASM_BYTES, { onOutput: (line) => outputs.push(line) });
  const ui = {
    set: (id, value, kind) => { uiCalls.push(['set', id, value, kind]); },
    get: (id) => { uiCalls.push(['get', id]); return 'hello'; },
    show: (id) => { uiCalls.push(['show', id]); },
    hide: (id) => { uiCalls.push(['hide', id]); },
    navigate: (screen) => { uiCalls.push(['navigate', screen]); },
    alert: (message) => { uiCalls.push(['alert', message]); },
    log: (message) => { uiCalls.push(['log', message]); },
    ...uiOverrides,
  };
  engine.attachUi(ui);
  engine.init();
  engine.interpret('main', UI_PRELUDE, 'UI prelude');
  return { engine, uiCalls, outputs };
}

const APP_SOURCE = [
  'class App {',
  '  construct new() {',
  '    _count = 0',
  '  }',
  '  increment() {',
  '    _count = _count + 1',
  '    UI.set("count", _count.toString)',
  '    UI.log("incremented " + UI.get("count"))',
  '  }',
  '  printStuff() {',
  '    System.print("hello")',
  '    System.print("world")',
  '  }',
  '  explode() {',
  '    UI.set("nope", "x")',
  '  }',
  '  badWren() {',
  '    var a = 1',
  '    a.missingMethod',
  '  }',
  '}',
  '',
].join('\n');

test('loads the official Wren VM (0.4.0) from WebAssembly', () => {
  const engine = WrenEngine.fromBytes(WASM_BYTES);
  assert.deepEqual(engine.version(), { major: 0, minor: 4, patch: 0 });
  engine.init();
  assert.equal(engine.started, true);
  engine.shutdown();
  assert.equal(engine.started, false);
});

test('interprets prelude + App, reports variables and methods', () => {
  const { engine } = makeEngine();
  engine.interpret('main', APP_SOURCE, 'app/main.wren');
  assert.equal(engine.hasVariable('main', 'App'), true);
  assert.equal(engine.hasVariable('main', 'Missing'), false);
  assert.equal(engine.hasMethod('App', 'increment()', false), true);
  assert.equal(engine.hasMethod('App', 'missing()', false), false);
  assert.equal(engine.hasMethod('App', 'new()', true), true);
  assert.equal(engine.hasMethod('App', 'increment()', true), false);
  assert.equal(engine.hasInstance(), false);
  engine.instantiate('App', 'app/main.wren');
  assert.equal(engine.hasInstance(), true);
});

test('calls App methods and forwards the UI API', () => {
  const { engine, uiCalls, outputs } = makeEngine();
  engine.interpret('main', APP_SOURCE, 'app/main.wren');
  engine.instantiate('App', 'app/main.wren');
  engine.callApp('increment', 'app/main.wren');
  assert.deepEqual(uiCalls, [
    ['set', 'count', '1', 'string'],
    ['get', 'count'],
    ['log', 'incremented hello'],
  ]);
  engine.callApp('printStuff', 'app/main.wren');
  assert.deepEqual(outputs, ['hello', 'world']);
});

test('passes numbers and booleans with a kind tag', () => {
  const { engine, uiCalls } = makeEngine();
  engine.interpret('main', [
    'class App {',
    '  construct new() {}',
    '  values() {',
    '    UI.set("num", 42)',
    '    UI.set("flag", true)',
    '  }',
    '}',
  ].join('\n'), 'app/main.wren');
  engine.instantiate('App', 'app/main.wren');
  engine.callApp('values', 'app/main.wren');
  assert.deepEqual(uiCalls, [
    ['set', 'num', '42', 'number'],
    ['set', 'flag', 'true', 'bool'],
  ]);
});

test('UI API failures inside Wren surface as structured runtime errors with line and stack', () => {
  const { engine } = makeEngine({
    set: () => { throw new MosaicError(ErrorCodes.UI_ELEMENT_NOT_FOUND, "UI.set: no element or state named 'nope'"); },
  });
  engine.interpret('main', APP_SOURCE, 'app/main.wren');
  engine.instantiate('App', 'app/main.wren');
  assert.throws(() => engine.callApp('explode', 'app/main.wren'), (err) => {
    const fields = errorFields(err);
    assert.equal(fields.code, ErrorCodes.UI_ELEMENT_NOT_FOUND);
    assert.equal(fields.message, "UI.set: no element or state named 'nope'");
    assert.equal(fields.file, 'app/main.wren');
    assert.equal(fields.line, 15);
    assert.match(String(fields.cause), /UI_ELEMENT_NOT_FOUND/);
    assert.equal(fields.element, null);
    assert.equal(err.related[0], '[main line 15] in explode()');
    return true;
  });
});

test('Wren runtime errors from the VM are reported with the failing line', () => {
  const { engine } = makeEngine();
  engine.interpret('main', APP_SOURCE, 'app/main.wren');
  engine.instantiate('App', 'app/main.wren');
  assert.throws(() => engine.callApp('badWren', 'app/main.wren'), (err) => {
    const fields = errorFields(err);
    assert.equal(fields.code, ErrorCodes.WREN_RUNTIME_ERROR);
    assert.match(fields.message, /Num does not implement 'missingMethod'/);
    assert.equal(fields.line, 19);
    assert.equal(fields.file, 'app/main.wren');
    assert.match(err.related[0], /\[main line 19\] in badWren\(\)/);
    return true;
  });
});

test('compile errors report line, message, file label and all diagnostics', () => {
  const { engine } = makeEngine();
  assert.throws(
    () => engine.interpret('main', 'class Bad {\n  foo() {\n    var = 3\n  }\n}\n', 'app/bad.wren'),
    (err) => {
      const fields = errorFields(err);
      assert.equal(fields.code, ErrorCodes.WREN_COMPILE_ERROR);
      assert.equal(fields.file, 'app/bad.wren');
      assert.equal(fields.line, 3);
      assert.match(fields.message, /Error at '=': Expect variable name\./);
      assert.equal(err.related.length, 1);
      assert.match(err.related[0], /line 3/);
      return true;
    },
  );
});

test('invalid argument types are rejected by the bridge with a clear message', () => {
  const { engine } = makeEngine();
  engine.interpret('main', [
    'class App {',
    '  construct new() {}',
    '  wrongArg() {',
    '    UI.set(42, "x")',
    '  }',
    '  wrongValue() {',
    '    UI.set("count", [1, 2])',
    '  }',
    '}',
  ].join('\n'), 'app/main.wren');
  engine.instantiate('App', 'app/main.wren');
  assert.throws(() => engine.callApp('wrongArg', 'app/main.wren'), (err) => {
    assert.equal(err.code, ErrorCodes.WREN_RUNTIME_ERROR);
    assert.match(err.message, /UI\.set: expected a string, got another type/);
    assert.equal(err.line, 4);
    return true;
  });
  assert.throws(() => engine.callApp('wrongValue', 'app/main.wren'), (err) => {
    assert.match(err.message, /UI\.set: expected a string, number or boolean value/);
    return true;
  });
});

test('reports missing class and calling without an instance', () => {
  const { engine } = makeEngine();
  assert.throws(() => engine.instantiate('Missing', 'app/main.wren'), (err) => {
    const fields = errorFields(err);
    assert.equal(fields.code, ErrorCodes.WREN_APP_NOT_FOUND);
    assert.equal(fields.file, 'app/main.wren');
    return true;
  });
  assert.throws(() => engine.callApp('anything', 'app/main.wren'), (err) => {
    assert.equal(err.code, ErrorCodes.WREN_RUNTIME_ERROR);
    assert.match(err.message, /bridge code -11/);
    return true;
  });
});

test('runtime error during App construction is reported', () => {
  const { engine } = makeEngine();
  engine.interpret('main', [
    'class App {',
    '  construct new() {',
    '    var x = null',
    '    x.foo',
    '  }',
    '}',
  ].join('\n'), 'app/main.wren');
  assert.throws(() => engine.instantiate('App', 'app/main.wren'), (err) => {
    const fields = errorFields(err);
    assert.equal(fields.code, ErrorCodes.WREN_APP_INSTANTIATION_ERROR);
    assert.equal(fields.file, 'app/main.wren');
    assert.equal(fields.line, 4);
    assert.match(fields.message, /Null does not implement 'foo'/);
    return true;
  });
  assert.equal(engine.hasInstance(), false);
});
