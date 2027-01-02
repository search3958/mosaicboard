import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

import { createRnHostRenderer } from '../renderer/rn/host.ts';
import { buildDescriptor, RN_SUPPORTED_TAGS, RN_HOST_LIMITS } from '../renderer/rn/rn-renderer.ts';
import { createExpoWrenEngine, adaptNativeBridge, isWrenEngineLike } from '../renderer/rn/wren-bridge.ts';
import { createMapLoader } from '../expo/src/map-loader.ts';
import { deriveTheme, DEFAULT_PRIMARY } from '../renderer/rn/theme.ts';
import { MosaicRuntime } from '../core/runtime.js';
import { Logger } from '../core/logger.js';
import { createHeadlessPlatform } from '../core/platform.js';
import { WrenEngine } from '../core/wren-engine.js';
import { COMPONENTS, validateUiTree, walkElements } from '../core/validator.js';
import { parseUi } from '../core/parser.js';

const here = path.dirname(fileURLToPath(import.meta.url));
const v6 = path.resolve(here, '..');
const demoRoot = path.join(v6, 'examples', 'expo-demo');
const wasmFile = path.join(v6, 'wren', 'dist', 'mosaicboard-wren.wasm');
const MANIFEST_URL = 'memory://expo-demo/manifest.json';

function loadDemoFiles() {
  const files = {};
  const walk = (dir, prefix = '') => {
    for (const entry of fs.readdirSync(dir, { withFileTypes: true }).sort((a, b) => a.name.localeCompare(b.name))) {
      if (entry.name.startsWith('.')) continue;
      const rel = prefix ? `${prefix}/${entry.name}` : entry.name;
      const full = path.join(dir, entry.name);
      if (entry.isDirectory()) walk(full, rel);
      else files[`memory://expo-demo/${rel}`] = fs.readFileSync(full, 'utf8');
    }
  };
  walk(demoRoot);
  return files;
}

function walkDescriptors(node, visit) {
  if (!node) return;
  visit(node);
  for (const child of node.children ?? []) walkDescriptors(child, visit);
}

function findAll(node, predicate) {
  const out = [];
  walkDescriptors(node, (desc) => { if (predicate(desc)) out.push(desc); });
  return out;
}

function collectTexts(node) {
  return findAll(node, (d) => d.type === 'Text').map((d) => d.text ?? '');
}

const tick = (ms = 10) => new Promise((resolve) => setTimeout(resolve, ms));

async function bootDemo(options = {}) {
  const host = createRnHostRenderer(options);
  const loader = createMapLoader(loadDemoFiles(), MANIFEST_URL);
  const engine = WrenEngine.fromBytes(fs.readFileSync(wasmFile));
  const runtime = new MosaicRuntime({
    loader,
    renderer: host,
    engine,
    logger: new Logger({ level: 'error' }),
    platform: createHeadlessPlatform(),
  });
  await runtime.start(MANIFEST_URL);
  return { host, runtime, engine };
}

test('boots the Kit example (manifest + .ui + logic.wren) on the RN host with real Wren', async () => {
  const { host } = await bootDemo();
  const snapshot = host.getSnapshot();
  assert.equal(snapshot.appName, 'Kit');
  assert.ok(snapshot.root);
  assert.equal(snapshot.root.type, 'View');
  assert.equal(snapshot.root.tag, 'window');
  assert.equal(snapshot.theme.primary, '#449966');

  const texts = collectTexts(snapshot.root);
  assert.ok(texts.includes('Inbox'));
  assert.ok(texts.includes('Command centre'));
  assert.ok(texts.includes('Counter'));
  assert.ok(texts.includes('Ready'), 'Wren constructor set the status text');

  const types = new Set(findAll(snapshot.root, () => true).map((d) => d.type));
  for (const primitive of ['View', 'Text', 'Pressable', 'ScrollView', 'TextInput', 'Select', 'Icon']) {
    assert.ok(types.has(primitive), `descriptor tree should contain ${primitive}`);
  }
  // The window content is a ScrollView and the root is a full-screen View.
  const content = snapshot.root.children[0];
  assert.equal(content.type, 'ScrollView');
  assert.equal(content.tag, 'window-content');
  assert.equal(content.props.hostScrollKey, 'window');
  // Theme tokens follow Material 3 Expressive derivation from #449966.
  assert.equal(snapshot.theme.surface, '#FFFFFF');
  assert.equal(snapshot.theme.onPrimary, '#FFFFFF');
  assert.equal(snapshot.theme.error, '#B3261E');
});

