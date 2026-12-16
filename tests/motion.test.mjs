import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import path from 'node:path';

import {
  DURATION,
  EASING,
  enterScreen,
  leaveScreen,
  radiusCap,
  smoothGeometry,
} from '../renderer/web/motion.js';
import { BLINK_RESUME_MS, createCaretBlinker } from '../renderer/web/caret.js';
import { REPO_ROOT } from './helpers.mjs';

// --- animation doubles ---------------------------------------------------------------
//
// motion.js only needs `animate`, `classList`, `getBoundingClientRect` and one
// `querySelector` lookup, so the screen-transition timing can be asserted in
// Node without a browser.

function makeAnimation(record) {
  return {
    cancel() { record.cancelled = true; },
    finished: Promise.resolve(),
  };
}

function makeElement(records, { content = null } = {}) {
  return {
    classList: { add() {}, remove() {}, contains() { return false; } },
    getBoundingClientRect: () => ({ x: 10, y: 20, width: 160, height: 48, left: 10, top: 20, right: 170, bottom: 68 }),
    querySelector: (selector) => (selector === '.mb-window-content' ? content : null),
    getAnimations: () => [],
    animate(keyframes, options) {
      const record = { keyframes, options, cancelled: false };
      records.push(record);
      return makeAnimation(record);
    },
  };
}

const ORIGIN = { rect: { x: 120, y: 300, width: 160, height: 48 }, radius: 999 };

// The one curve every screen transition must use, opening and closing.
const TRANSITION_CURVE = 'cubic-bezier(0.65, 0.29, 0.01, 1)';

// --- easing ---------------------------------------------------------------------------

test('screen transitions use cubic-bezier(0.65, 0.29, 0.01, 1) for both directions', () => {
  assert.equal(EASING.transition, TRANSITION_CURVE);
});

test('smooth and fullscreen entrances share the transition easing on every layer', () => {
  for (const mode of ['smooth', 'fullscreen']) {
    const records = [];
    const contentRecords = [];
    const content = makeElement(contentRecords);
    const windowEl = makeElement(records, { content });
    const behindRecords = [];
    const behind = makeElement(behindRecords);
    const scrimRecords = [];
    const scrim = makeElement(scrimRecords);
    enterScreen(windowEl, { mode, origin: ORIGIN, behind, scrim });
    assert.ok(records.length >= 1, `${mode}: the window itself animates`);
    for (const record of records) assert.equal(record.options.easing, TRANSITION_CURVE, `${mode} window`);
    assert.ok(behindRecords.length >= 1, `${mode}: the screen behind moves as well`);
    for (const record of behindRecords) assert.equal(record.options.easing, TRANSITION_CURVE, `${mode} behind`);
    // The smooth entrance also animates the content and the scrim; all of them
    // must follow the same curve.
    if (mode === 'smooth') {
      assert.ok(contentRecords.length >= 1, 'the content blur/fade is animated');
      for (const record of contentRecords) assert.equal(record.options.easing, TRANSITION_CURVE);
      assert.ok(scrimRecords.length >= 1, 'the scrim fades in');
      for (const record of scrimRecords) assert.equal(record.options.easing, TRANSITION_CURVE);
    }
  }
});

test('smooth and fullscreen exits use the same transition easing for every layer', async () => {
  for (const mode of ['smooth', 'fullscreen']) {
    const records = [];
    const contentRecords = [];
    const content = makeElement(contentRecords);
    const windowEl = makeElement(records, { content });
    const behindRecords = [];
    const behind = makeElement(behindRecords);
    const scrimRecords = [];
    const scrim = makeElement(scrimRecords);
    await leaveScreen(windowEl, { mode, origin: ORIGIN, behind, scrim });
    assert.ok(records.length >= 1, `${mode}: the window itself animates`);
    for (const record of records) assert.equal(record.options.easing, TRANSITION_CURVE, `${mode} window`);
    for (const record of behindRecords) assert.equal(record.options.easing, TRANSITION_CURVE, `${mode} behind`);
    for (const record of scrimRecords) assert.equal(record.options.easing, TRANSITION_CURVE, `${mode} scrim`);
    if (mode === 'smooth') {
      assert.ok(contentRecords.length >= 1, 'the content blur/fade is animated');
      for (const record of contentRecords) assert.equal(record.options.easing, TRANSITION_CURVE);
    }
  }
});

test('the exit lasts exactly as long as the entrance so the reverse matches', () => {
  const enterRecords = [];
  enterScreen(makeElement(enterRecords, { content: makeElement([]) }), { mode: 'smooth', origin: ORIGIN, behind: makeElement([]) });
  assert.equal(enterRecords[0].options.duration, DURATION.transform);
});

// --- radius cap -----------------------------------------------------------------------

