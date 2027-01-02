// v6 additions: `<toolbar blur="progressive">` (sticky progressive-blur header)
// and the `slide` screen transition (iOS-style push/pop).
import test from 'node:test';
import assert from 'node:assert/strict';

import { parseUi } from '../core/parser.js';
import { validateUiTree, validateAttrChange } from '../core/validator.js';
import { validateManifest } from '../core/runtime.js';
import { SLIDE_DURATION, DURATION } from '../renderer/web/motion.js';

function validate(source) {
  return validateUiTree(parseUi(source, { file: 'test.ui' }), { file: 'test.ui' });
}

test('toolbar accepts blur="progressive" and blur="none"', () => {
  assert.doesNotThrow(() => validate('<window title="x"><column><toolbar title="今日" blur="progressive"><button on-click="a">b</button></toolbar></column></window>'));
  assert.doesNotThrow(() => validate('<window title="x"><column><toolbar title="今日" blur="none"/></column></window>'));
  assert.doesNotThrow(() => validate('<window title="x"><column><toolbar title="今日"/></column></window>'));
});

test('toolbar rejects an unknown blur value and other components reject blur', () => {
  assert.throws(
    () => validate('<window title="x"><column><toolbar title="今日" blur="strong"/></column></window>'),
    /blur/,
  );
  assert.throws(
    () => validate('<window title="x"><column><button blur="progressive">b</button></column></window>'),
    /Unknown attribute|blur/,
  );
  assert.throws(() => validateAttrChange({ tag: 'toolbar', attrs: {}, children: [] }, 'blur', 'mega'), /blur/);
  assert.doesNotThrow(() => validateAttrChange({ tag: 'toolbar', attrs: {}, children: [] }, 'blur', 'progressive'));
});

test('transition="slide" is accepted on window, button and list-item; unknown modes are rejected', () => {
  assert.doesNotThrow(() => validate('<window title="x" transition="slide"><column><button to="files" transition="slide">open</button></column></window>'));
  assert.doesNotThrow(() => validate('<window title="x"><column><list><list-item to="files" transition="slide">files</list-item></list></column></window>'));
  assert.throws(
    () => validate('<window title="x"><column><button to="files" transition="zoom">open</button></column></window>'),
    /transition/,
  );
});

test('manifest transition accepts slide and rejects unknown modes', () => {
  const base = { name: 'App', entry: { ui: 'a.ui', wren: 'a.wren' } };
  assert.doesNotThrow(() => validateManifest({ ...base, transition: 'slide' }));
  assert.doesNotThrow(() => validateManifest({ ...base, transition: 'fullscreen' }));
  assert.throws(() => validateManifest({ ...base, transition: 'push' }), /transition/);
});

test('slide duration sits between the fast and transform timings', () => {
  assert.ok(SLIDE_DURATION >= DURATION.standard && SLIDE_DURATION <= DURATION.transform);
});
