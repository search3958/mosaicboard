import test from 'node:test';
import assert from 'node:assert/strict';

import { createMemoryRuntime, FakeRenderer } from './helpers.mjs';

class HistoryProbeRenderer extends FakeRenderer {
  constructor() {
    super();
    this.originTransition = null;
    this.scrollSnapshot = { window: 0, scrolls: [] };
    this.capturedScroll = 0;
    this.restoredScroll = [];
    this.prepareCalls = [];
    this.visitedModes = [];
    this.pendingOrigins = [];
  }

  captureOrigin(node) {
    super.captureOrigin(node);
    this.pendingOrigins.push(node);
    this.originTransition = node.attrs?.transition ?? null;
  }

  pendingTransition() {
    return this.originTransition;
  }

  captureScroll() {
    this.capturedScroll += 1;
    return this.scrollSnapshot;
  }

  restoreScroll(state) {
    this.restoredScroll.push(state);
  }

  prepareSwap(direction, transition) {
    this.prepareCalls.push({ direction, transition });
    return false;
  }

  mount(tree, callbacks) {
    super.mount(tree, callbacks);
    this.visitedModes.push(callbacks.transition);
  }
}

const FILES = {
  '/mem/manifest.json': JSON.stringify({
    name: 'Transitions',
    entry: { ui: 'app/main.ui', wren: 'app/main.wren' },
    screens: { details: 'app/details.ui', settings: 'app/settings.ui' },
    transition: 'smooth',
  }),
  '/mem/app/main.ui': `<window title="Main" transition="smooth">
    <column>
      <list><list-item id="toFull" to="details" transition="fullscreen">Full</list-item>
        <list-item id="toInstant" to="details" transition="instant">Instant</list-item></list>
    </column>
  </window>`,
  '/mem/app/details.ui': '<window title="Details" transition="fullscreen" back="auto"><column><button id="back" on-click="goBack">Back</button></column></window>',
  '/mem/app/settings.ui': '<window title="Settings" back="auto"><column><text>Settings</text></column></window>',
  '/mem/app/main.wren': `class App {
    construct new() {}
    goBack() { UI.back() }
  }`,
};

test('history records the forward transition mode and replays it with the scroll position on back', async () => {
  const renderer = new HistoryProbeRenderer();
  const { runtime } = createMemoryRuntime(FILES, { renderer });
  await runtime.start('/mem/manifest.json');
  assert.equal(renderer.visitedModes[0], 'smooth');

  renderer.scrollSnapshot = { window: 240, scrolls: [12, 0] };
  assert.equal(await runtime.dispatch(runtime.idIndex.get('toFull'), 'click'), true);
  assert.equal(runtime.currentScreen, 'details');
  assert.deepEqual(runtime.history, ['main']);
  assert.equal(renderer.visitedModes.at(-1), 'fullscreen', 'pressed element transition wins on forward');
  assert.equal(renderer.capturedScroll, 1, 'scroll captured before leaving the screen');
  assert.deepEqual(runtime._historyEntries, [{ screen: 'main', transition: 'fullscreen', scroll: renderer.scrollSnapshot }]);

  // Header back / UI.back: the recorded fullscreen mode is used, not the
  // main screen's smooth default, and the scroll position is restored.
  renderer.originTransition = null;
  await runtime.back();
  assert.equal(runtime.currentScreen, 'main');
  assert.deepEqual(runtime.history, []);
  assert.deepEqual(runtime._historyEntries, []);
  const backPrepare = renderer.prepareCalls.find((call) => call.direction === 'back');
  assert.equal(backPrepare.transition, 'fullscreen');
  assert.equal(renderer.visitedModes.at(-1), 'fullscreen');
  assert.deepEqual(renderer.restoredScroll, [{ window: 240, scrolls: [12, 0] }]);

  // Instant forward -> instant back.
  renderer.scrollSnapshot = { window: 40, scrolls: [] };
  assert.equal(await runtime.dispatch(runtime.idIndex.get('toInstant'), 'click'), true);
  assert.equal(renderer.visitedModes.at(-1), 'instant');
  assert.equal(runtime._historyEntries.at(-1).transition, 'instant');
  await runtime.back();
  assert.equal(renderer.prepareCalls.at(-1).transition, 'instant');
  assert.equal(renderer.visitedModes.at(-1), 'instant');
  assert.deepEqual(renderer.restoredScroll.at(-1), { window: 40, scrolls: [] });
});

test('a screen default transition is recorded when the pressed element has none', async () => {
  const files = {
    ...FILES,
    '/mem/app/main.ui': '<window title="Main" transition="instant"><button id="go" to="details">Go</button></window>',
    '/mem/app/details.ui': '<window title="Details" transition="instant" back="auto"><button id="b">B</button></window>',
  };
  const renderer = new HistoryProbeRenderer();
  const { runtime } = createMemoryRuntime(files, { renderer });
  await runtime.start('/mem/manifest.json');
  assert.equal(await runtime.dispatch(runtime.idIndex.get('go'), 'click'), true);
  assert.equal(renderer.visitedModes.at(-1), 'instant');
  assert.equal(runtime._historyEntries[0].transition, 'instant');
  await runtime.back();
  assert.equal(renderer.prepareCalls.at(-1).transition, 'instant');
});

test('failed back navigation keeps history entries and scroll snapshots intact', async () => {
  const renderer = new HistoryProbeRenderer();
  const broken = {
    ...FILES,
    '/mem/manifest.json': JSON.stringify({
      name: 'Transitions', entry: { ui: 'app/main.ui', wren: 'app/main.wren' },
      screens: { details: 'app/details.ui', settings: 'app/settings.ui', broken: 'app/broken.ui' },
    }),
    '/mem/app/broken.ui': '<window><text',
  };
  const { runtime } = createMemoryRuntime(broken, { renderer });
  await runtime.start('/mem/manifest.json');
  runtime.history.push('broken');
  runtime._historyEntries.push({ screen: 'broken', transition: 'fullscreen', scroll: { window: 10, scrolls: [] } });
  const historyBefore = [...runtime.history];
  await assert.rejects(runtime.back(), /Unexpected end of file|UI_PARSE_ERROR|Unterminated|Unclosed|Expected/);
  assert.deepEqual(runtime.history, historyBefore);
  assert.deepEqual(runtime.history, ['broken']);
  assert.equal(runtime._historyEntries.length, 1);
  assert.equal(renderer.restoredScroll.length, 0);
});
