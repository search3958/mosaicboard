import test from 'node:test';
import assert from 'node:assert/strict';

import {
  createHostRenderer,
  getHostInfo,
  isHostRenderer,
  hostCapabilities,
  HOST_API_VERSION,
  HOST_KINDS,
} from '../core/host.js';
import { createWebHostRenderer, WebRenderer } from '../renderer/web/host.js';
import { VERSION, VERSION_MAJOR, ENGINE } from '../version.js';
import { createRnHostRenderer } from '../renderer/rn/host.ts';
import { RnHostRenderer } from '../renderer/rn/rn-renderer.ts';

test('version is 6.0.0 and clearly separated from v5', () => {
  assert.equal(VERSION, '6.0.0');
  assert.equal(VERSION_MAJOR, 6);
  assert.equal(ENGINE, 'mosaicboard');
});

test('createHostRenderer validates required methods and attaches host metadata', () => {
  assert.throws(() => createHostRenderer({ kind: '', renderer: {} }), /kind/);
  assert.throws(() => createHostRenderer({ kind: 'web', renderer: null }), /renderer implementation/);
  assert.throws(() => createHostRenderer({ kind: 'web', renderer: {} }), /mount/);
  assert.throws(() => createHostRenderer({ kind: 'web', renderer: { mount() {}, destroy() {}, updateElement: 1 } }), /updateElement/);

  const fake = { mount() {}, destroy() {}, showToast() {} };
  const host = createHostRenderer({ kind: 'custom', renderer: fake, capabilities: { extra: true } });
  assert.equal(host, fake, 'the same renderer instance is returned (no wrapper copy)');
  assert.equal(getHostInfo(fake).kind, 'custom');
  assert.equal(getHostInfo(fake).apiVersion, HOST_API_VERSION);
  assert.equal(getHostInfo(fake).engine, 'mosaicboard v6');
  assert.equal(getHostInfo(fake).capabilities.extra, true);
  assert.ok(Object.isFrozen(getHostInfo(fake)));
  assert.equal(isHostRenderer(fake), true);
  assert.equal(hostCapabilities(fake).methods.showToast, true);
  assert.equal(hostCapabilities(fake).methods.showAlert, false);
});

test('web host adapter decorates the DOM WebRenderer with v6 host metadata', () => {
  const renderer = createWebHostRenderer({ container: {}, document: {} });
  assert.ok(renderer instanceof WebRenderer, 'returns the WebRenderer instance itself');
  assert.equal(getHostInfo(renderer).kind, HOST_KINDS.WEB);
  assert.equal(getHostInfo(renderer).apiVersion, 6);
  assert.equal(getHostInfo(renderer).capabilities.dom, true);
  assert.equal(getHostInfo(renderer).capabilities.squircle, true);
  assert.equal(isHostRenderer(renderer), true);
  // Existing web renderer members stay reachable (apps and tests use them).
  for (const method of ['mount', 'destroy', 'updateElement', 'updateTextNode', 'refreshElement', 'bindEvent', 'updateLocale',
    'showAlert', 'showToast', 'showError', 'captureScroll', 'restoreScroll', 'prepareSwap', 'pendingTransition', 'insertSubtrees', 'removeSubtreeDom']) {
    assert.equal(typeof renderer[method], 'function', `WebRenderer.${method} should exist`);
  }
});

test('react-native host adapter decorates RnHostRenderer with v6 host metadata', () => {
  const renderer = createRnHostRenderer({ toastDurationMs: 10 });
  assert.ok(renderer instanceof RnHostRenderer);
  assert.equal(getHostInfo(renderer).kind, HOST_KINDS.REACT_NATIVE);
  assert.equal(getHostInfo(renderer).apiVersion, 6);
  assert.equal(getHostInfo(renderer).capabilities.platform, 'react-native');
  assert.equal(getHostInfo(renderer).capabilities.nativeView, true);
  assert.equal(isHostRenderer(renderer), true);
  for (const method of ['mount', 'destroy', 'updateElement', 'updateTextNode', 'refreshElement', 'bindEvent', 'updateLocale',
    'showAlert', 'showToast', 'showError', 'captureScroll', 'restoreScroll', 'prepareSwap', 'pendingTransition', 'insertSubtrees', 'removeSubtreeDom']) {
    assert.equal(typeof renderer[method], 'function', `RnHostRenderer.${method} should exist`);
  }
});

test('overlays (alert / toast / error) work and notify subscribers', async () => {
  const host = createRnHostRenderer({ toastDurationMs: 25 });
  let notifications = 0;
  const unsubscribe = host.subscribe(() => { notifications += 1; });

  host.showAlert('first');
  host.showAlert('second');
  assert.equal(host.getSnapshot().alert, 'first');
  host.dismissAlert();
  assert.equal(host.getSnapshot().alert, 'second');
  host.dismissAlert();
  assert.equal(host.getSnapshot().alert, null);

  host.showToast('Message archived', { action: 'Undo', onAction: () => { host.clearError(); } });
  assert.equal(host.getSnapshot().toast.message, 'Message archived');
  assert.equal(host.getSnapshot().toast.action, 'Undo');
  host.triggerToastAction();
  assert.equal(host.getSnapshot().toast, null);

  host.showToast('temporary');
  await new Promise((resolve) => setTimeout(resolve, 60));
  assert.equal(host.getSnapshot().toast, null, 'toast auto-dismisses');

  host.showError(new Error('Renderer exploded while drawing a very long message'));
  assert.equal(host.getSnapshot().error.summary.length <= 21, true);
  assert.match(host.getSnapshot().error.detail, /Renderer exploded/);
  host.clearError();
  assert.equal(host.getSnapshot().error, null);

  assert.ok(notifications > 0);
  unsubscribe();
});
