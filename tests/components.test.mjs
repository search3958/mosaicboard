import test from 'node:test';
import assert from 'node:assert/strict';

import { parseUi } from '../core/parser.js';
import { validateUiTree, walkElements } from '../core/validator.js';
import { ErrorCodes } from '../core/errors.js';
import { createMemoryRuntime, errorFields, findNodeByTag } from './helpers.mjs';

function parseAndValidate(source, file = 'app/main.ui') {
  return validateUiTree(parseUi(source, { file }), { file });
}

// --- Validator ----------------------------------------------------------------------

test('accepts every new component in valid positions and annotates it', () => {
  const root = parseAndValidate(`<window title="All">
  <scroll id="s" padding="8" spacing="4">
    <frame id="f" width="200" height="80">
      <card id="c" padding="12" spacing="6"><text>in card</text></card>
      <badge id="b" bind="badge">new</badge>
    </frame>
    <grid id="g" columns="2" spacing="8">
      <button on-click="go">a</button>
      <chip id="ch" on-click="go" size="13">chip</chip>
    </grid>
    <divider id="d"/>
    <textarea id="ta" bind="bio" placeholder="bio" rows="4">initial</textarea>
    <checkbox id="cb" bind="agree" checked="true" on-change="agreeChanged">Agree</checkbox>
    <switch id="sw" bind="notify" on-change="notifyChanged">Notify</switch>
    <radio-group id="rg" bind="size" on-change="sizeChanged">
      <radio value="s" checked="true">S</radio>
      <radio value="m">M</radio>
    </radio-group>
    <slider id="sl" bind="volume" min="0" max="10" step="0.5" value="5" on-change="volumeChanged"/>
    <select id="se" bind="fruit" on-change="fruitChanged">
      <option value="a" selected="true">Apple</option>
      <option value="b">Banana</option>
    </select>
    <progress id="p" bind="progress" max="50" value="10"/>
    <progress id="ind" indeterminate="true"/>
    <input id="in" bind="name" on-change="nameChanged"/>
    <embed id="em" screen="widget"/>
  </scroll>
</window>`);
  const nodes = [];
  walkElements(root, (n) => nodes.push(n));
  const byId = (id) => nodes.find((n) => n.id === id);

  assert.equal(byId('cb').changeHandler, 'agreeChanged');
  assert.equal(byId('sw').handler, null);
  assert.equal(byId('sw').changeHandler, 'notifyChanged');
  assert.equal(byId('rg').changeHandler, 'sizeChanged');
  assert.equal(byId('se').changeHandler, 'fruitChanged');
  assert.equal(byId('sl').changeHandler, 'volumeChanged');
  assert.equal(byId('in').changeHandler, 'nameChanged');
  assert.equal(byId('ch').handler, 'go');
  assert.equal(byId('em').attrs.screen, 'widget');
  assert.equal(byId('g').attrs.columns, '2');
});

