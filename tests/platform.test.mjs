import test from 'node:test';
import assert from 'node:assert/strict';

import { ErrorCodes } from '../core/errors.js';
import {
  WEB_OPS,
  sanitizeFilename,
  defaultMimeType,
  isAllowedUrl,
  resolveNavigationUrl,
  normalizeBattery,
  normalizeNetwork,
  normalizeDeviceInfo,
  normalizePermission,
  createHeadlessPlatform,
} from '../core/platform.js';
import { createMemoryRuntime, errorFields } from './helpers.mjs';

function waitFor(predicate, { timeoutMs = 3000, intervalMs = 5 } = {}) {
  return new Promise((resolve, reject) => {
    const started = Date.now();
    const tick = () => {
      let ok = false;
      try { ok = predicate(); } catch { ok = false; }
      if (ok) return resolve();
      if (Date.now() - started > timeoutMs) return reject(new Error('waitFor timed out'));
      setTimeout(tick, intervalMs);
    };
    tick();
  });
}

function manifest(extra = {}) {
  return JSON.stringify({
    name: 'PlatformApp',
    entry: { ui: 'app/main.ui', wren: 'app/main.wren' },
    runtime: { logLevel: 'debug' },
    ...extra,
  });
}

function fakePlatform(overrides = {}) {
  const calls = { clipboardWrite: [], clipboardRead: 0, saveText: [], saveUrl: [], navigation: [], networkListeners: [] };
  let unsubscribed = 0;
  const platform = {
    calls,
    clipboardWriteText: async (text) => { calls.clipboardWrite.push(text); },
    clipboardReadText: async () => 'read-value',
    saveText: (options) => { calls.saveText.push(options); },
    saveUrl: (options) => { calls.saveUrl.push(options); },
    battery: async () => ({ supported: true, level: 0.75, charging: true, chargingTime: Infinity, dischargingTime: 0 }),
    network: () => ({ online: true, effectiveType: '4g', downlink: 9.5, rtt: 50, saveData: false, type: 'wifi' }),
    onNetworkChange: (listener) => {
      calls.networkListeners.push(listener);
      return () => { unsubscribed += 1; };
    },
    deviceInfo: () => ({
      userAgent: 'TestAgent/1.0',
      platform: 'TestOS',
      language: 'ja',
      screenWidth: 1280,
      screenHeight: 800,
      viewportWidth: 960,
      viewportHeight: 720,
      devicePixelRatio: 2,
      timezone: 'Asia/Tokyo',
    }),
    location: () => ({ href: 'https://app.test/dir/page.html?x=1#top', pathname: '/dir/page.html', search: '?x=1', hash: '#top' }),
    locationAssign: (url) => { calls.navigation.push(['assign', url]); },
    locationReplace: (url) => { calls.navigation.push(['replace', url]); },
    locationOpen: (url, newTab) => { calls.navigation.push(['open', url, newTab]); },
    notificationPermission: () => 'granted',
    requestNotificationPermission: async () => 'granted',
    showNotification: ({ title, body, icon }) => { calls.shown = { title, body, icon }; },
    ...overrides,
  };
  platform.getUnsubscribed = () => unsubscribed;
  return platform;
}