test('button press dispatches to Wren and re-renders bound text', async () => {
  const { host } = await bootDemo();
  const root = host.getSnapshot().root;
  const increment = findAll(root, (d) => d.type === 'Pressable' && d.tag === 'button' && d.props.accessibilityLabel === 'add');
  assert.equal(increment.length, 1, 'icon-only + button is found by accessibilityLabel');
  increment[0].props.onPress();
  const texts = collectTexts(host.getSnapshot().root);
  assert.ok(texts.includes('1'), 'counter bound text updated to 1');
  assert.ok(texts.includes('Incremented'), 'status bound text updated by Wren');
  // Pressing again keeps reconciling through a fresh snapshot.
  const incrementAgain = findAll(host.getSnapshot().root, (d) => d.type === 'Pressable' && d.tag === 'button' && d.props.accessibilityLabel === 'add');
  incrementAgain[0].props.onPress();
  assert.ok(collectTexts(host.getSnapshot().root).includes('2'));
});

test('TextInput onChangeText syncs bound state through runtime.handleInput', async () => {
  const { host } = await bootDemo();
  const findInput = () => findAll(host.getSnapshot().root, (d) => d.type === 'TextInput' && d.props.placeholder === 'Write something to keep');
  assert.equal(findInput().length, 1);
  assert.equal(findInput()[0].props.value, '');
  findInput()[0].props.onChangeText('hello wren');
  assert.equal(findInput()[0].props.value, 'hello wren');
  // Textarea (multiline) is mapped too.
  const area = findAll(host.getSnapshot().root, (d) => d.type === 'TextInput' && d.tag === 'textarea');
  assert.equal(area.length, 1);
  assert.equal(area[0].props.multiline, true);
  assert.equal(area[0].props.numberOfLines, 3);
});

test('Select change switches locale via Wren and re-localises the tree', async () => {
  const { host } = await bootDemo();
  const select = findAll(host.getSnapshot().root, (d) => d.type === 'Select');
  assert.equal(select.length, 1);
  assert.deepEqual(select[0].props.options.map((o) => o.value), ['en', 'ja']);
  assert.equal(select[0].props.value, 'en');
  select[0].props.onChange('ja');
  await tick();
  const texts = collectTexts(host.getSnapshot().root);
  assert.ok(texts.includes('コマンドセンター'), 'Japanese localisation applied through renderer.updateLocale');
  assert.ok(!texts.includes('Command centre'));
});

test('bottom sheet opens from Wren UI.show and closes via the scrim', async () => {
  const { host } = await bootDemo();
  assert.equal(findAll(host.getSnapshot().root, (d) => d.tag === 'bottom-sheet').length, 0, 'sheet starts hidden');
  const openSheet = findAll(host.getSnapshot().root, (d) => d.type === 'Pressable' && collectTexts(d).includes('Open sheet'));
  assert.equal(openSheet.length, 1);
  openSheet[0].props.onPress();
  const sheet = findAll(host.getSnapshot().root, (d) => d.tag === 'bottom-sheet');
  assert.equal(sheet.length, 1, 'sheet is rendered after UI.show');
  assert.ok(collectTexts(sheet[0]).includes('Quick actions'));
  const scrim = findAll(sheet[0], (d) => d.tag === 'bottom-sheet-scrim');
  assert.equal(scrim.length, 1);
  scrim[0].props.onPress();
  await tick();
  assert.equal(findAll(host.getSnapshot().root, (d) => d.tag === 'bottom-sheet').length, 0, 'scrim press closes the sheet via onChange');
});

test('UI.alert and UI.toast from Wren surface as RN overlays', async () => {
  const { host } = await bootDemo({ toastDurationMs: 5000 });
  const alertButton = findAll(host.getSnapshot().root, (d) => d.type === 'Pressable' && collectTexts(d).includes('Alert from here'));
  alertButton[0].props.onPress();
  assert.equal(host.getSnapshot().alert, 'Everything is saved.');
  host.dismissAlert();
  assert.equal(host.getSnapshot().alert, null);

  const toastButton = findAll(host.getSnapshot().root, (d) => d.type === 'Pressable' && collectTexts(d).includes('Toast with action'));
  toastButton[0].props.onPress();
  const toast = host.getSnapshot().toast;
  assert.equal(toast.message, 'Message archived');
  assert.ok(toast.action, 'action label is present');
  host.triggerToastAction();
  assert.equal(host.getSnapshot().toast, null);
  await tick();
  assert.ok(collectTexts(host.getSnapshot().root).includes('Archive undone'), 'toast action ran Wren undo()');
});

