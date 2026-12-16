import test from 'node:test';
import assert from 'node:assert/strict';
import http from 'node:http';

import { WrenEngine, UI_PRELUDE } from '../core/wren-engine.js';
import { MosaicError, ErrorCodes } from '../core/errors.js';
import {
  WASM_BYTES,
  createMemoryRuntime,
  createExampleRuntime,
  errorFields,
} from './helpers.mjs';

function waitFor(predicate, { timeoutMs = 3000, intervalMs = 10 } = {}) {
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

function startTestServer() {
  const server = http.createServer((req, res) => {
    const url = new URL(req.url, 'http://localhost');
    if (url.pathname === '/time') {
      setTimeout(() => {
        res.writeHead(200, { 'Content-Type': 'application/json; charset=utf-8' });
        res.end(JSON.stringify({
          dateTime: '2026-12-16T20:32:17',
          timeZone: url.searchParams.get('timeZone') || 'Asia/Tokyo',
        }));
      }, 15);
      return;
    }
    if (url.pathname === '/notfound') {
      res.writeHead(404, { 'Content-Type': 'text/plain; charset=utf-8' });
      res.end('not found');
      return;
    }
    res.writeHead(200, { 'Content-Type': 'text/plain; charset=utf-8' });
    res.end('ok');
  });
  return new Promise((resolve) => {
    server.listen(0, '127.0.0.1', () => {
      const { port } = server.address();
      resolve({ server, base: `http://127.0.0.1:${port}` });
    });
  });
}

// --- Wren engine level --------------------------------------------------------------

test('Wren engine forwards UI.back / UI.canBack / HTTP.get to the host', () => {
  const calls = [];
  const engine = WrenEngine.fromBytes(WASM_BYTES, {});
  engine.attachUi({
    set: () => {},
    get: () => '',
    show: () => {},
    hide: () => {},
    navigate: () => {},
    alert: () => {},
    log: () => {},
    back: () => calls.push(['back']),
    canBack: () => true,
    http: (url, ok, err) => calls.push(['http', url, ok, err]),
  });
  engine.init();
  engine.interpret('main', UI_PRELUDE, 'UI prelude');
  engine.interpret('main', [
    'class App {',
    '  construct new() {}',
    '  run() {',
    '    System.print(UI.canBack())',
    '    UI.back()',
    '    HTTP.get("http://example.test/a", "onA")',
    '    HTTP.get("http://example.test/b", "onB", "onErr")',
    '  }',
    '  cb(text) {',
    '    UI.log("cb:" + text)',
    '  }',
    '}',
  ].join('\n'), 'app/main.wren');
  engine.instantiate('App', 'app/main.wren');
  const outputs = [];
  engine.onOutput = (line) => outputs.push(line);
  engine.callApp('run', 'app/main.wren');
  assert.deepEqual(outputs, ['true']);
  assert.deepEqual(calls, [
    ['back'],
    ['http', 'http://example.test/a', 'onA', ''],
    ['http', 'http://example.test/b', 'onB', 'onErr'],
  ]);
});

test('Wren engine calls one-argument App callbacks with a string', () => {
  const logs = [];
  const engine = WrenEngine.fromBytes(WASM_BYTES, {});
  engine.attachUi({
    set: (id) => {
      if (id === 'missing') throw new MosaicError(ErrorCodes.UI_ELEMENT_NOT_FOUND, "UI.set: no element or state named 'missing'");
    },
    get: () => '', show: () => {}, hide: () => {}, navigate: () => {},
    alert: () => {}, log: (m) => logs.push(m), back: () => {}, canBack: () => false, http: () => {},
  });
  engine.init();
  engine.interpret('main', UI_PRELUDE, 'UI prelude');
  engine.interpret('main', [
    'class App {',
    '  construct new() {}',
    '  onBody(body) { UI.log("got:" + body) }',
    '  boom(body) { UI.set("missing", body) }',
    '}',
  ].join('\n'), 'app/main.wren');
  engine.instantiate('App', 'app/main.wren');
  engine.callAppWithString('onBody', '{"ok":true}', 'app/main.wren');
  assert.deepEqual(logs, ['got:{"ok":true}']);
  assert.throws(() => engine.callAppWithString('boom', 'x', 'app/main.wren'), (err) => {
    const fields = errorFields(err);
    assert.equal(fields.code, ErrorCodes.UI_ELEMENT_NOT_FOUND);
    assert.equal(fields.file, 'app/main.wren');
    assert.equal(fields.line, 4);
    return true;
  });
});

// --- Runtime HTTP -------------------------------------------------------------------

function httpAppFiles(base) {
  return {
    '/mem/manifest.json': JSON.stringify({
      name: 'HttpApp',
      entry: { ui: 'app/main.ui', wren: 'app/main.wren' },
      screens: { second: 'app/second.ui' },
    }),
    '/mem/app/main.ui': `<window title="Http">
  <column>
    <text id="status" bind="status">Ready</text>
    <text id="result" bind="result">-</text>
    <button id="fetchTime" on-click="fetchTime">time</button>
    <button id="fetchFail" on-click="fetchFail">fail</button>
    <button id="fetchFailReport" on-click="fetchFailReport">failReport</button>
    <button id="fetchExplode" on-click="fetchExplode">explode</button>
    <button id="fetchAndGo" on-click="fetchAndGo">andGo</button>
    <button id="badHandler" on-click="badHandler">badHandler</button>
    <button id="badUrl" on-click="badUrl">badUrl</button>
  </column>
</window>`,
    '/mem/app/second.ui': '<window title="Second"><column><text>Second screen</text></column></window>',
    '/mem/app/main.wren': [
      'class App {',
      '  construct new() { UI.set("status", "Ready") }',
      `  fetchTime() { HTTP.get("${base}/time?timeZone=Asia/Tokyo", "onTime", "onError") }`,
      `  fetchFail() { HTTP.get("${base}/notfound", "onTime", "onError") }`,
      `  fetchFailReport() { HTTP.get("${base}/notfound", "onTime") }`,
      `  fetchExplode() { HTTP.get("${base}/time", "badCallback", "onError") }`,
      `  fetchAndGo() { HTTP.get("${base}/time", "goSecond", "onError") }`,
      `  badHandler() { HTTP.get("${base}/time", "missingCallback") }`,
      '  badUrl() { HTTP.get("ftp://example.com/x", "onTime") }',
      '  onTime(body) {',
      '    UI.set("status", "OK")',
      '    UI.set("result", body)',
      '  }',
      '  onError(message) { UI.set("status", "Error: " + message) }',
      '  badCallback(body) { UI.set("doesNotExist", body) }',
      '  goSecond(body) { UI.navigate("second") }',
      '}',
      '',
    ].join('\n'),
  };
}

test('HTTP.get fetches a URL asynchronously and calls the success callback with the body', async (t) => {
  const { server, base } = await startTestServer();
  t.after(() => server.close());
  const ctx = createMemoryRuntime(httpAppFiles(base));
  const { runtime, renderer } = ctx;
  await runtime.start(ctx.manifestUrl);

  assert.equal(await runtime.dispatch(runtime.idIndex.get('fetchTime'), 'click'), true);
  // The request is asynchronous: the result arrives after the handler returns.
  assert.equal(runtime.state.get('result'), '-');
  await waitFor(() => runtime.state.get('result') !== '-');
  assert.equal(runtime.state.get('status'), 'OK');
  assert.match(runtime.state.get('result'), /2026-12-16T20:32:17/);
  assert.match(runtime.state.get('result'), /Asia\/Tokyo/);
  assert.equal(runtime.idIndex.get('result').value, runtime.state.get('result'));
  assert.equal(runtime.errors.length, 0);
  assert.equal(renderer.errors.length, 0);
});

test('HTTP.get error callback receives the failure reason (HTTP status and network errors)', async (t) => {
  const { server, base } = await startTestServer();
  t.after(() => server.close());
  const ctx = createMemoryRuntime(httpAppFiles(base));
  const { runtime } = ctx;
  await runtime.start(ctx.manifestUrl);

  assert.equal(await runtime.dispatch(runtime.idIndex.get('fetchFail'), 'click'), true);
  await waitFor(() => runtime.state.get('status') !== 'Ready');
  assert.equal(runtime.state.get('status'), 'Error: HTTP 404 Not Found');
  assert.equal(runtime.errors.length, 0);

  // Network error: unreachable port.
  runtime.httpClient = { get: async () => { throw new Error('Network error: connection refused'); } };
  runtime._uiApi.http(`${base}/time`, 'onTime', 'onError');
  await waitFor(() => runtime.state.get('status').startsWith('Error: Network error'));
  assert.equal(runtime.state.get('status'), 'Error: Network error: connection refused');
});

test('HTTP.get without an error callback reports an HTTP_ERROR and keeps running', async (t) => {
  const { server, base } = await startTestServer();
  t.after(() => server.close());
  const ctx = createMemoryRuntime(httpAppFiles(base));
  const { runtime, renderer } = ctx;
  await runtime.start(ctx.manifestUrl);

  assert.equal(await runtime.dispatch(runtime.idIndex.get('fetchFailReport'), 'click'), true);
  await waitFor(() => runtime.errors.length > 0);
  const error = renderer.errors[renderer.errors.length - 1];
  assert.equal(error.code, ErrorCodes.HTTP_ERROR);
  assert.match(error.message, /HTTP\.get failed for .*\/notfound: HTTP 404/);
  assert.equal(error.file, 'app/main.wren');

  // The app still responds afterwards.
  assert.equal(await runtime.dispatch(runtime.idIndex.get('fetchTime'), 'click'), true);
  await waitFor(() => runtime.state.get('status') === 'OK');
});

test('errors inside HTTP callbacks are reported and callbacks may navigate', async (t) => {
  const { server, base } = await startTestServer();
  t.after(() => server.close());
  const ctx = createMemoryRuntime(httpAppFiles(base));
  const { runtime, renderer } = ctx;
  await runtime.start(ctx.manifestUrl);

  assert.equal(await runtime.dispatch(runtime.idIndex.get('fetchExplode'), 'click'), true);
  await waitFor(() => runtime.errors.length > 0);
  const error = renderer.errors[renderer.errors.length - 1];
  assert.equal(error.code, ErrorCodes.UI_ELEMENT_NOT_FOUND);
  assert.match(error.message, /doesNotExist/);
  assert.equal(error.file, 'app/main.wren');
  assert.equal(error.line, 15);
  assert.ok(error.related.some((line) => /badCallback/.test(line)));

  // A callback that calls UI.navigate switches screens after the response.
  assert.equal(await runtime.dispatch(runtime.idIndex.get('fetchAndGo'), 'click'), true);
  await waitFor(() => runtime.currentScreen === 'second');
  assert.equal(runtime.tree.attrs.title, 'Second');
  assert.deepEqual(runtime.history, ['main']);
});

test('HTTP.get validates handlers and URL schemes synchronously', async () => {
  const ctx = createMemoryRuntime(httpAppFiles('http://127.0.0.1:1'));
  const { runtime, renderer } = ctx;
  await runtime.start(ctx.manifestUrl);

  assert.equal(await runtime.dispatch(runtime.idIndex.get('badHandler'), 'click'), false);
  let error = renderer.errors[renderer.errors.length - 1];
  let fields = errorFields(error);
  assert.equal(fields.code, ErrorCodes.UI_EVENT_HANDLER_NOT_FOUND);
  assert.match(fields.message, /HTTP\.get: success callback 'missingCallback' is not defined in class App/);
  assert.equal(fields.file, 'app/main.wren');
  assert.equal(fields.line, 8);
  assert.equal(fields.element, '<button id="badHandler">');

  assert.equal(await runtime.dispatch(runtime.idIndex.get('badUrl'), 'click'), false);
  error = renderer.errors[renderer.errors.length - 1];
  fields = errorFields(error);
  assert.equal(fields.code, ErrorCodes.UI_API_ERROR);
  assert.match(fields.message, /HTTP\.get: unsupported URL scheme in 'ftp:\/\/example\.com\/x'/);
  assert.equal(fields.file, 'app/main.wren');
});

test('relative HTTP URLs resolve against manifest.json', async () => {
  const ctx = createMemoryRuntime({
    '/mem/manifest.json': JSON.stringify({
      name: 'Rel',
      entry: { ui: 'app/main.ui', wren: 'app/main.wren' },
    }),
    '/mem/app/main.ui': '<window><column><text id="result" bind="result">-</text><button id="go" on-click="go">go</button></column></window>',
    '/mem/app/main.wren': [
      'class App {',
      '  construct new() {}',
      '  go() { HTTP.get("../api/time?timeZone=Asia/Tokyo", "onTime", "onError") }',
      '  onTime(body) { UI.set("result", body) }',
      '  onError(message) { UI.set("result", "err:" + message) }',
      '}',
    ].join('\n'),
  });
  const { runtime } = ctx;
  await runtime.start(ctx.manifestUrl);
  const requests = [];
  runtime.httpClient = {
    get: (url) => {
      requests.push(url);
      return Promise.resolve('{"dateTime":"2026-12-16T20:32:17","timeZone":"Asia/Tokyo"}');
    },
  };
  assert.equal(await runtime.dispatch(runtime.idIndex.get('go'), 'click'), true);
  await waitFor(() => runtime.state.get('result') !== '-');
  assert.deepEqual(requests, ['/api/time?timeZone=Asia/Tokyo']);
  assert.match(runtime.state.get('result'), /2026-12-16T20:32:17/);
});

test('responses arriving after dispose are ignored', async () => {
  const ctx = createMemoryRuntime({
    '/mem/manifest.json': JSON.stringify({
      name: 'Late',
      entry: { ui: 'app/main.ui', wren: 'app/main.wren' },
    }),
    '/mem/app/main.ui': '<window><column><text id="result" bind="result">-</text><button id="go" on-click="go">go</button></column></window>',
    '/mem/app/main.wren': [
      'class App {',
      '  construct new() {}',
      '  go() { HTTP.get("http://example.test/late", "onTime", "onError") }',
      '  onTime(body) { UI.set("result", body) }',
      '  onError(message) { UI.set("result", message) }',
      '}',
    ].join('\n'),
  });
  const { runtime, renderer } = ctx;
  await runtime.start(ctx.manifestUrl);
  let resolveRequest;
  runtime.httpClient = { get: () => new Promise((resolve) => { resolveRequest = resolve; }) };
  assert.equal(await runtime.dispatch(runtime.idIndex.get('go'), 'click'), true);
  runtime.dispose();
  resolveRequest('late body');
  await new Promise((resolve) => setTimeout(resolve, 20));
  assert.equal(runtime.state.get('result'), '-');
  assert.equal(runtime.errors.length, 0);
  assert.equal(renderer.errors.length, 0);
});

test('http-time example fetches and parses the public time API response', async () => {
  const ctx = createExampleRuntime('http-time');
  const { runtime, renderer } = ctx;
  const requested = [];
  runtime.httpClient = {
    get: async (url) => {
      requested.push(url);
      // clockoftheworld.com response shape (pretty-printed JSON with spaces)
      return JSON.stringify({
        timezone: 'Asia/Tokyo',
        datetime: '2026-12-16T20:32:17.515+09:00',
        utc_datetime: '2026-12-16T11:32:17.515Z',
        unixtime: 1797420737,
      }, null, 2);
    },
  };
  await runtime.start(ctx.manifestUrl);
  assert.equal(runtime.tree.attrs.title, 'HTTP Time');
  assert.equal(await runtime.dispatch(runtime.idIndex.get('fetchPublic'), 'click'), true);
  await waitFor(() => runtime.state.get('status') !== 'Loading public time API...');
  assert.equal(requested[0], 'https://clockoftheworld.com/api/time/Asia/Tokyo');
  assert.equal(runtime.state.get('status'), 'OK from clockoftheworld.com');
  assert.equal(runtime.state.get('result'), '2026-12-16T20:32:17.515+09:00 (Asia/Tokyo)');
  assert.equal(runtime.errors.length, 0);
  assert.equal(renderer.errors.length, 0);

  // The local mock endpoint shape (dateTime / timeZone) is parsed as well.
  runtime.httpClient = {
    get: async () => '{"dateTime":"2026-12-16T20:32:17","timeZone":"Asia/Tokyo"}',
  };
  assert.equal(await runtime.dispatch(runtime.idIndex.get('fetchLocal'), 'click'), true);
  await waitFor(() => runtime.state.get('status') !== 'Loading local test API...');
  assert.equal(runtime.state.get('status'), 'OK from Local test API');
  assert.equal(runtime.state.get('result'), '2026-12-16T20:32:17 (Asia/Tokyo)');
});