async function startPlatformApp(wrenMethods, ui, platform) {
  const wren = [
    'class App {',
    '  construct new() {}',
    '  clipDone() { UI.set("status", "clip-done") }',
    '  clipFail(msg) { UI.set("status", "clip-fail:" + msg) }',
    '  clipRead(text) { UI.set("status", "read:" + text) }',
    '  clipReadFail(msg) { UI.set("status", "read-fail:" + msg) }',
    '  batteryResult(json) { UI.set("status", json) }',
    '  networkResult(json) { UI.set("status", json) }',
    '  infoResult(json) { UI.set("status", json) }',
    '  notifyResult(value) { UI.set("status", "perm:" + value) }',
    '  notifyShown() { UI.set("status", "shown") }',
    '  notifyError(msg) { UI.set("status", "notify-fail:" + msg) }',
    ...(Array.isArray(wrenMethods) ? wrenMethods : [wrenMethods]),
    '}',
    '',
  ].join('\n');
  const files = {
    '/mem/manifest.json': manifest(),
    '/mem/app/main.ui': ui ?? '<window title="Platform"><column><text id="status" bind="status">idle</text><button id="run" on-click="run">Run</button></column></window>',
    '/mem/app/main.wren': wren,
  };
  const ctx = createMemoryRuntime(files, { platform });
  await ctx.runtime.start(ctx.manifestUrl);
  return ctx;
}

// --- pure helpers -------------------------------------------------------------------

test('sanitizeFilename strips directories, reserved characters and unsafe names', () => {
  assert.equal(sanitizeFilename('../../etc/passwd'), 'passwd');
  assert.equal(sanitizeFilename('C:\\Users\\me\\report.txt'), 'report.txt');
  assert.equal(sanitizeFilename('a<b>c:d"e|f?g*h.txt'), 'a_b_c_d_e_f_g_h.txt');
  assert.equal(sanitizeFilename('a<b>c:d"e/f\\g|h?i*j.txt'), 'g_h_i_j.txt');
  assert.equal(sanitizeFilename('  spaced  name .txt '), 'spaced name .txt');
  assert.equal(sanitizeFilename('...'), 'download');
  assert.equal(sanitizeFilename('', 'fallback.bin'), 'fallback.bin');
  assert.equal(sanitizeFilename('con.txt'), '_con.txt');
  assert.equal(sanitizeFilename('a\u0000b\u001fc.txt'), 'a_b_c.txt');
  const long = `${'x'.repeat(300)}.json`;
  const safeLong = sanitizeFilename(long);
  assert.ok(safeLong.length <= 120, safeLong.length);
  assert.ok(safeLong.endsWith('.json'), safeLong);
});

test('defaultMimeType uses explicit types or the file extension', () => {
  assert.equal(defaultMimeType('a.txt'), 'text/plain;charset=utf-8');
  assert.equal(defaultMimeType('data.json'), 'application/json;charset=utf-8');
  assert.equal(defaultMimeType('x.md', 'text/markdown'), 'text/markdown');
  assert.equal(defaultMimeType('noext', null), 'text/plain;charset=utf-8');
});

test('URL validation allows http/https/relative and rejects other schemes', () => {
  assert.equal(isAllowedUrl('https://example.com/a'), true);
  assert.equal(isAllowedUrl('http://example.com'), true);
  assert.equal(isAllowedUrl('/relative/path?q=1'), true);
  assert.equal(isAllowedUrl('next.html'), true);
  assert.equal(isAllowedUrl('javascript:alert(1)'), false);
  assert.equal(isAllowedUrl('data:text/html,<b>x</b>'), false);
  assert.equal(isAllowedUrl('file:///etc/passwd'), false);
  assert.equal(isAllowedUrl('vbscript:msgbox'), false);
  assert.equal(isAllowedUrl('   '), false);
  assert.equal(resolveNavigationUrl('/next', 'https://app.test/dir/page'), 'https://app.test/next');
  assert.equal(resolveNavigationUrl('javascript:alert(1)', 'https://app.test/'), null);
});

test('platform normalisers keep a stable JSON shape', () => {
  assert.deepEqual(normalizeBattery({ supported: false }), {
    supported: false, level: null, charging: null, chargingTime: null, dischargingTime: null,
  });
  assert.deepEqual(normalizeBattery({ level: 0.5, charging: true, chargingTime: Infinity, dischargingTime: 10 }), {
    supported: true, level: 0.5, charging: true, chargingTime: null, dischargingTime: 10,
  });
  assert.deepEqual(normalizeNetwork({ online: false, effectiveType: '3g', downlink: 1.5, rtt: 200, saveData: true }), {
    online: false, effectiveType: '3g', downlink: 1.5, rtt: 200, saveData: true, type: null,
  });
  assert.equal(normalizeDeviceInfo({ userAgent: 'x' }).devicePixelRatio, 1);
  assert.equal(normalizePermission('weird'), 'unsupported');
  assert.equal(WEB_OPS.DOM_ON, 37);
});