test('bottom nav navigates to the settings screen and runtime.back() restores main', async () => {
  const { host, runtime } = await bootDemo();
  const settingsItem = findAll(host.getSnapshot().root, (d) => d.tag === 'bottom-nav-item' && d.props.accessibilityLabel === 'Settings');
  assert.equal(settingsItem.length, 1);
  settingsItem[0].props.onPress();
  await tick(100);
  let texts = collectTexts(host.getSnapshot().root);
  assert.ok(texts.includes('Reached with an instant transition from the details screen, or a fullscreen one from the main toolbar and bottom nav.'), 'settings screen is mounted on the RN host');
  assert.ok(runtime.history.length >= 1);
  await runtime.back();
  await tick(100);
  texts = collectTexts(host.getSnapshot().root);
  assert.ok(texts.includes('Command centre'), 'back returns to the main screen');
});

test('scroll offsets are captured and restored through the host contract', async () => {
  const { host } = await bootDemo();
  host.reportScroll('window', 140);
  const captured = host.captureScroll();
  assert.equal(captured.window, 140);
  assert.ok(Array.isArray(captured.scrolls));
  const tokenBefore = host.getRestoreToken();
  host.restoreScroll(captured);
  assert.ok(host.getRestoreToken() > tokenBefore);
  assert.equal(host.takeScrollRestore('window'), 140);
  assert.equal(host.takeScrollRestore('window'), undefined, 'restore value is consumed once');
});

test('every mosaicboard component is mapped by the RN host', () => {
  const componentTags = Object.keys(COMPONENTS);
  for (const tag of componentTags) {
    assert.ok(RN_SUPPORTED_TAGS.includes(tag), `RN_SUPPORTED_TAGS is missing <${tag}>`);
  }
  assert.equal(RN_SUPPORTED_TAGS.length, componentTags.length);

  const node = (tag, attrs = {}, extra = {}) => ({
    type: 'element', tag, uid: `u-${tag}`, id: `id-${tag}`, attrs, children: [],
    value: '', visible: true, selected: false, disabled: false,
    handler: null, changeHandler: null, to: null, toggle: null, ...extra,
  });
  const child = (tag, attrs = {}, extra = {}) => node(tag, attrs, { uid: `u-${tag}-child`, id: `id-${tag}-child`, ...extra });

  const sample = {
    window: node('window', { title: 'Demo', transition: 'smooth' }, { children: [node('column', {}, { children: [node('text', {}, { value: 'Hello' })] })] }),
    column: node('column', { spacing: '8' }, { children: [node('text', {}, { value: 'Hello' })] }),
    row: node('row', { spacing: '8' }),
    scroll: node('scroll', { padding: '12' }),
    frame: node('frame', {}),
    card: node('card', {}),
    grid: node('grid', { columns: '2' }),
    divider: node('divider', {}),
    embed: node('embed', { screen: 'details' }, { children: [node('window', {}, { children: [node('text', {}, { value: 'Embedded' })] })] }),
    space: node('space', { height: '12' }),
    text: node('text', { size: '16' }, { value: 'Hello' }),
    badge: node('badge', {}, { value: 'New' }),
    image: node('image', { src: 'https://example.test/a.png' }),
    button: node('button', {}, { value: 'Run' }),
    'button-group': node('button-group', {}, { children: [child('button', {}, { value: 'One' })] }),
    chip: node('chip', {}, { value: 'Saved' }),
    input: node('input', { placeholder: 'Name' }, { value: 'abc' }),
    textarea: node('textarea', { rows: '3' }, { value: 'line' }),
    checkbox: node('checkbox', {}, { value: true }),
    switch: node('switch', {}, { value: false }),
    'radio-group': node('radio-group', {}, { value: 'a', children: [child('radio', { value: 'a' }, { value: 'A' })] }),
    radio: node('radio', { value: 'a' }, { value: 'A' }),
    slider: node('slider', { min: '0', max: '10' }, { value: 5 }),
    select: node('select', {}, { value: 'a', children: [child('option', { value: 'a' }, { value: 'A' })] }),
    option: node('option', { value: 'a' }, { value: 'A' }),
    progress: node('progress', { indeterminate: 'true' }),
    list: node('list', {}, { children: [child('list-item', { value: 'a' }, { value: 'Row A' })] }),
    'list-item': node('list-item', { value: 'a' }, { value: 'Row A' }),
    accordion: node('accordion', {}, { children: [child('accordion-item', { title: 'Section' }, { visible: true })] }),
    'accordion-item': node('accordion-item', { title: 'Section' }, { visible: true }),
    sidebar: node('sidebar', { open: 'true' }, { visible: true }),
    fab: node('fab', { icon: 'add' }),
    'fab-action': node('fab-action', { label: 'Action' }),
    tabs: node('tabs', {}, { value: 'a', children: [child('tab', { value: 'a' }, { value: 'A' })] }),
    tab: node('tab', { value: 'a' }, { value: 'A' }),
    toolbar: node('toolbar', { title: 'Bar' }),
    'bottom-sheet': node('bottom-sheet', { title: 'Sheet' }, { visible: true }),
    'bottom-nav': node('bottom-nav', {}, { value: 'a', children: [child('bottom-nav-item', { value: 'a', label: 'A' })] }),
    'bottom-nav-item': node('bottom-nav-item', { value: 'a', label: 'A' }),
    'chat-bubble': node('chat-bubble', {}, { value: 'Hi' }),
    icon: node('icon', { name: 'star' }),
  };

  const ctx = {
    theme: deriveTheme(DEFAULT_PRIMARY),
    callbacks: {},
    host: createRnHostRenderer(),
    depth: 0,
  };
  for (const tag of componentTags) {
    const input = sample[tag];
    assert.ok(input, `test sample missing for <${tag}>`);
    const desc = buildDescriptor(input, ctx);
    assert.ok(desc, `<${tag}> should produce a descriptor`);
    assert.equal(desc.tag, tag, `<${tag}> should map to its own descriptor`);
    assert.ok(['View', 'Text', 'TextInput', 'Pressable', 'ScrollView', 'Image', 'Switch', 'ActivityIndicator', 'Slider', 'Select', 'Progress', 'Icon'].includes(desc.type));
  }
  // Spot checks on the mapping.
  assert.equal(buildDescriptor(sample.button, ctx).type, 'Pressable');
  assert.equal(buildDescriptor(sample.input, ctx).type, 'TextInput');
  assert.equal(buildDescriptor(sample.select, ctx).type, 'Select');
  assert.equal(buildDescriptor(sample.list, ctx).children[0].type, 'Pressable');
  assert.equal(buildDescriptor(sample.progress, ctx).type, 'Progress');
  assert.equal(buildDescriptor(sample.icon, ctx).type, 'Icon');
  assert.equal(buildDescriptor(sample['bottom-nav'], ctx).children.length, 1);
  assert.ok(Object.keys(RN_HOST_LIMITS).length >= 4);
});