test('rejects invalid new-component attributes and children', () => {
  const cases = [
    ['<window><grid columns="0"/></window>', ErrorCodes.UI_INVALID_ATTRIBUTE_VALUE, /'columns' on <grid> must be a positive integer/],
    ['<window><textarea rows="0"/></window>', ErrorCodes.UI_INVALID_ATTRIBUTE_VALUE, /'rows' on <textarea> must be a positive integer/],
    ['<window><checkbox checked="yes">x</checkbox></window>', ErrorCodes.UI_INVALID_ATTRIBUTE_VALUE, /'checked' on <checkbox> must be "true" or "false"/],
    ['<window><slider min="10" max="5"/></window>', ErrorCodes.UI_INVALID_ATTRIBUTE_VALUE, /'max' on <slider> must be greater than 'min'/],
    ['<window><slider step="0"/></window>', ErrorCodes.UI_INVALID_ATTRIBUTE_VALUE, /'step' on <slider> must be greater than 0/],
    ['<window><slider value="abc"/></window>', ErrorCodes.UI_INVALID_ATTRIBUTE_VALUE, /'value' on <slider> must be a number/],
    ['<window><progress max="0"/></window>', ErrorCodes.UI_INVALID_ATTRIBUTE_VALUE, /'max' on <progress> must be greater than 0/],
    ['<window><select><option>No value</option></select></window>', ErrorCodes.UI_MISSING_ATTRIBUTE, /<option> requires attribute 'value'/],
    ['<window><select><text>bad</text></select></window>', ErrorCodes.UI_INVALID_CHILD, /<select> only accepts <option> children/],
    ['<window><select/></window>', ErrorCodes.UI_INVALID_CHILD, /<select> requires at least one <option> child/],
    ['<window><radio-group><option value="a">A</option></radio-group></window>', ErrorCodes.UI_INVALID_CHILD, /<radio-group> only accepts <radio> children/],
    ['<window><radio-group/></window>', ErrorCodes.UI_INVALID_CHILD, /<radio-group> requires at least one <radio> child/],
    ['<window><radio value="a">A</radio></window>', ErrorCodes.UI_INVALID_CHILD, /<radio> can only be used inside <radio-group>/],
    ['<window><option value="a">A</option></window>', ErrorCodes.UI_INVALID_CHILD, /<option> can only be used inside <select>/],
    ['<window><column on-change="x"/></window>', ErrorCodes.UI_UNKNOWN_ATTRIBUTE, /Unknown attribute 'on-change' on <column>/],
    ['<window><embed/></window>', ErrorCodes.UI_MISSING_ATTRIBUTE, /<embed> requires attribute 'screen'/],
    ['<window><embed screen=""/></window>', ErrorCodes.UI_INVALID_ATTRIBUTE_VALUE, /'screen' on <embed> must not be empty/],
    ['<window><embed screen="a"><text>x</text></embed></window>', ErrorCodes.UI_INVALID_CHILD, /Component <embed> cannot contain child elements/],
  ];
  for (const [source, code, pattern] of cases) {
    assert.throws(() => parseAndValidate(source), (err) => {
      const fields = errorFields(err);
      assert.equal(fields.code, code, source);
      assert.match(fields.message, pattern, source);
      assert.equal(fields.file, 'app/main.ui');
      return true;
    }, source);
  }
});

// --- Runtime ------------------------------------------------------------------------

const CONTROLS_UI = `<window title="Controls">
  <column>
    <text id="log" bind="log">-</text>
    <input id="name" bind="name" placeholder="Name"/>
    <text id="echo" bind="name">-</text>
    <textarea id="bio" bind="bio" placeholder="Bio">start</textarea>
    <text id="bioMirror" bind="bio">start</text>
    <checkbox id="agree" bind="agree" on-change="agreeChanged">Agree</checkbox>
    <switch id="notify" bind="notify" checked="true" on-change="notifyChanged">Notify</switch>
    <radio-group id="size" bind="size" on-change="sizeChanged">
      <radio value="S" checked="true">Small</radio>
      <radio value="M">Medium</radio>
    </radio-group>
    <select id="fruit" bind="fruit" on-change="fruitChanged">
      <option value="apple" selected="true">Apple</option>
      <option value="banana">Banana</option>
    </select>
    <slider id="volume" bind="volume" min="0" max="100" value="25" on-change="volumeChanged"/>
    <slider id="freeSlider" value="5"/>
    <progress id="upload" bind="progress" max="100" value="10"/>
    <progress id="spinner" indeterminate="true"/>
    <divider id="sep"/>
    <scroll id="sc" width="200" height="80"><text>a</text></scroll>
    <frame id="fr"><text>base</text><badge id="bg" bind="badge">new</badge></frame>
    <grid id="gr" columns="2"><button on-click="noop">a</button><button on-click="noop">b</button></grid>
    <card id="cd"><text>card</text></card>
    <embed id="emb" screen="widget"/>
  </column>
</window>`;

const CONTROLS_WREN = [
  'class App {',
  '  construct new() {',
  '    UI.set("log", "ready")',
  '  }',
  '  agreeChanged() { UI.set("log", "agree:" + UI.get("agree")) }',
  '  notifyChanged() { UI.set("log", "notify:" + UI.get("notify")) }',
  '  sizeChanged() { UI.set("log", "size:" + UI.get("size")) }',
  '  fruitChanged() { UI.set("log", "fruit:" + UI.get("fruit")) }',
  '  volumeChanged() { UI.set("log", "volume:" + UI.get("volume")) }',
  '  noop() {}',
  '}',
  '',
].join('\n');

const WIDGET_UI = `<window title="Widget">
  <column>
    <text id="widgetEcho" bind="name">-</text>
    <button id="widgetBtn" on-click="noop">widget button</button>
  </column>
</window>`;