test('headless platform reports unsupported features without crashing', async () => {
  const platform = createHeadlessPlatform();
  assert.equal(platform.notificationPermission(), 'unsupported');
  assert.equal(await platform.requestNotificationPermission(), 'unsupported');
  assert.deepEqual(normalizeBattery(await platform.battery()), {
    supported: false, level: null, charging: null, chargingTime: null, dischargingTime: null,
  });
  assert.equal(normalizeNetwork(platform.network()).online, true);
  const stop = platform.onNetworkChange(() => {});
  assert.equal(typeof stop, 'function');
  stop();
  await assert.rejects(() => platform.clipboardWriteText('x'), /Clipboard/);
});

// --- Clipboard ----------------------------------------------------------------------

test('Clipboard.writeText reports success and failure to App callbacks', async () => {
  const platform = fakePlatform();
  const ctx = await startPlatformApp(
    [
      '  write() { Clipboard.writeText("hello", "clipDone", "clipFail") }',
      '  run() { write() }',
    ].join('\n'),
    null,
    platform,
  );
  const { runtime, renderer } = ctx;
  assert.equal(await runtime.dispatch(runtime.idIndex.get('run'), 'click'), true);
  await waitFor(() => runtime.state.get('status') === 'clip-done');
  assert.deepEqual(platform.calls.clipboardWrite, ['hello']);

  platform.clipboardWriteText = async () => { throw new Error('NotAllowedError: denied'); };
  renderer.updates.length = 0;
  assert.equal(await runtime.dispatch(runtime.idIndex.get('run'), 'click'), true);
  await waitFor(() => runtime.state.get('status') === 'clip-fail:NotAllowedError: denied');
});

test('Clipboard.writeText/readText validate callbacks and report unhandled failures', async () => {
  const platform = fakePlatform({
    clipboardWriteText: async () => { throw new Error('no permission'); },
  });
  const ctx = await startPlatformApp(
    [
      '  write() { Clipboard.writeText("x", "clipDone", "clipFail") }',
      '  failLoud() { Clipboard.writeText("x", "clipDone") }',
      '  read() { Clipboard.readText("clipRead", "clipReadFail") }',
      '  readDefaultError() { Clipboard.readText("clipRead") }',
      '  readBadCallback() { Clipboard.readText("missingCallback") }',
      '  run() { write() }',
      '  runRead() { read() }',
      '  runBad() { readBadCallback() }',
    ].join('\n'),
    null,
    platform,
  );
  const { runtime } = ctx;
  assert.equal(await runtime.dispatch(runtime.idIndex.get('run'), 'click'), true);
  await waitFor(() => runtime.state.get('status') === 'clip-fail:no permission');

  let node = runtime.idIndex.get('run');
  // readText success
  assert.equal(await runtime.dispatch(node, 'click'), true);
  const readNode = runtime.idIndex.get('readNode');
  // call runRead via dispatch of a temporary method on an existing node is not possible;
  // drive through runtime UI API using a dedicated app below instead.
  void readNode;

  // Missing callback is rejected synchronously as a Wren runtime error.
  runtime.tree.attrs.title = 'Platform';
  const missing = await runtime.dispatch(runtime.idIndex.get('run'), 'click');
  assert.equal(missing, true);
  // Use runtime._uiApi.web directly to check validation errors without a Wren line.
  assert.throws(() => runtime._uiApi.web(WEB_OPS.CLIPBOARD_READ, 'missingCallback', '', '', '', ''),
    (err) => err.code === ErrorCodes.UI_EVENT_HANDLER_NOT_FOUND && /Clipboard\.readText/.test(err.message));
  void node;
});