test('RN host also parses and renders a real multi-screen .ui app without DOM globals', () => {
  const manifest = JSON.parse(fs.readFileSync(path.join(demoRoot, 'manifest.json'), 'utf8'));
  assert.equal(manifest.transition, 'smooth');
  for (const rel of ['app/main.ui', 'app/details.ui', 'app/settings.ui']) {
    const source = fs.readFileSync(path.join(demoRoot, rel), 'utf8');
    const root = parseUi(source, { file: rel });
    validateUiTree(root, { file: rel });
    let count = 0;
    walkElements(root, () => { count += 1; });
    assert.ok(count > 3, `${rel} should contain elements`);
  }
});

test('wren bridge: adapts a native bridge and picks wasm when WebAssembly exists', async () => {
  const calls = [];
  let appClass = 'App';
  const native = {
    started: true,
    init: () => calls.push('init'),
    attachUi: (ui) => calls.push('attachUi'),
    interpret: (module, source, label) => calls.push(`interpret:${module}:${label}`),
    hasVariable: (module, name) => name === 'App',
    instantiate: (className) => { appClass = className; calls.push(`instantiate:${className}`); },
    hasMethod: (className, signature) => className === appClass && signature.startsWith('bump'),
    callApp: (name) => calls.push(`callApp:${name}`),
    callAppWithString: (name, arg) => calls.push(`callAppWithString:${name}:${arg}`),
    shutdown: () => calls.push('shutdown'),
  };
  const adapted = adaptNativeBridge(native);
  assert.equal(isWrenEngineLike(adapted), true);
  assert.equal(adapted.started, true);
  adapted.init();
  adapted.instantiate('App');
  assert.equal(adapted.hasAppMethod('bump()'), true);
  adapted.callApp('bump');
  adapted.callAppWithString('bump', 'x');
  assert.deepEqual(calls, [
    'init', 'instantiate:App', 'callApp:bump', 'callAppWithString:bump:x',
  ]);

  const viaBridge = await createExpoWrenEngine({ nativeBridge: native });
  assert.equal(isWrenEngineLike(viaBridge), true);
  const viaWasm = await createExpoWrenEngine({ wasmBytes: fs.readFileSync(wasmFile) });
  assert.equal(isWrenEngineLike(viaWasm), true);
  await assert.rejects(() => createExpoWrenEngine({}), /wasmUrl, wasmBytes or a nativeBridge/);
});

test('theme.ts mirrors the Web Material 3 derivation', () => {
  const theme = deriveTheme(DEFAULT_PRIMARY);
  assert.equal(theme.primary, '#449966');
  assert.equal(theme.surface, '#FFFFFF');
  assert.equal(theme.primaryContainer, deriveTheme(DEFAULT_PRIMARY).primaryContainer);
  assert.notEqual(deriveTheme('#1A73E8').primary, theme.primary);
  assert.equal(deriveTheme('#1A73E8').primary, '#1A73E8');
});