async function startControls() {
  const ctx = createMemoryRuntime({
    '/mem/manifest.json': JSON.stringify({
      name: 'Controls',
      entry: { ui: 'app/main.ui', wren: 'app/main.wren' },
      screens: { widget: 'app/widget.ui' },
      runtime: { logLevel: 'debug' },
    }),
    '/mem/app/main.ui': CONTROLS_UI,
    '/mem/app/main.wren': CONTROLS_WREN,
    '/mem/app/widget.ui': WIDGET_UI,
  });
  await ctx.runtime.start(ctx.manifestUrl);
  return ctx;
}

test('new components boot with typed initial state and bind both ways', async () => {
  const { runtime, renderer } = await startControls();
  assert.deepEqual(runtime.state.snapshot(), {
    log: 'ready',
    name: '',
    bio: 'start',
    agree: false,
    notify: true,
    size: 'S',
    fruit: 'apple',
    volume: 25,
    progress: 10,
    badge: 'new',
  });
  assert.equal(runtime.idIndex.get('agree').value, false);
  assert.equal(runtime.idIndex.get('notify').value, true);
  assert.equal(runtime.idIndex.get('size').value, 'S');
  assert.equal(runtime.idIndex.get('fruit').value, 'apple');
  assert.equal(runtime.idIndex.get('volume').value, 25);
  assert.equal(runtime.idIndex.get('upload').value, 10);

  // text input and textarea share string state with bound mirrors.
  runtime.handleInput(runtime.idIndex.get('name'), 'Ada');
  assert.equal(runtime.state.get('name'), 'Ada');
  assert.equal(runtime.idIndex.get('echo').value, 'Ada');
  assert.equal(runtime.idIndex.get('widgetEcho').value, 'Ada');
  runtime.handleInput(runtime.idIndex.get('bio'), 'line 1\nline 2');
  assert.equal(runtime.state.get('bio'), 'line 1\nline 2');
  assert.equal(runtime.idIndex.get('bioMirror').value, 'line 1\nline 2');

  // checkbox: boolean state, on-change handler sees the updated value.
  renderer.updates.length = 0;
  assert.equal(await runtime.handleChange(runtime.idIndex.get('agree'), true), true);
  assert.equal(runtime.state.get('agree'), true);
  assert.equal(runtime.idIndex.get('agree').value, true);
  assert.equal(runtime.idIndex.get('log').value, 'agree:true');
  assert.ok(renderer.updates.some((u) => u.node === runtime.idIndex.get('agree') && u.patch.value === true));
  assert.equal(runtime._uiGet('agree'), 'true');

  // switch
  assert.equal(await runtime.handleChange(runtime.idIndex.get('notify'), false), true);
  assert.equal(runtime.state.get('notify'), false);
  assert.equal(runtime.idIndex.get('log').value, 'notify:false');

  // radio-group / select
  assert.equal(await runtime.handleChange(runtime.idIndex.get('size'), 'M'), true);
  assert.equal(runtime.state.get('size'), 'M');
  assert.equal(runtime.idIndex.get('log').value, 'size:M');
  assert.equal(await runtime.handleChange(runtime.idIndex.get('fruit'), 'banana'), true);
  assert.equal(runtime.state.get('fruit'), 'banana');
  assert.equal(runtime.idIndex.get('log').value, 'fruit:banana');

  // slider / progress: numeric state
  assert.equal(await runtime.handleChange(runtime.idIndex.get('volume'), 70), true);
  assert.equal(runtime.state.get('volume'), 70);
  assert.equal(runtime.idIndex.get('log').value, 'volume:70');
  runtime._uiApi.set('progress', '55', 'number');
  assert.equal(runtime.state.get('progress'), 55);
  assert.equal(runtime.idIndex.get('upload').value, 55);
  assert.ok(renderer.updates.some((u) => u.node === runtime.idIndex.get('upload') && u.patch.value === 55));
  assert.equal(runtime._uiGet('volume'), '70');
  assert.equal(runtime._uiGet('progress'), '55');

  // badge bound to a string key
  runtime._uiApi.set('badge', 'hot', 'string');
  assert.equal(runtime.idIndex.get('bg').value, 'hot');
  assert.equal(runtime.idIndex.get('bg').value, 'hot');

  // Unbound slider accepts only numeric UI.set values.
  runtime._uiApi.set('freeSlider', '42', 'number');
  assert.equal(runtime.idIndex.get('freeSlider').value, 42);
  assert.throws(() => runtime._uiApi.set('freeSlider', '42', 'string'), (err) => {
    assert.equal(err.code, ErrorCodes.UI_STATE_TYPE_MISMATCH);
    assert.match(err.message, /element 'freeSlider' \(<slider>\) expects a number value, got string/);
    return true;
  });

  // Boolean checkbox rejects string writes.
  assert.throws(() => runtime._uiApi.set('agree', 'true', 'string'), (err) => {
    assert.equal(err.code, ErrorCodes.UI_STATE_TYPE_MISMATCH);
    return true;
  });

  // Non value-bearing components reject get/set.
  assert.equal(runtime._uiGet('spinner'), '0');
  for (const id of ['sep', 'sc', 'fr', 'gr', 'cd', 'emb']) {
    assert.throws(() => runtime._uiApi.get(id), (err) => {
      assert.equal(err.code, ErrorCodes.UI_ELEMENT_NOT_VALUE_BEARING, id);
      return true;
    });
  }

  // show/hide works on the new containers.
  runtime._uiApi.hide('sc');
  assert.equal(runtime.idIndex.get('sc').visible, false);
  runtime._uiApi.show('sc');
  assert.equal(runtime.idIndex.get('sc').visible, true);

  // Embedded widget's handler is registered and shares App state.
  assert.equal(runtime.events.has(runtime.idIndex.get('widgetBtn'), 'click'), true);
  assert.equal(runtime.events.has(runtime.idIndex.get('agree'), 'change'), true);
});