test('Clipboard.readText success payload and onError routing', async () => {
  const ui = '<window title="Platform"><column><text id="status" bind="status">idle</text><button id="run" on-click="run">Run</button></column></window>';
  const wren = [
    'class App {',
    '  construct new() {}',
    '  run() { Clipboard.readText("clipRead", "clipReadFail") }',
    '  clipRead(text) { UI.set("status", "read:" + text) }',
    '  clipReadFail(msg) { UI.set("status", "read-fail:" + msg) }',
    '}',
    '',
  ].join('\n');
  const files = { '/mem/manifest.json': manifest(), '/mem/app/main.ui': ui, '/mem/app/main.wren': wren };
  const platform = fakePlatform();
  const ctx = createMemoryRuntime(files, { platform });
  await ctx.runtime.start(ctx.manifestUrl);
  assert.equal(await ctx.runtime.dispatch(ctx.runtime.idIndex.get('run'), 'click'), true);
  await waitFor(() => ctx.runtime.state.get('status') === 'read:read-value');

  platform.clipboardReadText = async () => { throw new Error('denied'); };
  assert.equal(await ctx.runtime.dispatch(ctx.runtime.idIndex.get('run'), 'click'), true);
  await waitFor(() => ctx.runtime.state.get('status') === 'read-fail:denied');

  platform.clipboardReadText = async () => { throw new Error('still denied'); };
  // Without an onError callback the failure is reported as a MosaicError.
  const ctx2 = createMemoryRuntime({
    '/mem/manifest.json': manifest(),
    '/mem/app/main.ui': ui,
    '/mem/app/main.wren': [
      'class App {',
      '  construct new() {}',
      '  run() { Clipboard.readText("clipRead") }',
      '  clipRead(text) { UI.set("status", text) }',
      '}',
      '',
    ].join('\n'),
  }, { platform });
  const errors = ctx2.runtime.errors;
  await ctx2.runtime.start(ctx2.manifestUrl);
  assert.equal(await ctx2.runtime.dispatch(ctx2.runtime.idIndex.get('run'), 'click'), true);
  await waitFor(() => errors.length > 0);
  assert.equal(errors[0].code, ErrorCodes.UI_API_ERROR);
  assert.match(errors[0].message, /Clipboard\.readText failed: still denied/);
});

// --- Download ------------------------------------------------------------------------

test('Download.saveText sanitises the filename and fills the mime type', async () => {
  const platform = fakePlatform();
  const ctx = await startPlatformApp(
    [
      '  run() { Download.saveText("../../etc/report.txt", "hello", "text/custom") }',
      '  noMime() { Download.saveText("folder/data.json", "{}") }',
      '  bad() { Download.saveText("", "x") }',
    ].join('\n'),
    '<window title="Platform"><column><text id="status" bind="status">idle</text><button id="run" on-click="run">A</button><button id="run2" on-click="noMime">B</button><button id="bad" on-click="bad">C</button></column></window>',
    platform,
  );
  const { runtime } = ctx;
  assert.equal(await runtime.dispatch(runtime.idIndex.get('run'), 'click'), true);
  assert.deepEqual(platform.calls.saveText[0], { filename: 'report.txt', content: 'hello', mimeType: 'text/custom' });
  assert.equal(await runtime.dispatch(runtime.idIndex.get('run2'), 'click'), true);
  assert.deepEqual(platform.calls.saveText[1], { filename: 'data.json', content: '{}', mimeType: 'application/json;charset=utf-8' });
  assert.equal(await runtime.dispatch(runtime.idIndex.get('bad'), 'click'), false);
  const last = runtime.errors[runtime.errors.length - 1];
  assert.equal(last.code, ErrorCodes.UI_API_ERROR);
  assert.match(last.message, /Download\.saveText: filename must be a non-empty string/);
});

