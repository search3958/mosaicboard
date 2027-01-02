// mosaicboard v6 — React Native / Expo host types.
//
// The RN host is split in two layers:
//   rn-renderer.ts  pure TypeScript: turns the live mosaicboard UI tree into a
//                   platform-neutral descriptor tree + overlay state (runs in
//                   Node for tests; no react-native import)
//   components.tsx  React Native presentation: renders descriptors with
//                   View / Text / TextInput / Pressable / ScrollView / Image ...

/** Attributes of a mosaicboard element node (already validated / localised by the runtime). */
export type MosaicAttrs = Record<string, string>;

/** A node of the runtime UI tree (subset of the fields the host reads). */
export interface MosaicNode {
  type: 'element' | 'text';
  tag?: string;
  uid?: string;
  id?: string | null;
  attrs?: MosaicAttrs;
  children?: MosaicNode[];
  value?: unknown;
  visible?: boolean;
  selected?: boolean;
  disabled?: boolean;
  handler?: string | null;
  changeHandler?: string | null;
  to?: string | null;
  toggle?: string | null;
  transition?: string | null;
  parent?: MosaicNode | null;
  location?: { file?: string; line?: number; column?: number };
}

/** Callbacks the runtime hands to renderer.mount(rootNode, callbacks). */
export interface HostCallbacks {
  onEvent?: (node: MosaicNode, type: string, event?: unknown) => void;
  onInput?: (node: MosaicNode, value: string | number) => void;
  onChange?: (node: MosaicNode, value: unknown, event?: unknown) => void;
  onBack?: () => void;
  resolveAsset?: (src: string) => string;
  appName?: string;
  appVersion?: string | null;
  direction?: 'initial' | 'forward' | 'back';
  transition?: string;
  canBack?: boolean;
  themePrimary?: string | null;
}

/** Primitive descriptor kinds rendered by components.tsx. */
export type RnPrimitive =
  | 'View'
  | 'Text'
  | 'TextInput'
  | 'Pressable'
  | 'ScrollView'
  | 'Image'
  | 'Switch'
  | 'ActivityIndicator'
  | 'Slider'
  | 'Select'
  | 'Progress'
  | 'Icon';

/** A platform-neutral descriptor: enough to draw one React Native element. */
export interface RnDescriptor {
  type: RnPrimitive;
  key: string;
  props: Record<string, unknown>;
  children: RnDescriptor[];
  /** Convenience text for Text descriptors (also kept in props.children by components). */
  text?: string;
  /** Originating mosaicboard component tag (diagnostics / tests). */
  tag?: string;
}

/** Material 3 Expressive palette derived from the brand primary. */
export interface Theme {
  primary: string;
  onPrimary: string;
  primaryHover: string;
  primaryActive: string;
  primaryTint: string;
  primaryContainer: string;
  onPrimaryContainer: string;
  secondaryContainer: string;
  onSecondaryContainer: string;
  surface: string;
  surfaceDim: string;
  surfaceContainerLow: string;
  surfaceContainer: string;
  surfaceContainerHigh: string;
  background: string;
  onSurface: string;
  onSurfaceVariant: string;
  outline: string;
  outlineVariant: string;
  inverseSurface: string;
  scrim: string;
  error: string;
  onError: string;
  errorContainer: string;
}

/** Immutable snapshot React subscribes to. */
export interface RnSnapshot {
  revision: number;
  theme: Theme;
  appName: string;
  root: RnDescriptor | null;
  direction: 'initial' | 'forward' | 'back';
  transition: string;
  alert: string | null;
  toast: { message: string; action: string | null } | null;
  error: { summary: string; detail: string } | null;
}

/** Metadata attached to every v6 host renderer by createHostRenderer(). */
export interface HostInfo {
  readonly apiVersion: number;
  readonly kind: string;
  readonly engine: string;
  readonly capabilities: Readonly<Record<string, unknown>>;
}
