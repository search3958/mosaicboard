import test from 'node:test';
import assert from 'node:assert/strict';

import {
  DEFAULT_PRIMARY,
  contrastRatio,
  deriveTheme,
  isHexColor,
  mix,
  parseHexColor,
  themeVariables,
  toHex,
} from '../renderer/web/theme.js';

test('brand primary parses and formats as a stable hex value', () => {
  assert.equal(isHexColor('#449966'), true);
  assert.equal(isHexColor('#49c'), true);
  assert.equal(isHexColor('449966'), false);
  assert.equal(isHexColor('#GGGGGG'), false);
  assert.deepEqual(parseHexColor('#449966'), { r: 68, g: 153, b: 102 });
  assert.deepEqual(parseHexColor('#fff'), { r: 255, g: 255, b: 255 });
  assert.equal(toHex({ r: 68, g: 153, b: 102 }), '#449966');
});

test('deriveTheme keeps the brand colour and derives the Material 3 tones', () => {
  const theme = deriveTheme(DEFAULT_PRIMARY);
  assert.equal(theme.primary, '#449966');
  assert.equal(theme.onPrimary, '#FFFFFF');
  assert.equal(theme.surface, '#FFFFFF');
  // Supporting text and outlines stay achromatic greys.
  assert.equal(theme.onSurfaceVariant, '#5F5F5F');
  assert.equal(theme.outline, '#6E6E6E');
  // The background is a light tint of the brand, not a grey.
  assert.notEqual(theme.background, theme.surface);
  assert.ok(contrastRatio(parseHexColor(theme.background), parseHexColor(theme.onSurface)) > 7);
  // Containers are lighter than the primary and still tinted by it.
  const container = parseHexColor(theme.primaryContainer);
  assert.ok(container.g > container.r, 'container keeps the green hue');
  assert.ok(container.r > 200, 'container is a light tint');
});

test('a different primary yields a different palette', () => {
  const green = deriveTheme('#449966');
  const orange = deriveTheme('#B24A00');
  assert.equal(orange.primary, '#B24A00');
  assert.notEqual(orange.primaryContainer, green.primaryContainer);
  assert.notEqual(orange.background, green.background);
  assert.notEqual(orange.outlineVariant, green.outlineVariant);
  assert.equal(orange.onPrimary, '#FFFFFF');
  // on-primary stays readable: at least 3:1 for the large/bold primary label.
  assert.ok(contrastRatio(parseHexColor(orange.onPrimary), parseHexColor(orange.primary)) >= 3);
});

test('theme variables cover every token the stylesheet consumes', () => {
  const variables = themeVariables(deriveTheme('#3A6DF0'));
  for (const name of ['--mb-primary', '--mb-on-primary', '--mb-primary-container', '--mb-surface',
    '--mb-background', '--mb-on-surface', '--mb-on-surface-variant', '--mb-outline', '--mb-outline-variant']) {
    assert.ok(variables[name], `missing ${name}`);
  }
  assert.equal(variables['--mb-primary'], '#3A6DF0');
});

test('mix moves a colour toward another by weight', () => {
  const white = { r: 255, g: 255, b: 255 };
  const black = { r: 0, g: 0, b: 0 };
  assert.deepEqual(mix(white, black, 0), white);
  assert.deepEqual(mix(white, black, 1), black);
  assert.deepEqual(mix(white, black, 0.5), { r: 127.5, g: 127.5, b: 127.5 });
});