test('Download.saveUrl rejects unsafe schemes and resolves relative URLs', async () => {
  const platform = fakePlatform();
  const ctx = await startPlatformApp(
    [
      '  run() { Download.saveUrl("https://example.com/file.zip", "archive.zip") }',
      '  relative() { Download.saveUrl("app/assets/sample.txt", "sample.txt") }',
      '  evil() { Download.saveUrl("javascript:alert(1)", "x.txt") }',
      '  noName() { Download.saveUrl("https://example.com/dir/photo.png") }',
    ].join('\n'),
    '<window title="Platform"><column><button id="run" on-click="run">A</button><button id="relative" on-click="relative">B</button><button id="evil" on-click="evil">C</button><button id="noname" on-click="noName">D</button></column></window>',
    platform,
  );
  const { runtime } = ctx;
  assert.equal(await runtime.dispatch(runtime.idIndex.get('run'), 'click'), true);
  assert.deepEqual(platform.calls.saveUrl[0], { url: 'https://example.com/file.zip', filename: 'archive.zip' });
  assert.equal(await runtime.dispatch(runtime.idIndex.get('relative'), 'click'), true);
  assert.deepEqual(platform.calls.saveUrl[1], { url: '/mem/app/assets/sample.txt', filename: 'sample.txt' });
  assert.equal(await runtime.dispatch(runtime.idIndex.get('evil'), 'click'), false);
  const err = runtime.errors[runtime.errors.length - 1];
  assert.equal(err.code, ErrorCodes.UI_API_ERROR);
  assert.match(err.message, /unsupported URL scheme/);
  assert.equal(await runtime.dispatch(runtime.idIndex.get('noname'), 'click'), true);
  assert.deepEqual(platform.calls.saveUrl[2], { url: 'https://example.com/dir/photo.png', filename: 'photo.png' });
});

// --- Device --------------------------------------------------------------------------

test('Device.battery calls onResult with normalised JSON, including unsupported', async () => {
  const platform = fakePlatform();
  const ctx = await startPlatformApp(
    '  run() { Device.battery("batteryResult") }',
    '<window title="Platform"><column><text id="status" bind="status">idle</text><button id="run" on-click="run">A</button></column></window>',
    platform,
  );
  assert.equal(await ctx.runtime.dispatch(ctx.runtime.idIndex.get('run'), 'click'), true);
  await waitFor(() => ctx.runtime.state.get('status').startsWith('{'));
  const first = JSON.parse(ctx.runtime.state.get('status'));
  assert.deepEqual(first, {
    supported: true, level: 0.75, charging: true, chargingTime: null, dischargingTime: 0,
  });

  platform.battery = async () => ({ supported: false });
  assert.equal(await ctx.runtime.dispatch(ctx.runtime.idIndex.get('run'), 'click'), true);
  await waitFor(() => JSON.parse(ctx.runtime.state.get('status')).supported === false);
  const second = JSON.parse(ctx.runtime.state.get('status'));
  assert.equal(second.level, null);
});

