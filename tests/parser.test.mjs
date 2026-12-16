import test from 'node:test';
import assert from 'node:assert/strict';

import { parseUi, decodeEntities } from '../core/parser.js';
import { ErrorCodes } from '../core/errors.js';
import { errorFields } from './helpers.mjs';

test('parses a full document into a UI tree', () => {
  const source = `<window title="My Application">
    <column padding="8" spacing="4">
      <text>Hello World</text>
      <row>
        <button on-click="increment">+</button>
        <text bind="count"/>
        <button on-click="decrement">-</button>
      </row>
      <input bind="username" placeholder="Name"/>
    </column>
  </window>`;

  const root = parseUi(source, { file: 'app/main.ui' });
  assert.equal(root.type, 'element');
  assert.equal(root.tag, 'window');
  assert.equal(root.attrs.title, 'My Application');
  assert.deepEqual(root.location, { file: 'app/main.ui', line: 1, column: 1 });

  const column = root.children[0];
  assert.equal(column.tag, 'column');
  assert.deepEqual(column.attrs, { padding: '8', spacing: '4' });
  assert.equal(column.location.line, 2);
  assert.equal(column.attrLocations.padding.line, 2);

  const text = column.children[0];
  assert.equal(text.tag, 'text');
  assert.equal(text.children[0].type, 'text');
  assert.equal(text.children[0].value, 'Hello World');

  const row = column.children[1];
  assert.equal(row.tag, 'row');
  assert.equal(row.children.length, 3);
  assert.equal(row.children[0].tag, 'button');
  assert.equal(row.children[0].attrs['on-click'], 'increment');
  assert.equal(row.children[0].children[0].value, '+');

  const selfClosed = row.children[1];
  assert.equal(selfClosed.tag, 'text');
  assert.deepEqual(selfClosed.attrs, { bind: 'count' });
  assert.deepEqual(selfClosed.children, []);
  assert.equal(selfClosed.location.line, 6);

  const input = column.children[2];
  assert.equal(input.tag, 'input');
  assert.equal(input.attrs.placeholder, 'Name');
  assert.deepEqual(input.children, []);
});

test('reports file, line and column for a mismatched closing tag', () => {
  const source = `<window>
  <column>
    <row>
      <text>x</text>
    </column>
  </row>
</window>`;
  assert.throws(
    () => parseUi(source, { file: 'app/main.ui' }),
    (err) => {
      const fields = errorFields(err);
      assert.equal(fields.code, ErrorCodes.UI_PARSE_ERROR);
      assert.equal(fields.file, 'app/main.ui');
      assert.equal(fields.line, 5);
      assert.equal(fields.column, 5);
      assert.match(fields.message, /Mismatched closing tag <\/column>/);
      assert.match(fields.message, /expected <\/row>/);
      assert.equal(fields.element, '</column>');
      return true;
    },
  );
});

test('reports an unclosed tag at its opening location', () => {
  const source = '<window>\n  <column>\n    <text>oops\n  </column>\n';
  assert.throws(
    () => parseUi(source, { file: 'ui.window' }),
    (err) => {
      const fields = errorFields(err);
      assert.equal(fields.code, ErrorCodes.UI_PARSE_ERROR);
      assert.equal(fields.file, 'ui.window');
      // <text> is never closed: parser reaches </column> and reports mismatch
      assert.equal(fields.line, 4);
      assert.match(fields.message, /Mismatched closing tag <\/column>/);
      return true;
    },
  );

  assert.throws(
    () => parseUi('<window>\n  <column>\n', { file: 'x.ui' }),
    (err) => {
      const fields = errorFields(err);
      assert.equal(fields.code, ErrorCodes.UI_PARSE_ERROR);
      assert.equal(fields.line, 2);
      assert.equal(fields.column, 3);
      assert.match(fields.message, /Unclosed tag/);
      return true;
    },
  );
});

