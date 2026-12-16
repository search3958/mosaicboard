import test from 'node:test';
import assert from 'node:assert/strict';

import { parseUi } from '../core/parser.js';
import { validateUiTree, elementLabel, textContent, walkElements } from '../core/validator.js';
import { ErrorCodes } from '../core/errors.js';
import { errorFields } from './helpers.mjs';

function parseAndValidate(source, file = 'app/main.ui') {
  return validateUiTree(parseUi(source, { file }), { file });
}

test('annotates nodes with uid, id, bind, handler, visible and value fields', () => {
  const root = parseAndValidate(`<window title="W">
    <column>
      <text id="count" bind="count">0</text>
      <button id="plus" on-click="increment">+</button>
      <input id="name" bind="name" placeholder="Name"/>
    </column>
  </window>`);
  assert.equal(root.uid, 'e1');
  const nodes = [];
  walkElements(root, (n) => nodes.push(n));
  assert.equal(nodes.length, 5);
  const plus = nodes.find((n) => n.id === 'plus');
  assert.equal(plus.handler, 'increment');
  assert.equal(elementLabel(plus), '<button id="plus">');
  assert.equal(plus.visible, true);
  assert.equal(nodes[0].id, null);
  assert.equal(nodes[0].bind, null);
  assert.equal(nodes[0].handler, null);
  assert.equal(textContent(nodes.find((n) => n.id === 'count')), '0');
});

test('rejects unknown components with location and element label', () => {
  assert.throws(
    () => parseAndValidate('<window>\n  <column>\n    <slider value="1"/>\n  </column>\n</window>'),
    (err) => {
      const fields = errorFields(err);
      assert.equal(fields.code, ErrorCodes.UI_UNKNOWN_COMPONENT);
      assert.equal(fields.file, 'app/main.ui');
      assert.equal(fields.line, 3);
      assert.equal(fields.column, 5);
      assert.equal(fields.element, '<slider>');
      assert.match(fields.message, /Unknown component <slider>/);
      return true;
    },
  );
});

test('rejects unknown attributes with attribute name and location', () => {
  assert.throws(
    () => parseAndValidate('<window>\n  <text color="red">hi</text>\n</window>'),
    (err) => {
      const fields = errorFields(err);
      assert.equal(fields.code, ErrorCodes.UI_UNKNOWN_ATTRIBUTE);
      assert.equal(fields.line, 2);
      assert.equal(fields.column, 9);
      assert.equal(fields.attribute, 'color');
      assert.match(fields.message, /Unknown attribute 'color' on <text>/);
      return true;
    },
  );
});

test('enforces per-component attributes', () => {
  const cases = [
    ['<window\n  placeholder="x"></window>', /Unknown attribute 'placeholder' on <window>/],
    ['<window><column on-click="go"/></window>', /Unknown attribute 'on-click' on <column>/],
    ['<window><button bind="x">b</button></window>', /Unknown attribute 'bind' on <button>/],
    ['<window><space bind="x"/></window>', /Unknown attribute 'bind' on <space>/],
    ['<window><text src="a.png">x</text></window>', /Unknown attribute 'src' on <text>/],
  ];
  for (const [source, pattern] of cases) {
    assert.throws(() => parseAndValidate(source), (err) => {
      assert.equal(errorFields(err).code, ErrorCodes.UI_UNKNOWN_ATTRIBUTE);
      assert.match(errorFields(err).message, pattern);
      return true;
    }, source);
  }
});

test('validates attribute values', () => {
  const cases = [
    ['<window><text id="1bad">x</text></window>', /'id' on <text> must be an identifier/],
    ['<window><text id="dup">a</text><text id="dup">b</text></window>', /Duplicate id 'dup'/],
    ['<window><space width="abc"/></window>', /'width' on <space> must be a non-negative number/],
    ['<window><column padding="-4"/></window>', /'padding' on <column> must be a non-negative number/],
    ['<window><button on-click="1go">x</button></window>', /'on-click' on <button> must be a Wren method name/],
    ['<window><input bind="bad name"/></window>', /'bind' on <input> must be an identifier/],
    ['<window><image/></window>', /<image> requires attribute 'src'/],
    ['<window><image src=""/></window>', /'src' on <image> must not be empty/],
  ];
  for (const [source, pattern] of cases) {
    assert.throws(() => parseAndValidate(source), (err) => {
      const fields = errorFields(err);
      assert.ok([
        ErrorCodes.UI_INVALID_ATTRIBUTE_VALUE,
        ErrorCodes.UI_DUPLICATE_ID,
        ErrorCodes.UI_MISSING_ATTRIBUTE,
      ].includes(fields.code), `${fields.code} for ${source}`);
      assert.match(fields.message, pattern);
      assert.equal(fields.file, 'app/main.ui');
      return true;
    }, source);
  }
});

test('duplicate id reports both locations', () => {
  assert.throws(
    () => parseAndValidate('<window>\n  <text id="x">a</text>\n  <button id="x">b</button>\n</window>'),
    (err) => {
      const fields = errorFields(err);
      assert.equal(fields.code, ErrorCodes.UI_DUPLICATE_ID);
      assert.equal(fields.line, 3);
      assert.equal(fields.column, 11);
      assert.match(fields.message, /already used by <text> at line 2, column 9/);
      return true;
    },
  );
});

test('root must be a single window and window cannot be nested', () => {
  assert.throws(
    () => parseAndValidate('<column></column>'),
    (err) => {
      const fields = errorFields(err);
      assert.equal(fields.code, ErrorCodes.UI_INVALID_ROOT);
      assert.match(fields.message, /Root component must be <window>, found <column>/);
      return true;
    },
  );
  assert.throws(
    () => parseAndValidate('<window><window/></window>'),
    (err) => {
      const fields = errorFields(err);
      assert.equal(fields.code, ErrorCodes.UI_INVALID_CHILD);
      assert.match(fields.message, /<window> can only be used as the root element/);
      return true;
    },
  );
});

test('rejects invalid children and stray text', () => {
  assert.throws(
    () => parseAndValidate('<window>\n  <column>hello\n    <text>x</text>\n  </column>\n</window>'),
    (err) => {
      const fields = errorFields(err);
      assert.equal(fields.code, ErrorCodes.UI_INVALID_CHILD);
      assert.equal(fields.line, 2);
      assert.equal(fields.column, 11);
      assert.match(fields.message, /<column> cannot contain text directly: "hello"/);
      return true;
    },
  );
  assert.throws(
    () => parseAndValidate('<window><text>a<button>b</button></text></window>'),
    (err) => {
      const fields = errorFields(err);
      assert.equal(fields.code, ErrorCodes.UI_INVALID_CHILD);
      assert.match(fields.message, /Component <text> cannot contain child elements \(<button>\)/);
      return true;
    },
  );
  assert.throws(
    () => parseAndValidate('<window><input>text</input></window>'),
    (err) => {
      const fields = errorFields(err);
      assert.equal(fields.code, ErrorCodes.UI_INVALID_CHILD);
      assert.match(fields.message, /<input> cannot contain text directly/);
      return true;
    },
  );
});

test('accepts every Phase 1 component and attribute in valid positions', () => {
  const root = parseAndValidate(`<window title="All">
  <column padding="10" spacing="6" width="300" height="400">
    <row spacing="4">
      <text size="14" bind="a">hi</text>
      <button on-click="go" size="14">Go</button>
    </row>
    <input bind="name" placeholder="Name" width="200" size="14"/>
    <image src="assets/logo.png" width="32" height="32"/>
    <space width="4" height="4"/>
  </column>
</window>`);
  assert.equal(root.attrs.title, 'All');
});