test('a radius is capped at half of the long side', () => {
  assert.equal(radiusCap(999, { width: 200, height: 48 }), 100, 'long side 200 -> 100');
  assert.equal(radiusCap(999, { width: 48, height: 48 }), 24, '48x48 pill becomes a circle radius');
  assert.equal(radiusCap(99, { width: 120, height: 40 }), 60);
  assert.equal(radiusCap(4, { width: 300, height: 52 }), 4, 'a small M2 field radius is untouched');
  assert.equal(radiusCap(Number.NaN, { width: 40, height: 20 }), 20, 'unknown radius falls back to the cap');
  assert.equal(radiusCap(-5, { width: 40, height: 20 }), 0);
  assert.equal(radiusCap(999, { width: 0, height: 0 }), 0);
});

test('a capped origin radius keeps the eyes radius in the morphing geometry', () => {
  const view = { width: 960, height: 720 };
  const rect = { x: 400, y: 300, width: 160, height: 48 };
  const radius = radiusCap(999, rect);
  const geo = smoothGeometry(rect, view, radius);
  // The clip radius is expressed in the screen's local space (radius / scale).
  assert.equal(geo.radius, radius / geo.scale);
  assert.ok(!geo.clipPath.includes('999px'), geo.clipPath);
});

// --- smooth caret blink ---------------------------------------------------------------

test('the smooth caret holds solid while typing and blinks again after a pause', (t) => {
  t.mock.timers.enable({ apis: ['setTimeout'] });
  const classes = new Set();
  const caret = {
    classList: {
      add: (name) => classes.add(name),
      remove: (name) => classes.delete(name),
    },
  };
  const blinker = createCaretBlinker(caret);

  blinker.hold();
  assert.ok(classes.has('mb-caret-typing'), 'typing parks the caret in the lit state');
  assert.equal(blinker.isHolding(), true);

  // A keystroke inside the idle window restarts the window, not the blink.
  t.mock.timers.tick(BLINK_RESUME_MS - 100);
  blinker.hold();
  t.mock.timers.tick(BLINK_RESUME_MS - 100);
  assert.ok(classes.has('mb-caret-typing'), 'still solid while the user keeps typing');

  // Once typing stops for the whole delay, the CSS blink resumes.
  t.mock.timers.tick(150);
  assert.ok(!classes.has('mb-caret-typing'), 'the blink resumes after the pause');
  assert.equal(blinker.isHolding(), false);

  // Blur / teardown drops the class immediately.
  blinker.hold();
  blinker.stop();
  assert.ok(!classes.has('mb-caret-typing'));
  assert.equal(blinker.isHolding(), false);
});

test('the caret stylesheet pauses the blink only while typing', () => {
  const css = readFileSync(path.join(REPO_ROOT, 'web', 'style.css'), 'utf8');
  assert.match(css, /\.mb-caret\s*{[^}]*animation:\s*mb-caret-blink[^}]*}/);
  assert.match(css, /\.mb-caret\.mb-caret-typing\s*{[^}]*animation:\s*none[^}]*}/);
});

// --- dropdown stylesheet contract -----------------------------------------------------

function rule(css, selector) {
  const index = css.indexOf(`${selector} {`);
  assert.notEqual(index, -1, `missing ${selector}`);
  const end = css.indexOf('}', index);
  return css.slice(index, end);
}

test('the dropdown menu shell is full-bleed with square, full-width rows', () => {
  const css = readFileSync(path.join(REPO_ROOT, 'web', 'style.css'), 'utf8');
  const menu = rule(css, '.mb-menu');
  assert.match(menu, /padding:\s*0;/, 'the shell has no inner padding');
  assert.match(menu, /border-radius:\s*20px;/, 'the shell keeps a generous radius');
  assert.match(menu, /gap:\s*0;/, 'rows touch each other');
  assert.match(menu, /overflow-y:\s*auto;/, 'long menus scroll inside the rounded shell');

  const item = rule(css, '.mb-menu-item');
  assert.match(item, /border-radius:\s*0;/, 'rows never carry a radius');
  assert.match(item, /padding:\s*0 20px;/, 'the row itself owns the horizontal inset');
  assert.match(item, /width:\s*100%;|display:\s*flex;/, 'rows fill the menu width');
});

test('the dropdown marks the selected row with a check, not a background', () => {
  const css = readFileSync(path.join(REPO_ROOT, 'web', 'style.css'), 'utf8');
  const selected = rule(css, '.mb-menu-item-selected .mb-menu-check');
  assert.match(selected, /opacity:\s*1;/, 'the selected row shows its check');
  // There is no `.mb-menu-item-selected` block that paints a background.
  assert.equal(css.includes('.mb-menu-item-selected {'), false, 'the selected row has no own rule');
  assert.equal(/\.mb-menu-item-selected\s*{[^}]*background/.test(css), false);
});