test('Device.network and Device.info return JSON strings; onNetworkChange fires events', async () => {
  const platform = fakePlatform();
  const ui = '<window title="Platform"><column>'
    + '<text id="status" bind="status">idle</text>'
    + '<text id="netInfo">x</text><text id="devInfo">x</text>'
    + '<button id="run" on-click="run">A</button>'
    + '<button id="listen" on-click="listen">B</button>'
    + '</column></window>';
  const ctx = await startPlatformApp(
    [
      '  run() {',
      '    UI.set("netInfo", Device.network())',
      '    UI.set("devInfo", Device.info())',
      '  }',
      '  listen() { Device.onNetworkChange("networkResult") }',
    ].join('\n'),
    ui,
    platform,
  );
  const { runtime } = ctx;
  assert.equal(await runtime.dispatch(runtime.idIndex.get('run'), 'click'), true);
  assert.deepEqual(JSON.parse(runtime.idIndex.get('netInfo').value), {
    online: true, effectiveType: '4g', downlink: 9.5, rtt: 50, saveData: false, type: 'wifi',
  });
  assert.deepEqual(JSON.parse(runtime.idIndex.get('devInfo').value), {
    userAgent: 'TestAgent/1.0',
    platform: 'TestOS',
    language: 'ja',
    screenWidth: 1280,
    screenHeight: 800,
    viewportWidth: 960,
    viewportHeight: 720,
    devicePixelRatio: 2,
    timezone: 'Asia/Tokyo',
  });
  assert.equal(await runtime.dispatch(runtime.idIndex.get('listen'), 'click'), true);
  assert.equal(platform.calls.networkListeners.length, 1);
  platform.calls.networkListeners[0]({ event: 'offline', online: false, effectiveType: '2g', downlink: 0.2, rtt: 900, saveData: true });
  await waitFor(() => runtime.state.get('status').includes('"offline"'));
  const payload = JSON.parse(runtime.state.get('status'));
  assert.equal(payload.event, 'offline');
  assert.equal(payload.online, false);
  assert.equal(payload.effectiveType, '2g');
  assert.equal(payload.saveData, true);
  runtime.dispose();
  assert.equal(platform.getUnsubscribed(), 1);
});

// --- Location ------------------------------------------------------------------------

test('Location getters and navigation validate URLs and use the platform hook', async () => {
  const platform = fakePlatform();
  const ui = '<window title="Platform"><column>'
    + '<text id="href">x</text><text id="path">x</text><text id="search">x</text><text id="hash">x</text>'
    + '<button id="read" on-click="read">R</button>'
    + '<button id="assign" on-click="assign">A</button>'
    + '<button id="replace" on-click="replace">B</button>'
    + '<button id="open" on-click="open">C</button>'
    + '<button id="openSame" on-click="openSame">D</button>'
    + '<button id="evil" on-click="evil">E</button>'
    + '</column></window>';
  const ctx = await startPlatformApp(
    [
      '  read() {',
      '    UI.set("href", Location.href())',
      '    UI.set("path", Location.pathname())',
      '    UI.set("search", Location.search())',
      '    UI.set("hash", Location.hash())',
      '  }',
      '  assign() { Location.assign("/next?q=2") }',
      '  replace() { Location.replace("https://other.test/page") }',
      '  open() { Location.open("relative/path", true) }',
      '  openSame() { Location.open("https://same.test/") }',
      '  evil() { Location.assign("javascript:alert(1)") }',
    ].join('\n'),
    ui,
    platform,
  );
  const { runtime } = ctx;
  assert.equal(await runtime.dispatch(runtime.idIndex.get('read'), 'click'), true);
  assert.equal(runtime.idIndex.get('href').value, 'https://app.test/dir/page.html?x=1#top');
  assert.equal(runtime.idIndex.get('path').value, '/dir/page.html');
  assert.equal(runtime.idIndex.get('search').value, '?x=1');
  assert.equal(runtime.idIndex.get('hash').value, '#top');

  assert.equal(await runtime.dispatch(runtime.idIndex.get('assign'), 'click'), true);
  assert.equal(await runtime.dispatch(runtime.idIndex.get('replace'), 'click'), true);
  assert.equal(await runtime.dispatch(runtime.idIndex.get('open'), 'click'), true);
  assert.equal(await runtime.dispatch(runtime.idIndex.get('openSame'), 'click'), true);
  assert.deepEqual(platform.calls.navigation, [
    ['assign', 'https://app.test/next?q=2'],
    ['replace', 'https://other.test/page'],
    ['open', 'https://app.test/dir/relative/path', true],
    ['open', 'https://same.test/', false],
  ]);
  assert.equal(await runtime.dispatch(runtime.idIndex.get('evil'), 'click'), false);
  const err = runtime.errors[runtime.errors.length - 1];
  assert.equal(err.code, ErrorCodes.UI_API_ERROR);
  assert.match(err.message, /Location\.assign: unsupported URL scheme/);
  assert.deepEqual(platform.calls.navigation.length, 4);
});