test('rejects malformed attributes with line and column', () => {
  assert.throws(
    () => parseUi('<window>\n  <text bind>hi</text>\n</window>', { file: 'a.ui' }),
    (err) => {
      const fields = errorFields(err);
      assert.equal(fields.code, ErrorCodes.UI_PARSE_ERROR);
      assert.equal(fields.line, 2);
      assert.equal(fields.column, 9);
      assert.match(fields.message, /missing '=' and a value/);
      assert.equal(fields.attribute, 'bind');
      return true;
    },
  );

  assert.throws(
    () => parseUi('<window>\n  <text bind=count>hi</text>\n</window>', { file: 'a.ui' }),
    (err) => {
      const fields = errorFields(err);
      assert.equal(fields.code, ErrorCodes.UI_PARSE_ERROR);
      assert.equal(fields.line, 2);
      assert.equal(fields.column, 14);
      assert.match(fields.message, /quoted value/);
      return true;
    },
  );

  assert.throws(
    () => parseUi('<window>\n  <text bind="count>hi</text>\n</window>', { file: 'a.ui' }),
    (err) => {
      const fields = errorFields(err);
      assert.equal(fields.code, ErrorCodes.UI_PARSE_ERROR);
      assert.match(fields.message, /Unterminated value/);
      return true;
    },
  );

  assert.throws(
    () => parseUi('<window>\n  <text bind="a" bind="b">hi</text>\n</window>', { file: 'a.ui' }),
    (err) => {
      const fields = errorFields(err);
      assert.equal(fields.code, ErrorCodes.UI_PARSE_ERROR);
      assert.equal(fields.line, 2);
      assert.equal(fields.column, 18);
      assert.match(fields.message, /Duplicate attribute 'bind'/);
      return true;
    },
  );
});

test('supports single quotes, comments and entity decoding', () => {
  const source = `<!-- header --><window title='A &amp; B'>
  <!-- inside -->
  <text>Tom &lt; Jerry &quot;x&quot; &#65; &#x42;</text>
  <input placeholder='Say "hi"'/>
</window><!-- trailing -->`;
  const root = parseUi(source, { file: 'e.ui' });
  assert.equal(root.attrs.title, 'A & B');
  assert.equal(root.children.length, 2);
  assert.equal(root.children[0].children[0].value, 'Tom < Jerry "x" A B');
  assert.equal(root.children[1].attrs.placeholder, 'Say "hi"');
  assert.equal(decodeEntities('&unknown; &amp;'), '&unknown; &');
});

test('reports structural errors: empty, multiple roots, stray closing tag, comment', () => {
  assert.throws(
    () => parseUi('   \n  ', { file: 'e.ui' }),
    (err) => {
      const fields = errorFields(err);
      assert.equal(fields.code, ErrorCodes.UI_PARSE_ERROR);
      assert.match(fields.message, /document is empty/);
      return true;
    },
  );

  assert.throws(
    () => parseUi('<window></window>\n<window></window>', { file: 'e.ui' }),
    (err) => {
      const fields = errorFields(err);
      assert.equal(fields.file, 'e.ui');
      assert.equal(fields.line, 2);
      assert.equal(fields.column, 1);
      assert.match(fields.message, /Multiple root elements/);
      return true;
    },
  );

  assert.throws(
    () => parseUi('<window></window>oops', { file: 'e.ui' }),
    (err) => {
      assert.match(errorFields(err).message, /Unexpected content/);
      return true;
    },
  );

  assert.throws(
    () => parseUi('</window>', { file: 'e.ui' }),
    (err) => {
      assert.match(errorFields(err).message, /Unexpected closing tag/);
      return true;
    },
  );

  assert.throws(
    () => parseUi('<window><!-- never closed', { file: 'e.ui' }),
    (err) => {
      const fields = errorFields(err);
      assert.match(fields.message, /Unterminated comment/);
      return true;
    },
  );

  assert.throws(
    () => parseUi('<window><1></1></window>', { file: 'e.ui' }),
    (err) => {
      const fields = errorFields(err);
      assert.match(fields.message, /Expected a component name/);
      assert.equal(fields.column, 10);
      return true;
    },
  );
});

test('handles nested markup and whitespace-only text correctly', () => {
  const source = `<window title="T">
    <column>
       <row>
          <button>  A  </button>
       </row>
    </column>
  </window>`;
  const root = parseUi(source, { file: 'n.ui' });
  const column = root.children[0];
  assert.equal(column.children.length, 1);
  const row = column.children[0];
  const button = row.children[0];
  assert.equal(button.children[0].value, 'A');
});