test('missing on-change handler is rejected at startup with attribute location', async () => {
  const ctx = createMemoryRuntime({
    '/mem/manifest.json': JSON.stringify({ name: 'Bad', entry: { ui: 'app/main.ui', wren: 'app/main.wren' } }),
    '/mem/app/main.ui': '<window>\n  <column>\n    <checkbox id="cb" on-change="missingChange">x</checkbox>\n  </column>\n</window>',
    '/mem/app/main.wren': 'class App {\n  construct new() {}\n}\n',
  });
  await assert.rejects(ctx.runtime.start('/mem/manifest.json'), (err) => {
    const fields = errorFields(err);
    assert.equal(fields.code, ErrorCodes.UI_EVENT_HANDLER_NOT_FOUND);
    assert.equal(fields.attribute, 'on-change');
    assert.equal(fields.line, 3);
    assert.match(fields.message, /'missingChange' \(app\/main\.ui:3:23\)/);
    return true;
  });
});

test('components example boots and its interactive handlers work', async () => {
  const { createExampleRuntime } = await import('./helpers.mjs');
  const ctx = createExampleRuntime('components');
  const { runtime } = ctx;
  await runtime.start(ctx.manifestUrl);
  assert.equal(runtime.tree.attrs.title, 'Components');
  assert.equal(runtime.state.get('agree'), false);
  assert.equal(runtime.state.get('volume'), 30);
  assert.equal(runtime.state.get('progress'), 0);

  runtime.handleInput(runtime.idIndex.get('name'), 'Bob');
  runtime.handleInput(runtime.idIndex.get('bio'), 'hello');
  assert.equal(await runtime.dispatch(runtime.idIndex.get('sayHello'), 'click'), true);
  assert.equal(runtime.state.get('greeting'), 'Hello, Bob!');

  assert.equal(await runtime.handleChange(runtime.idIndex.get('agree'), true), true);
  assert.equal(runtime.state.get('selectionSummary'), 'Selection: agree=true, notify=false');

  assert.equal(await runtime.handleChange(runtime.idIndex.get('fruit'), 'cherry'), true);
  assert.equal(runtime.state.get('fruitEcho'), 'Fruit: cherry');

  assert.equal(await runtime.dispatch(runtime.idIndex.get('advanceProgress'), 'click'), true);
  assert.equal(runtime.state.get('progress'), 25);
  assert.equal(runtime.idIndex.get('upload').value, 25);

  assert.equal(await runtime.dispatch(runtime.idIndex.get('cell5'), 'click'), true);
  assert.equal(runtime.state.get('status'), 'Grid cell 5 clicked');

  // show / hide extra panel
  assert.equal(await runtime.dispatch(runtime.idIndex.get('toggleExtra'), 'click'), true);
  assert.equal(runtime.idIndex.get('extra').visible, false);
  assert.equal(await runtime.dispatch(runtime.idIndex.get('toggleExtra'), 'click'), true);
  assert.equal(runtime.idIndex.get('extra').visible, true);

  const spinner = findNodeByTag(runtime.tree, (n) => n.id === 'spinner');
  assert.equal(spinner.attrs.indeterminate, 'true');
  assert.equal(runtime.errors.length, 0);
});
