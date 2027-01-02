// Brand-colour driven Material 3 Expressive palette for the React Native host.
// Same derivation as renderer/web/theme.js (the brand primary #449966 by
// default, neutral surfaces, primary reserved for the leading action).

import type { Theme } from './types.ts';

export const DEFAULT_PRIMARY = '#449966';

interface Rgb {
  r: number;
  g: number;
  b: number;
}

const WHITE: Rgb = { r: 255, g: 255, b: 255 };
const BLACK: Rgb = { r: 0, g: 0, b: 0 };

const HEX_PATTERN = /^#(?:[0-9a-fA-F]{3}|[0-9a-fA-F]{6})$/;

export function isHexColor(value: unknown): value is string {
  return typeof value === 'string' && HEX_PATTERN.test(value.trim());
}

export function parseHexColor(value: string): Rgb {
  if (!isHexColor(value)) {
    throw new Error(`Not a hex colour: ${JSON.stringify(value)}`);
  }
  let hex = value.trim().slice(1);
  if (hex.length === 3) hex = hex.split('').map((c) => c + c).join('');
  return {
    r: Number.parseInt(hex.slice(0, 2), 16),
    g: Number.parseInt(hex.slice(2, 4), 16),
    b: Number.parseInt(hex.slice(4, 6), 16),
  };
}

export function toHex({ r, g, b }: Rgb): string {
  const part = (n: number) => Math.max(0, Math.min(255, Math.round(n))).toString(16).padStart(2, '0');
  return `#${part(r)}${part(g)}${part(b)}`.toUpperCase();
}

export function mix(a: Rgb, b: Rgb, weight: number): Rgb {
  const w = Math.max(0, Math.min(1, weight));
  return {
    r: a.r + (b.r - a.r) * w,
    g: a.g + (b.g - a.g) * w,
    b: a.b + (b.b - a.b) * w,
  };
}

/** Derives the full light palette from one brand primary (mirrors web theme.js). */
export function deriveTheme(primary: string = DEFAULT_PRIMARY): Theme {
  const base = parseHexColor(primary);
  const grey: Rgb = { r: 95, g: 95, b: 95 };       // #5F5F5F supporting text / icons
  const greyStrong: Rgb = { r: 43, g: 45, b: 44 }; // #2B2D2C on-surface
  const outline: Rgb = { r: 110, g: 110, b: 110 }; // #6E6E6E
  const neutral: Rgb = { r: 246, g: 246, b: 246 };

  return {
    primary: toHex(base),
    onPrimary: '#FFFFFF',
    primaryHover: toHex(mix(base, BLACK, 0.12)),
    primaryActive: toHex(mix(base, BLACK, 0.2)),
    primaryTint: toHex(mix(base, WHITE, 0.45)),
    primaryContainer: toHex(mix(base, WHITE, 0.8)),
    onPrimaryContainer: toHex(mix(base, BLACK, 0.62)),
    secondaryContainer: toHex(mix(base, WHITE, 0.9)),
    onSecondaryContainer: toHex(mix(base, BLACK, 0.45)),
    surface: '#FFFFFF',
    surfaceDim: toHex(mix(WHITE, base, 0.045)),
    surfaceContainerLow: toHex(mix(WHITE, base, 0.02)),
    surfaceContainer: toHex(mix(WHITE, base, 0.04)),
    surfaceContainerHigh: toHex(mix(WHITE, base, 0.07)),
    background: toHex(mix(neutral, base, 0.05)),
    onSurface: toHex(greyStrong),
    onSurfaceVariant: toHex(grey),
    outline: toHex(outline),
    outlineVariant: toHex(mix(WHITE, base, 0.16)),
    inverseSurface: toHex(mix(BLACK, base, 0.12)),
    scrim: '#000000',
    error: '#B3261E',
    onError: '#FFFFFF',
    errorContainer: '#F9DEDC',
  };
}