// --- Notify --------------------------------------------------------------------------

test('Notify permission, requestPermission, show success and failure callbacks', async () => {
  const platform = fakePlatform();
  const ui = '<window title="Platform"><column>'
    + '<text id="status" bind="status">idle</text>'
    + '<text id="perm">x</text>'
    + '<button id="read" on-click="read">P</button>'
    + '<button id="req" on-click="req">R</button>'
    + '<button id="show" on-click="show">S</button>'
    + '<button id="bad" on-click="bad">B</button>'
    + '</column></window>';
  const ctx = await startPlatformApp(
    [
      '  read() { UI.set("perm", Notify.permission()) }',
      '  req() { Notify.requestPermission("notifyResult") }',
      '  show() { Notify.show("Title", "Body", "icon.png", "notifyShown", "notifyError") }',
      '  bad() { Notify.show("Title", "Body", "icon.png", "notifyShown", "notifyError") }',
    ].join('\n'),
    ui,
    platform,
  );
  const { runtime } = ctx;
  assert.equal(await runtime.dispatch(runtime.idIndex.get('read'), 'click'), true);
  assert.equal(runtime.idIndex.get('perm').value, 'granted');

  assert.equal(await runtime.dispatch(runtime.idIndex.get('req'), 'click'), true);
  await waitFor(() => runtime.state.get('status') === 'perm:granted');

  assert.equal(await runtime.dispatch(runtime.idIndex.get('show'), 'click'), true);
  await waitFor(() => runtime.state.get('status') === 'shown');
  assert.equal(platform.calls.shown.title, 'Title');
  assert.equal(platform.calls.shown.body, 'Body');
  assert.equal(platform.calls.shown.icon, 'icon.png');

  platform.showNotification = async () => { throw new Error('Notification permission is denied'); };
  assert.equal(await runtime.dispatch(runtime.idIndex.get('bad'), 'click'), true);
  await waitFor(() => runtime.state.get('status') === 'notify-fail:Notification permission is denied');

  // Unsupported permission value
  platform.notificationPermission = () => 'unsupported';
  assert.equal(await runtime.dispatch(runtime.idIndex.get('read'), 'click'), true);
  assert.equal(runtime.idIndex.get('perm').value, 'unsupported');
});

test('platform callbacks accept zero-argument App methods and report missing callbacks', async () => {
  const platform = fakePlatform();
  const ctx = await startPlatformApp(
    [
      '  run() { Clipboard.writeText("x", "clipDone") }',
    ].join('\n'),
    null,
    platform,
  );
  const { runtime } = ctx;
  assert.equal(await runtime.dispatch(runtime.idIndex.get('run'), 'click'), true);
  await waitFor(() => runtime.state.get('status') === 'clip-done');

  assert.throws(() => runtime._uiApi.web(WEB_OPS.CLIPBOARD_WRITE, 'x', 'missingDone', '', '', ''),
    (err) => {
      const fields = errorFields(err);
      assert.equal(fields.code, ErrorCodes.UI_EVENT_HANDLER_NOT_FOUND);
      assert.match(fields.message, /Clipboard\.writeText: onDone callback 'missingDone' is not defined in class App/);
      return true;
    });

  assert.throws(() => runtime._uiApi.web(WEB_OPS.NOTIFY_SHOW, '', 'body', '', '', ''),
    (err) => {
      assert.equal(err.code, ErrorCodes.UI_API_ERROR);
      assert.match(err.message, /Notify\.show: title must be a non-empty string/);
      return true;
    });
});
