// mosaicboard v6 — React Native / Expo host renderer (platform-neutral part).
//
// Implements the v6 HostRenderer contract for the runtime and produces a
// descriptor tree that components.tsx paints with React Native primitives
// (View / Text / TextInput / Pressable / ScrollView / Image / Switch ...).
//
// Design: the runtime mutates its UI tree in place (node.value, node.visible,
// DOM.* inserts, refreshes) and calls the host hooks. This host keeps the live
// tree as its source of truth and rebuilds an immutable snapshot of
// descriptors on every change; React subscribes through useSyncExternalStore.
// No react-native import lives here, so the same renderer runs in Node tests.

import { deriveTheme, DEFAULT_PRIMARY, isHexColor } from './theme.ts';
import type {
  HostCallbacks,
  HostInfo,
  MosaicNode,
  RnDescriptor,
  RnPrimitive,
  RnSnapshot,
  Theme,
} from './types.ts';

const SIZE_LADDER: Record<string, { h: number; px: number; fs: number; gap: number }> = {
  xs: { h: 32, px: 12, fs: 12, gap: 6 },
  s: { h: 40, px: 16, fs: 13, gap: 6 },
  m: { h: 48, px: 24, fs: 15, gap: 8 },
  l: { h: 56, px: 28, fs: 16, gap: 8 },
  xl: { h: 64, px: 32, fs: 18, gap: 10 },
};

// Built-in fallback glyphs for the 0f8 icon set. Expo apps can replace them
// with a real icon font by passing `renderIcon` to <MosaicHost/>.
const ICON_GLYPHS: Record<string, string> = {
  add: '+', remove: '−', close: '×', check: '✓', search: '⌕', settings: '⚙',
  person: '○', delete: '⌫', star: '★', clock: '◷', send: '➤', folder: '▸',
  upload: '↑', download: '↓', file: '▤', login: '→', logout: '←', favorite: '♥',
  flag: '⚑', brush: '✎', data: '▦', message: '✉', home: '⌂', edit: '✎',
  copy: '⧉', share: '⤴', link: '∞', menu: '≡', arrow_back: '←', arrow_forward: '→',
  more_vert: '⋮', info: 'ⓘ', warning: '⚠', refresh: '↻', play: '▶', pause: '⏸',
  stop: '■', image: '▣', camera: '◎', mic: '♪', volume: '◀', wifi: '≋',
  battery_3: '▮', battery_alert: '▯', dpad: '✛',
};

const DEFAULT_TEXT_SIZE = 15;

/** Every mosaicboard component the RN host maps to React Native primitives. */
export const RN_SUPPORTED_TAGS = Object.freeze([
  'window', 'column', 'row', 'scroll', 'frame', 'card', 'grid', 'divider', 'embed', 'space',
  'text', 'badge', 'image', 'icon', 'button', 'button-group', 'chip',
  'input', 'textarea', 'checkbox', 'switch', 'radio-group', 'radio', 'slider', 'select', 'option',
  'progress', 'list', 'list-item', 'accordion', 'accordion-item', 'sidebar',
  'fab', 'fab-action', 'tabs', 'tab', 'toolbar',
  'bottom-sheet', 'bottom-nav', 'bottom-nav-item', 'chat-bubble',
]);

/**
 * Known approximations of the RN host compared to the Web host (v6.0).
 * Everything else follows the shared UI language and Material 3 palette.
 */
export const RN_HOST_LIMITS = Object.freeze({
  motion: 'screen swaps are atomic (no container-transform transition); overlays appear without blur morph',
  squircle: 'continuous corners are approximated with borderRadius',
  sortableList: 'list rows render in document order; drag reordering is not wired on RN yet',
  domApi: 'DOM.* tree operations are reflected through snapshot rebuilds (no HTML fragments)',
  icons: '0f8 icon names render as fallback glyphs unless renderIcon is provided',
});

interface BuildContext {
  theme: Theme;
  callbacks: HostCallbacks;
  host: RnHostRenderer;
  depth: number;
  group?: MosaicNode | null;
  index?: number;
}

/** Builds the descriptor tree for a runtime UI node. */
export function buildDescriptor(node: MosaicNode | null | undefined, ctx: BuildContext): RnDescriptor | null {
  if (!node) return null;
  if (node.type === 'text') {
    return textDescriptor(`text:${ctx.index ?? 0}`, String(node.value ?? ''), {}, ctx);
  }
  if (node.visible === false && (node.tag === 'sidebar' || node.tag === 'bottom-sheet' || node.tag === 'accordion-item')) {
    return null;
  }
  return buildElement(node, ctx);
}

function buildElement(node: MosaicNode, ctx: BuildContext): RnDescriptor | null {
  const tag = node.tag ?? 'view';
  const a = node.attrs ?? {};
  const theme = ctx.theme;
  const key = keyOf(node, ctx);
  const sub = (index: number, extra: Partial<BuildContext> = {}): BuildContext => ({
    ...ctx, depth: ctx.depth + 1, index, ...extra,
  });

  switch (tag) {
    case 'window': {
      const isRoot = ctx.depth === 0;
      const els = elementChildren(node);
      const flow: RnDescriptor[] = [];
      const overlays: RnDescriptor[] = [];
      els.forEach((child, i) => {
        const desc = buildDescriptor(child, sub(i));
        if (!desc) return;
        if (isRoot && (child.tag === 'sidebar' || child.tag === 'bottom-sheet' || child.tag === 'fab' || child.tag === 'bottom-nav')) {
          overlays.push(desc);
        } else {
          flow.push(desc);
        }
      });
      if (!isRoot) {
        return el('View', key, {
          style: {
            backgroundColor: theme.surface,
            borderRadius: 16,
            overflow: 'hidden',
            paddingTop: 8,
            paddingHorizontal: 20,
            paddingBottom: 40,
          },
        }, flow, { tag });
      }
      const content = el('ScrollView', `${key}:content`, {
        style: { flex: 1 },
        contentContainerStyle: { paddingTop: 8, paddingHorizontal: 20, paddingBottom: 40 },
        hostScrollKey: 'window',
        restoreToken: ctx.host.getRestoreToken(),
        onScroll: (event: ScrollEventLike) => ctx.host.reportScroll('window', event?.nativeEvent?.contentOffset?.y ?? 0),
        scrollEventThrottle: 16,
      }, flow, { tag: 'window-content' });
      return el('View', key, {
        style: { flex: 1, backgroundColor: theme.surface },
      }, [content, ...overlays], { tag });
    }

    case 'column': {
      const padding = num(a, 'padding');
      return el('View', key, {
        style: {
          flexDirection: 'column',
          gap: num(a, 'spacing') ?? 16,
          ...(padding !== undefined ? { padding } : {}),
          ...sizeStyle(a),
        },
      }, childrenOf(node, ctx), { tag });
    }

    case 'row': {
      return el('View', key, {
        style: {
          flexDirection: 'row',
          alignItems: 'center',
          flexWrap: 'wrap',
          gap: num(a, 'spacing') ?? 10,
          ...(num(a, 'padding') !== undefined ? { padding: num(a, 'padding') } : {}),
          ...sizeStyle(a),
        },
      }, childrenOf(node, ctx), { tag });
    }

    case 'scroll': {
      return el('ScrollView', key, {
        style: { ...sizeStyle(a), flexGrow: 1 },
        contentContainerStyle: {
          gap: num(a, 'spacing') ?? 12,
          ...(num(a, 'padding') !== undefined ? { padding: num(a, 'padding') } : {}),
        },
        hostScrollKey: scrollKey(node),
        restoreToken: ctx.host.getRestoreToken(),
        onScroll: (event: ScrollEventLike) => ctx.host.reportScroll(scrollKey(node), event?.nativeEvent?.contentOffset?.y ?? 0),
        scrollEventThrottle: 16,
      }, childrenOf(node, ctx), { tag });
    }

    case 'frame':
      return el('View', key, {
        style: {
          position: 'relative',
          ...(num(a, 'padding') !== undefined ? { padding: num(a, 'padding') } : {}),
          ...sizeStyle(a),
        },
      }, childrenOf(node, ctx), { tag });

    case 'card': {
      const els = elementChildren(node);
      const padding = num(a, 'padding') ?? 20;
      const gap = num(a, 'spacing') ?? 12;
      const firstIsImage = els[0]?.tag === 'image';
      if (firstIsImage) {
        const cover = buildDescriptor(els[0], sub(0));
        const rest = els.slice(1).map((c, i) => buildDescriptor(c, sub(i + 1))).filter(Boolean) as RnDescriptor[];
        return el('View', key, {
          style: { backgroundColor: theme.surface, borderRadius: 20, overflow: 'hidden', elevation: 1, ...sizeStyle(a) },
        }, [
          cover ? withStyle(cover, { width: '100%', height: num(els[0].attrs ?? {}, 'height') ?? 150, borderTopLeftRadius: 20, borderTopRightRadius: 20 }) : null,
          el('View', `${key}:body`, { style: { padding, gap } }, rest, { tag: 'card-body' }),
        ].filter(Boolean) as RnDescriptor[], { tag });
      }
      return el('View', key, {
        style: { backgroundColor: theme.surface, borderRadius: 20, padding, gap, elevation: 1, ...sizeStyle(a) },
      }, childrenOf(node, ctx), { tag });
    }

    case 'grid': {
      const cols = num(a, 'columns');
      const gap = num(a, 'spacing') ?? 12;
      const els = elementChildren(node);
      const cell = cols && cols > 0 ? `${Math.max(10, Math.floor(100 / cols) - 3)}%` : undefined;
      const kids = els.map((c, i) => {
        const d = buildDescriptor(c, sub(i));
        if (!d) return null;
        return withStyle(d, cell ? { flexBasis: cell, flexGrow: 1 } : { flexGrow: 1, flexBasis: 140 });
      }).filter(Boolean) as RnDescriptor[];
      return el('View', key, {
        style: {
          flexDirection: 'row', flexWrap: 'wrap', gap,
          ...(num(a, 'padding') !== undefined ? { padding: num(a, 'padding') } : {}),
          ...sizeStyle(a),
        },
      }, kids, { tag });
    }

    case 'divider':
      return el('View', key, {
        style: { height: num(a, 'height') ?? 1, backgroundColor: theme.outlineVariant, alignSelf: 'stretch', ...sizeStyle(a) },
      }, [], { tag });

    case 'space':
      return el('View', key, {
        style: { width: num(a, 'width') ?? 1, height: num(a, 'height') ?? 8 },
      }, [], { tag });

    case 'embed':
      return el('View', key, {
        style: { ...sizeStyle(a), overflow: 'hidden', borderRadius: 16 },
      }, childrenOf(node, ctx), { tag });

    case 'text': {
      const size = num(a, 'size') ?? DEFAULT_TEXT_SIZE;
      const text = textOf(node);
      return el('Text', key, {
        style: { color: theme.onSurface, fontSize: size, lineHeight: Math.round(size * 1.5), ...sizeStyle(a) },
      }, [], { tag, text });
    }

    case 'badge': {
      const size = num(a, 'size') ?? 11;
      return el('Text', key, {
        style: {
          alignSelf: 'flex-start', color: theme.onPrimaryContainer, backgroundColor: theme.primaryContainer,
          fontSize: size, fontWeight: '600', borderRadius: 999, paddingHorizontal: 8, paddingVertical: 2,
          overflow: 'hidden', ...sizeStyle(a),
        },
      }, [], { tag, text: textOf(node) });
    }

    case 'image': {
      const src = a.src ?? '';
      return el('Image', key, {
        source: { uri: ctx.callbacks.resolveAsset?.(src) ?? src },
        resizeMode: 'cover',
        accessibilityLabel: a.alt ?? node.id ?? undefined,
        style: { width: num(a, 'width') ?? '100%', height: num(a, 'height') ?? 160, borderRadius: 12 },
      }, [], { tag });
    }

    case 'icon': {
      const size = num(a, 'size') ?? 22;
      return iconDescriptor(key, a.name ?? '', size, theme.onSurfaceVariant, ctx, a.name ?? '');
    }

    case 'button':
      return buildButton(node, ctx, key);

    case 'button-group':
      return el('View', key, {
        style: {
          flexDirection: 'row', alignItems: 'center', flexWrap: 'wrap',
          gap: num(a, 'spacing') ?? 8,
          ...(num(a, 'padding') !== undefined ? { padding: num(a, 'padding') } : {}),
          ...sizeStyle(a),
        },
      }, childrenOf(node, ctx), { tag });

    case 'chip': {
      const label = textOf(node);
      const selected = bool(a, 'selected');
      const size = SIZE_LADDER[a.size ?? 's'] ?? SIZE_LADDER.s;
      const kids: RnDescriptor[] = [];
      if (a.icon) kids.push(iconDescriptor(`${key}:icon`, a.icon, size.fs + 5, selected ? theme.onPrimaryContainer : theme.onSurfaceVariant, ctx));
      if (label) kids.push(el('Text', `${key}:label`, { style: { color: selected ? theme.onPrimaryContainer : theme.onSurface, fontSize: size.fs, fontWeight: '500' } }, [], { text: label }));
      return el('Pressable', key, {
        onPress: () => ctx.callbacks.onEvent?.(node, 'click'),
        accessibilityRole: 'button',
        accessibilityLabel: label || a.icon || node.id || undefined,
        style: {
          flexDirection: 'row', alignItems: 'center', gap: 8, alignSelf: 'flex-start',
          minHeight: 36, paddingHorizontal: 14, borderRadius: 999,
          backgroundColor: selected ? theme.primaryContainer : theme.surfaceContainerHigh,
          ...(selected ? {} : { borderWidth: 1, borderColor: theme.outlineVariant }),
          ...sizeStyle(a),
        },
      }, kids, { tag });
    }

    case 'input':
    case 'textarea': {
      const isTextarea = tag === 'textarea';
      const props: Record<string, unknown> = {
        value: String(node.value ?? ''),
        placeholder: a.placeholder ?? '',
        placeholderTextColor: theme.onSurfaceVariant,
        onChangeText: (text: string) => ctx.callbacks.onInput?.(node, text),
        style: {
          minHeight: isTextarea ? 96 : 52,
          paddingHorizontal: 14,
          paddingVertical: isTextarea ? 10 : 0,
          backgroundColor: theme.surfaceContainerHigh,
          borderBottomWidth: 1,
          borderBottomColor: theme.outlineVariant,
          color: theme.onSurface,
          fontSize: num(a, 'size') ?? 16,
          borderRadius: 4,
          ...(isTextarea ? { textAlignVertical: 'top' } : {}),
          ...sizeStyle(a),
        },
        accessibilityLabel: a.placeholder ?? node.id ?? undefined,
      };
      if (isTextarea) {
        props.multiline = true;
        props.numberOfLines = num(a, 'rows') ?? 3;
      }
      if (node.changeHandler !== null && node.changeHandler !== undefined) {
        props.onEndEditing = () => ctx.callbacks.onEvent?.(node, 'change');
        if (!isTextarea) props.onSubmitEditing = () => ctx.callbacks.onEvent?.(node, 'change');
      }
      return el('TextInput', key, props, [], { tag });
    }

    case 'checkbox': {
      const checked = Boolean(node.value);
      const label = textOf(node);
      const kids: RnDescriptor[] = [
        el('View', `${key}:box`, {
          style: {
            width: 20, height: 20, borderRadius: 5, borderWidth: 2,
            borderColor: checked ? theme.primary : theme.outline,
            backgroundColor: checked ? theme.primary : 'transparent',
            alignItems: 'center', justifyContent: 'center',
          },
        }, checked ? [el('Text', `${key}:check`, { style: { color: theme.onPrimary, fontSize: 14, fontWeight: '700', lineHeight: 16 } }, [], { text: '✓' })] : [], { tag: 'checkbox-box' }),
      ];
      if (label) kids.push(el('Text', `${key}:label`, { style: { color: theme.onSurface, fontSize: 15 } }, [], { text: label }));
      return el('Pressable', key, {
        onPress: () => ctx.callbacks.onChange?.(node, !checked),
        accessibilityRole: 'checkbox',
        accessibilityState: { checked },
        style: { flexDirection: 'row', alignItems: 'center', gap: 10, alignSelf: 'flex-start', ...sizeStyle(a) },
      }, kids, { tag });
    }

    case 'switch': {
      const value = Boolean(node.value);
      const label = textOf(node);
      const toggle = el('Switch', `${key}:toggle`, {
        value,
        onValueChange: (next: boolean) => ctx.callbacks.onChange?.(node, next),
        trackColor: { false: theme.outlineVariant, true: theme.primaryTint },
        thumbColor: value ? theme.primary : '#F4F4F4',
      }, [], { tag: 'switch-input' });
      if (!label) return toggle;
      return el('View', key, {
        style: { flexDirection: 'row', alignItems: 'center', gap: 10, alignSelf: 'flex-start', ...sizeStyle(a) },
      }, [
        el('Text', `${key}:label`, { style: { color: theme.onSurface, fontSize: 15 } }, [], { text: label }),
        toggle,
      ], { tag });
    }

    case 'radio-group': {
      const groupCtx = sub(0, { group: node });
      return el('View', key, {
        style: { flexDirection: 'column', gap: num(a, 'spacing') ?? 8, ...(num(a, 'padding') !== undefined ? { padding: num(a, 'padding') } : {}), ...sizeStyle(a) },
      }, elementChildren(node).map((c, i) => buildDescriptor(c, { ...groupCtx, index: i })).filter(Boolean) as RnDescriptor[], { tag });
    }

    case 'radio': {
      const selected = String(ctx.group?.value ?? '') === String(a.value ?? '');
      const label = textOf(node) || String(a.value ?? '');
      return el('Pressable', key, {
        onPress: () => ctx.callbacks.onChange?.(ctx.group ?? node, String(a.value ?? '')),
        accessibilityRole: 'radio',
        accessibilityState: { selected },
        style: { flexDirection: 'row', alignItems: 'center', gap: 10, alignSelf: 'flex-start' },
      }, [
        el('View', `${key}:circle`, {
          style: { width: 20, height: 20, borderRadius: 10, borderWidth: 2, borderColor: selected ? theme.primary : theme.outline, alignItems: 'center', justifyContent: 'center' },
        }, selected ? [el('View', `${key}:dot`, { style: { width: 10, height: 10, borderRadius: 5, backgroundColor: theme.primary } }, [], {})] : [], { tag: 'radio-circle' }),
        el('Text', `${key}:label`, { style: { color: theme.onSurface, fontSize: 15 } }, [], { text: label }),
      ], { tag });
    }

    case 'slider': {
      const min = num(a, 'min') ?? 0;
      const max = num(a, 'max') ?? 100;
      const value = typeof node.value === 'number' ? node.value : Number(node.value ?? min);
      return el('Slider', key, {
        value: Number.isFinite(value) ? value : min,
        min,
        max,
        step: num(a, 'step') ?? 1,
        width: num(a, 'width'),
        height: num(a, 'height') ?? 40,
        onChange: (next: number) => ctx.callbacks.onInput?.(node, next),
        onComplete: (next: number) => {
          ctx.callbacks.onInput?.(node, next);
          if (node.changeHandler !== null && node.changeHandler !== undefined) ctx.callbacks.onEvent?.(node, 'change');
        },
      }, [], { tag });
    }

    case 'select': {
      const options = elementChildren(node)
        .filter((c) => c.tag === 'option')
        .map((c) => ({ value: String(c.attrs?.value ?? ''), label: textOf(c) || String(c.attrs?.value ?? '') }));
      const selected = String(node.value ?? options[0]?.value ?? '');
      return el('Select', key, {
        value: selected,
        options,
        onChange: (next: string) => ctx.callbacks.onChange?.(node, next),
        style: {
          ...sizeStyle(a),
          ...(num(a, 'width') === undefined ? { alignSelf: 'stretch' } : {}),
        },
      }, [], { tag });
    }

    case 'option':
      return el('Text', key, { style: { color: theme.onSurface, fontSize: 15 } }, [], { tag, text: textOf(node) || String(a.value ?? '') });

    case 'progress': {
      const indeterminate = bool(a, 'indeterminate');
      const variant = a.variant ?? 'circular';
      const value = Number(node.value ?? 0);
      const max = num(a, 'max') ?? 100;
      return el('Progress', key, {
        indeterminate,
        variant,
        value: Number.isFinite(value) ? value : 0,
        max: max > 0 ? max : 100,
        width: num(a, 'width'),
        height: num(a, 'height'),
      }, [], { tag });
    }

    case 'list': {
      const els = elementChildren(node).filter((c) => c.tag === 'list-item');
      const kids = els.map((c, i) => {
        const d = buildDescriptor(c, sub(i));
        if (!d) return null;
        return i === 0 ? d : withStyle(d, { borderTopWidth: 1, borderTopColor: theme.outlineVariant });
      }).filter(Boolean) as RnDescriptor[];
      return el('View', key, {
        style: {
          flexDirection: 'column', backgroundColor: theme.surface, borderRadius: 16, overflow: 'hidden', elevation: 1,
          ...(num(a, 'padding') !== undefined ? { padding: num(a, 'padding') } : {}),
          ...sizeStyle(a),
        },
      }, kids, { tag });
    }

    case 'list-item': {
      const label = textOf(node);
      const interactive = node.handler !== null || node.to !== null || node.toggle !== null;
      const kids: RnDescriptor[] = [];
      if (a.icon) kids.push(iconDescriptor(`${key}:icon`, a.icon, 22, theme.onSurfaceVariant, ctx));
      if (label) kids.push(el('Text', `${key}:label`, { style: { color: theme.onSurface, fontSize: 16, flexShrink: 1 } }, [], { text: label }));
      const trailing = elementChildren(node).map((c, i) => buildDescriptor(c, sub(i + 1))).filter(Boolean) as RnDescriptor[];
      if (trailing.length) kids.push(el('View', `${key}:trailing`, { style: { marginLeft: 'auto', flexDirection: 'row', alignItems: 'center', gap: 10 } }, trailing, { tag: 'list-item-trailing' }));
      else if (node.to !== null && node.to !== undefined) kids.push(el('Text', `${key}:chevron`, { style: { marginLeft: 'auto', color: theme.onSurfaceVariant, fontSize: 18 } }, [], { text: '›' }));
      const props: Record<string, unknown> = {
        style: {
          flexDirection: 'row', alignItems: 'center', gap: 12, minHeight: 60,
          paddingVertical: 14, paddingHorizontal: 20, backgroundColor: theme.surface, ...sizeStyle(a),
        },
        accessibilityRole: interactive ? 'button' : undefined,
        accessibilityLabel: label || node.id || undefined,
      };
      if (interactive) props.onPress = () => ctx.callbacks.onEvent?.(node, 'click');
      return el('Pressable', key, props, kids, { tag });
    }

    case 'accordion': {
      const els = elementChildren(node).filter((c) => c.tag === 'accordion-item');
      const kids = els.map((c, i) => {
        const d = buildDescriptor(c, sub(i));
        if (!d) return null;
        return i === 0 ? d : withStyle(d, { borderTopWidth: 1, borderTopColor: theme.outlineVariant });
      }).filter(Boolean) as RnDescriptor[];
      return el('View', key, {
        style: { flexDirection: 'column', backgroundColor: theme.surface, borderRadius: 16, overflow: 'hidden', elevation: 1, ...(num(a, 'padding') !== undefined ? { padding: num(a, 'padding') } : {}), ...sizeStyle(a) },
      }, kids, { tag });
    }

    case 'accordion-item': {
      const open = node.visible === true || Boolean(node.value);
      const title = a.title ?? '';
      const header = el('Pressable', `${key}:header`, {
        onPress: () => ctx.callbacks.onChange?.(node, !open),
        accessibilityRole: 'button',
        accessibilityState: { expanded: open },
        style: { flexDirection: 'row', alignItems: 'center', justifyContent: 'space-between', minHeight: 52, paddingHorizontal: 16, paddingVertical: 12, gap: 12 },
      }, [
        el('Text', `${key}:title`, { style: { color: theme.onSurface, fontSize: 15, fontWeight: '600', flexShrink: 1 } }, [], { text: title }),
        el('Text', `${key}:chevron`, { style: { color: theme.onSurfaceVariant, fontSize: 16 } }, [], { text: open ? '▾' : '▸' }),
      ], { tag: 'accordion-header' });
      const kids: RnDescriptor[] = [header];
      if (open) {
        kids.push(el('View', `${key}:body`, { style: { paddingHorizontal: 16, paddingBottom: 16, gap: 10 } }, childrenOf(node, ctx), { tag: 'accordion-body' }));
      }
      return el('View', key, { style: { flexDirection: 'column' } }, kids, { tag });
    }

    case 'sidebar': {
      if (!node.visible) return null;
      const width = num(a, 'width') ?? 320;
      return el('View', key, {
        style: { position: 'absolute', top: 0, left: 0, right: 0, bottom: 0, zIndex: 40, elevation: 8 },
      }, [
        el('Pressable', `${key}:scrim`, {
          accessibilityLabel: 'close sidebar',
          onPress: () => ctx.callbacks.onChange?.(node, false),
          style: { position: 'absolute', top: 0, left: 0, right: 0, bottom: 0, backgroundColor: 'rgba(0,0,0,0.32)' },
        }, [], { tag: 'sidebar-scrim' }),
        el('View', `${key}:panel`, {
          style: {
            position: 'absolute', top: 0, left: 0, bottom: 0, width,
            backgroundColor: theme.surface, padding: num(a, 'padding') ?? 16, gap: num(a, 'spacing') ?? 12,
          },
        }, childrenOf(node, ctx), { tag: 'sidebar-panel' }),
      ], { tag });
    }

    case 'bottom-sheet': {
      if (!node.visible) return null;
      return el('View', key, {
        style: { position: 'absolute', top: 0, left: 0, right: 0, bottom: 0, zIndex: 45, elevation: 8, justifyContent: 'flex-end' },
      }, [
        el('Pressable', `${key}:scrim`, {
          accessibilityLabel: 'close sheet',
          onPress: () => ctx.callbacks.onChange?.(node, false),
          style: { position: 'absolute', top: 0, left: 0, right: 0, bottom: 0, backgroundColor: 'rgba(0,0,0,0.32)' },
        }, [], { tag: 'bottom-sheet-scrim' }),
        el('View', `${key}:panel`, {
          style: {
            backgroundColor: theme.surface, borderTopLeftRadius: 24, borderTopRightRadius: 24,
            padding: num(a, 'padding') ?? 20, gap: num(a, 'spacing') ?? 12,
            ...(num(a, 'width') !== undefined ? { width: num(a, 'width'), alignSelf: 'center' } : {}),
          },
        }, [
          a.title ? el('Text', `${key}:title`, { style: { color: theme.onSurface, fontSize: 18, fontWeight: '600' } }, [], { text: a.title }) : null,
          ...childrenOf(node, ctx),
        ].filter(Boolean) as RnDescriptor[], { tag: 'bottom-sheet-panel' }),
      ], { tag });
    }

    case 'fab': {
      const actions = elementChildren(node).filter((c) => c.tag === 'fab-action');
      const open = ctx.host.isFabOpen(key);
      const size = a.size === 's' ? 44 : a.size === 'l' ? 64 : 56;
      const iconName = a.icon ?? 'add';
      const kids: RnDescriptor[] = [];
      if (actions.length > 0 && open) {
        kids.push(el('View', `${key}:actions`, { style: { gap: 8, alignItems: 'flex-end', marginBottom: 8 } },
          actions.map((act, i) => buildDescriptor(act, sub(i))).filter(Boolean) as RnDescriptor[], { tag: 'fab-actions' }));
      }
      kids.push(el('Pressable', `${key}:button`, {
        accessibilityRole: 'button',
        accessibilityLabel: a.label ?? iconName,
        onPress: () => {
          if (actions.length > 0) ctx.host.toggleFab(key);
          else ctx.callbacks.onEvent?.(node, 'click');
        },
        style: {
          width: size, height: size, borderRadius: size / 2, alignItems: 'center', justifyContent: 'center',
          backgroundColor: theme.primaryContainer, elevation: 3,
        },
      }, [iconDescriptor(`${key}:icon`, actions.length > 0 && open ? 'close' : iconName, size * 0.42, theme.onPrimaryContainer, ctx)], { tag: 'fab-button' }));
      return el('View', key, {
        style: { position: 'absolute', right: 20, bottom: 24, alignItems: 'flex-end', zIndex: 30, elevation: 6 },
      }, kids, { tag });
    }

    case 'fab-action': {
      const label = a.label ?? '';
      const kids: RnDescriptor[] = [];
      if (a.icon) kids.push(iconDescriptor(`${key}:icon`, a.icon, 20, theme.onSurfaceVariant, ctx));
      kids.push(el('Text', `${key}:label`, { style: { color: theme.onSurface, fontSize: 14, fontWeight: '500' } }, [], { text: label }));
      return el('Pressable', key, {
        onPress: () => ctx.callbacks.onEvent?.(node, 'click'),
        accessibilityRole: 'button',
        accessibilityLabel: label,
        style: { flexDirection: 'row', alignItems: 'center', gap: 8, backgroundColor: theme.surface, borderRadius: 999, paddingHorizontal: 14, minHeight: 40, elevation: 2 },
      }, kids, { tag });
    }

    case 'tabs': {
      const tabs = elementChildren(node).filter((c) => c.tag === 'tab');
      const values = tabs.map((t) => String(t.attrs?.value ?? ''));
      const activeValue = String(node.value ?? values[0] ?? '');
      const kids = tabs.map((tabNode, i) => {
        const value = String(tabNode.attrs?.value ?? '');
        const active = value === activeValue;
        const label = textOf(tabNode) || tabNode.attrs?.label || value;
        const tabKids: RnDescriptor[] = [];
        if (tabNode.attrs?.icon) tabKids.push(iconDescriptor(`${key}:tab${i}:icon`, tabNode.attrs.icon, 20, active ? theme.primary : theme.onSurfaceVariant, ctx));
        tabKids.push(el('Text', `${key}:tab${i}:label`, { style: { color: active ? theme.primary : theme.onSurfaceVariant, fontSize: 14, fontWeight: active ? '600' : '500' } }, [], { text: label }));
        return el('Pressable', `${key}:tab:${tabNode.uid ?? i}`, {
          accessibilityRole: 'tab',
          accessibilityState: { selected: active },
          onPress: () => {
            if (value !== activeValue) ctx.callbacks.onChange?.(node, value);
            if (tabNode.handler !== null || tabNode.to !== null) ctx.callbacks.onEvent?.(tabNode, 'click');
          },
          style: {
            flexDirection: 'row', alignItems: 'center', justifyContent: 'center', gap: 6,
            paddingHorizontal: 16, minHeight: 44,
            borderBottomWidth: 3, borderBottomColor: active ? theme.primary : 'transparent',
          },
        }, tabKids, { tag: 'tab' });
      });
      return el('View', key, {
        style: { flexDirection: 'row', alignItems: 'center', gap: 4, ...sizeStyle(a) },
      }, kids, { tag });
    }

    case 'tab':
      return el('Text', key, { style: { color: theme.onSurface, fontSize: 14 } }, [], { tag, text: textOf(node) || String(a.value ?? '') });

    case 'toolbar': {
      const kids: RnDescriptor[] = [];
      if (a.title) kids.push(el('Text', `${key}:title`, { style: { color: theme.onSurface, fontSize: 20, fontWeight: '500', flexShrink: 1 } }, [], { text: a.title }));
      kids.push(...childrenOf(node, ctx));
      return el('View', key, {
        style: {
          flexDirection: 'row', alignItems: 'center', flexWrap: 'wrap', gap: num(a, 'spacing') ?? 8,
          padding: num(a, 'padding') ?? 8, minHeight: 56, ...sizeStyle(a),
        },
      }, kids, { tag });
    }

    case 'bottom-nav': {
      const items = elementChildren(node).filter((c) => c.tag === 'bottom-nav-item');
      const values = items.map((it) => String(it.attrs?.value ?? ''));
      const activeValue = String(node.value ?? values[0] ?? '');
      const kids = items.map((item, i) => {
        const value = String(item.attrs?.value ?? '');
        const active = value === activeValue || (!values.includes(activeValue) && i === 0);
        const label = item.attrs?.label ?? textOf(item) ?? '';
        const itemKids: RnDescriptor[] = [];
        if (item.attrs?.icon) itemKids.push(iconDescriptor(`${key}:item${i}:icon`, item.attrs.icon, 22, active ? theme.primary : theme.onSurfaceVariant, ctx));
        itemKids.push(el('Text', `${key}:item${i}:label`, { style: { color: active ? theme.primary : theme.onSurfaceVariant, fontSize: 11, fontWeight: active ? '600' : '500' } }, [], { text: label }));
        return el('Pressable', `${key}:item:${item.uid ?? i}`, {
          accessibilityRole: 'tab',
          accessibilityLabel: label,
          accessibilityState: { selected: active },
          onPress: () => {
            if (value !== activeValue) ctx.callbacks.onChange?.(node, value);
            if (item.handler !== null || item.to !== null) ctx.callbacks.onEvent?.(item, 'click');
          },
          style: { flex: 1, alignItems: 'center', justifyContent: 'center', gap: 2, paddingVertical: 8, minHeight: 60 },
        }, itemKids, { tag: 'bottom-nav-item' });
      });
      return el('View', key, {
        style: {
          position: 'absolute', left: 0, right: 0, bottom: 0, flexDirection: 'row', alignItems: 'center',
          backgroundColor: theme.surface, borderTopWidth: 1, borderTopColor: theme.outlineVariant,
          paddingBottom: 8, ...sizeStyle(a),
        },
      }, kids, { tag });
    }

    case 'bottom-nav-item': {
      const label = a.label ?? textOf(node);
      return el('Pressable', key, {
        onPress: () => ctx.callbacks.onEvent?.(node, 'click'),
        accessibilityRole: 'button',
        accessibilityLabel: label,
        style: { flex: 1, alignItems: 'center', gap: 2, paddingVertical: 8 },
      }, [
        a.icon ? iconDescriptor(`${key}:icon`, a.icon, 22, theme.onSurfaceVariant, ctx) : null,
        el('Text', `${key}:label`, { style: { color: theme.onSurfaceVariant, fontSize: 11 } }, [], { text: label }),
      ].filter(Boolean) as RnDescriptor[], { tag });
    }

    case 'chat-bubble': {
      const sent = a.side === 'sent';
      const kids: RnDescriptor[] = [];
      if (a.author) kids.push(el('Text', `${key}:author`, { style: { color: theme.onSurfaceVariant, fontSize: 12, marginBottom: 2 } }, [], { text: a.author }));
      kids.push(el('View', `${key}:bubble`, {
        style: {
          maxWidth: '80%', paddingHorizontal: 14, paddingVertical: 10, borderRadius: 18,
          backgroundColor: sent ? theme.primary : theme.primaryContainer, gap: 4,
        },
      }, [
        textOf(node) ? el('Text', `${key}:text`, { style: { color: sent ? theme.onPrimary : theme.onPrimaryContainer, fontSize: 15, lineHeight: 22 } }, [], { text: textOf(node) }) : null,
        ...childrenOf(node, ctx),
      ].filter(Boolean) as RnDescriptor[], { tag: 'chat-bubble-body' }));
      if (a.time) kids.push(el('Text', `${key}:time`, { style: { color: theme.onSurfaceVariant, fontSize: 11, marginTop: 2 } }, [], { text: a.time }));
      return el('View', key, {
        style: { alignItems: sent ? 'flex-end' : 'flex-start', gap: 2, ...(a.width ? { width: num(a, 'width') } : {}) },
      }, kids, { tag });
    }

    default:
      return el('View', key, { style: { ...sizeStyle(a) } }, childrenOf(node, ctx), { tag });
  }
}

function buildButton(node: MosaicNode, ctx: BuildContext, key: string): RnDescriptor {
  const a = node.attrs ?? {};
  const theme = ctx.theme;
  const sizeKey = a.size ?? 'm';
  const tok = SIZE_LADDER[sizeKey] ?? SIZE_LADDER.m;
  const variant = a.variant ?? 'filled';
  const palettes: Record<string, { bg: string; fg: string; border?: string }> = {
    filled: { bg: theme.primary, fg: theme.onPrimary },
    tonal: { bg: theme.secondaryContainer, fg: theme.onSecondaryContainer },
    outlined: { bg: 'transparent', fg: theme.primary, border: theme.outline },
    text: { bg: 'transparent', fg: theme.primary },
    elevated: { bg: theme.surface, fg: theme.primary },
  };
  const palette = palettes[variant] ?? palettes.filled;
  const label = textOf(node);
  const iconName = a.icon;
  const iconEnd = a['icon-end'];
  const iconOnly = !label && Boolean(iconName || iconEnd);
  const selected = bool(a, 'selected');
  const style: Record<string, unknown> = {
    flexDirection: 'row', alignItems: 'center', justifyContent: 'center', gap: tok.gap,
    minHeight: tok.h, paddingHorizontal: tok.px, borderRadius: 999,
    backgroundColor: selected ? theme.primaryContainer : palette.bg,
    ...(palette.border ? { borderWidth: 1, borderColor: palette.border } : {}),
    ...(variant === 'elevated' ? { elevation: 2 } : {}),
    ...(bool(a, 'disabled') ? { opacity: 0.38 } : {}),
  };
  if (selected) palette.fg = theme.onPrimaryContainer;
  if (iconOnly) { style.width = tok.h; style.paddingHorizontal = 0; }
  if (num(a, 'width') !== undefined) style.width = num(a, 'width');
  if (num(a, 'height') !== undefined) style.minHeight = num(a, 'height');
  const kids: RnDescriptor[] = [];
  if (iconName) kids.push(iconDescriptor(`${key}:icon`, iconName, tok.fs + 5, palette.fg, ctx));
  if (label) kids.push(el('Text', `${key}:label`, { style: { color: palette.fg, fontSize: tok.fs, fontWeight: '600' } }, [], { text: label }));
  if (iconEnd) kids.push(iconDescriptor(`${key}:icon-end`, iconEnd, tok.fs + 5, palette.fg, ctx));
  return el('Pressable', key, {
    onPress: () => ctx.callbacks.onEvent?.(node, 'click'),
    disabled: bool(a, 'disabled'),
    accessibilityRole: 'button',
    accessibilityLabel: label || iconName || node.id || undefined,
    style,
  }, kids, { tag: 'button' });
}

function iconDescriptor(key: string, name: string, size: number, color: string, ctx: BuildContext, label?: string): RnDescriptor {
  return el('Icon', key, {
    name,
    size,
    color,
    glyph: ICON_GLYPHS[name] ?? '•',
    accessibilityLabel: label ?? name,
  }, [], { tag: 'icon' });
}

function textDescriptor(key: string, text: string, style: Record<string, unknown>, ctx: BuildContext): RnDescriptor {
  return el('Text', key, {
    style: { color: ctx.theme.onSurface, fontSize: DEFAULT_TEXT_SIZE, ...style },
  }, [], { tag: '#text', text });
}

function el(
  type: RnPrimitive,
  key: string,
  props: Record<string, unknown>,
  children: RnDescriptor[] = [],
  extra: { tag?: string; text?: string } = {},
): RnDescriptor {
  return { type, key, props, children, ...extra };
}

function withStyle(desc: RnDescriptor, extra: Record<string, unknown>): RnDescriptor {
  const current = (desc.props.style && typeof desc.props.style === 'object') ? desc.props.style as Record<string, unknown> : {};
  return { ...desc, props: { ...desc.props, style: { ...current, ...extra } } };
}

function keyOf(node: MosaicNode, ctx: BuildContext): string {
  if (node.uid) return node.uid;
  if (node.id) return node.id;
  return `${node.tag ?? 'node'}:${ctx.index ?? 0}`;
}

function scrollKey(node: MosaicNode): string {
  return `scroll:${node.uid ?? node.id ?? '0'}`;
}

function elementChildren(node: MosaicNode): MosaicNode[] {
  return (node.children ?? []).filter((c) => c && c.type === 'element');
}

function childrenOf(node: MosaicNode, ctx: BuildContext): RnDescriptor[] {
  const out: RnDescriptor[] = [];
  (node.children ?? []).forEach((child, i) => {
    const desc = buildDescriptor(child, { ...ctx, index: i, depth: ctx.depth + 1 });
    if (desc) out.push(desc);
  });
  return out;
}

function num(a: Record<string, string>, name: string): number | undefined {
  if (a[name] === undefined) return undefined;
  const n = Number(a[name]);
  return Number.isFinite(n) ? n : undefined;
}

function bool(a: Record<string, string>, name: string): boolean {
  return a[name] === 'true';
}

function sizeStyle(a: Record<string, string>): Record<string, unknown> {
  const style: Record<string, unknown> = {};
  if (num(a, 'width') !== undefined) style.width = num(a, 'width');
  if (num(a, 'height') !== undefined) style.height = num(a, 'height');
  return style;
}

function textOf(node: MosaicNode): string {
  if (node.value === undefined || node.value === null) return '';
  if (typeof node.value === 'boolean' || typeof node.value === 'number') return String(node.value);
  return String(node.value);
}

interface ScrollEventLike {
  nativeEvent?: { contentOffset?: { x?: number; y?: number } };
}

export interface RnHostRendererOptions {
  onError?: (error: unknown) => void;
  toastDurationMs?: number;
  now?: () => number;
}

/**
 * React Native / Expo host renderer implementing the v6 HostRenderer contract.
 * Attach it through createRnHostRenderer() (host.ts) so the host metadata and
 * contract validation are applied.
 */
export class RnHostRenderer {
  host?: HostInfo;
  private _root: MosaicNode | null = null;
  private _callbacks: HostCallbacks = {};
  private _listeners = new Set<() => void>();
  private _snapshot: RnSnapshot | null = null;
  private _revision = 0;
  private _theme: Theme = deriveTheme(DEFAULT_PRIMARY);
  private _direction: 'initial' | 'forward' | 'back' = 'initial';
  private _transition = 'smooth';
  private _alertQueue: string[] = [];
  private _toast: { message: string; action: string | null; onAction?: (() => void) | null; timer: unknown } | null = null;
  private _error: { summary: string; detail: string } | null = null;
  private _scrollOffsets = new Map<string, number>();
  private _restoreMap = new Map<string, number>();
  private _restoreToken = 0;
  private _fabOpen = new Set<string>();
  private _pendingOrigin: { transition: string | null; node: MosaicNode | null } | null = null;
  private _mounted = false;
  private _toastDurationMs: number;
  private _onError?: (error: unknown) => void;

  constructor(options: RnHostRendererOptions = {}) {
    this._toastDurationMs = options.toastDurationMs ?? 5000;
    this._onError = options.onError;
  }

  // --- React subscription ---------------------------------------------------------

  subscribe = (listener: () => void): (() => void) => {
    this._listeners.add(listener);
    return () => { this._listeners.delete(listener); };
  };

  getSnapshot = (): RnSnapshot => {
    if (!this._snapshot) this._snapshot = this._buildSnapshot();
    return this._snapshot;
  };

  private _notify(): void {
    this._snapshot = null;
    this._revision += 1;
    for (const listener of [...this._listeners]) {
      try { listener(); } catch (error) { this._report(error); }
    }
  }

  private _report(error: unknown): void {
    if (this._onError) {
      try { this._onError(error); } catch { /* ignore */ }
    }
  }

  private _buildSnapshot(): RnSnapshot {
    const ctx: BuildContext = { theme: this._theme, callbacks: this._callbacks, host: this, depth: 0 };
    const root = this._root ? buildDescriptor(this._root, ctx) : null;
    return {
      revision: this._revision,
      theme: this._theme,
      appName: this._callbacks.appName ?? '',
      root,
      direction: this._direction,
      transition: this._transition,
      alert: this._alertQueue.length > 0 ? this._alertQueue[0] : null,
      toast: this._toast ? { message: this._toast.message, action: this._toast.action } : null,
      error: this._error ? { ...this._error } : null,
    };
  }

  // --- HostRenderer contract --------------------------------------------------------

  /** The runtime never keeps the outgoing screen on RN: screens swap atomically. */
  prepareSwap(_direction: 'forward' | 'back', _transition?: string): boolean {
    return false;
  }

  async leaveScreen(_direction: 'forward' | 'back'): Promise<boolean> {
    return false;
  }

  captureOrigin(node?: MosaicNode | null): void {
    this._pendingOrigin = { transition: node?.transition ?? null, node: node ?? null };
  }

  clearOrigin(): void {
    this._pendingOrigin = null;
  }

  pendingTransition(): string | null {
    return this._pendingOrigin?.transition ?? null;
  }

  mount(rootNode: MosaicNode, callbacks: HostCallbacks = {}): void {
    if (!rootNode || rootNode.type !== 'element') {
      throw new Error('RnHostRenderer.mount expects a UI element node');
    }
    this._root = rootNode;
    this._callbacks = callbacks ?? {};
    this._direction = callbacks.direction ?? 'initial';
    this._transition = callbacks.transition ?? rootNode.attrs?.transition ?? 'smooth';
    const primary = rootNode.attrs?.primary || callbacks.themePrimary || DEFAULT_PRIMARY;
    this._theme = deriveTheme(isHexColor(primary) ? primary : DEFAULT_PRIMARY);
    this._fabOpen.clear();
    this._mounted = true;
    this._notify();
  }

  updateElement(_node: MosaicNode, _patch: Record<string, unknown>): void {
    this._notify();
  }

  updateTextNode(_node: MosaicNode): void {
    this._notify();
  }

  refreshElement(_node: MosaicNode): void {
    this._notify();
  }

  bindEvent(_node: MosaicNode, _type: string): void {
    this._notify();
  }

  updateLocale(_node: MosaicNode): void {
    this._notify();
  }

  removeSubtreeDom(_node: MosaicNode): void {
    this._notify();
  }

  insertSubtrees(_parentNode: MosaicNode, _nodes: MosaicNode[], _anchorNode?: MosaicNode | null): void {
    this._notify();
  }

  destroy(): void {
    this._mounted = false;
    this._root = null;
    this._callbacks = {};
    this._alertQueue = [];
    this._clearToast();
    this._error = null;
    this._fabOpen.clear();
    this._pendingOrigin = null;
    this._restoreMap.clear();
    this._revision += 1;
    this._snapshot = null;
    for (const listener of [...this._listeners]) {
      try { listener(); } catch (error) { this._report(error); }
    }
  }

  // --- overlays -----------------------------------------------------------------

  showAlert(message: string): void {
    this._alertQueue.push(String(message));
    this._notify();
  }

  dismissAlert(): void {
    this._alertQueue.shift();
    this._notify();
  }

  showToast(message: string, { action = null, onAction = null }: { action?: string | null; onAction?: (() => void) | null } = {}): void {
    this._clearToast();
    const timer = setTimeout(() => { this._clearToast(); this._notify(); }, this._toastDurationMs);
    const maybeUnref = (timer as unknown as { unref?: () => void }).unref;
    if (typeof maybeUnref === 'function') maybeUnref.call(timer);
    this._toast = { message: String(message), action: action ?? null, onAction, timer };
    this._notify();
  }

  dismissToast(): void {
    if (!this._toast) return;
    this._clearToast();
    this._notify();
  }

  triggerToastAction(): void {
    const toast = this._toast;
    if (!toast) return;
    const callback = toast.onAction;
    this._clearToast();
    this._notify();
    if (typeof callback === 'function') {
      try { callback(); } catch (error) { this._report(error); }
    }
  }

  private _clearToast(): void {
    if (!this._toast) return;
    clearTimeout(this._toast.timer as ReturnType<typeof setTimeout>);
    this._toast = null;
  }

  showError(error: unknown): void {
    const err = error as { format?: () => string; message?: string } | null;
    const raw = typeof err?.format === 'function' ? err.format() : String(err?.message ?? err ?? 'Error');
    const title = raw.split('\n')[0].split(' | ')[0].trim();
    const chars = Array.from(title);
    const summary = chars.length > 20 ? `${chars.slice(0, 20).join('')}…` : title;
    this._error = { summary, detail: raw };
    this._notify();
  }

  clearError(): void {
    if (!this._error) return;
    this._error = null;
    this._notify();
  }

  // --- scroll ---------------------------------------------------------------------

  scrollKeyFor(node: MosaicNode): string {
    return scrollKey(node);
  }

  reportScroll(key: string, offset: number): void {
    this._scrollOffsets.set(key, Number.isFinite(offset) ? offset : 0);
  }

  captureScroll(): { window: number; scrolls: number[] } | null {
    if (!this._root) return null;
    const scrolls: number[] = [];
    walk(this._root, (node) => {
      if (node.tag === 'scroll') scrolls.push(this._scrollOffsets.get(scrollKey(node)) ?? 0);
    });
    return { window: this._scrollOffsets.get('window') ?? 0, scrolls };
  }

  restoreScroll(state: { window?: number; scrolls?: number[] } | null | undefined): void {
    if (!state) return;
    const scrollNodes: MosaicNode[] = [];
    if (this._root) walk(this._root, (node) => { if (node.tag === 'scroll') scrollNodes.push(node); });
    const win = state.window ?? 0;
    this._scrollOffsets.set('window', win);
    this._restoreMap.set('window', win);
    (state.scrolls ?? []).forEach((top, index) => {
      const node = scrollNodes[index];
      if (!node) return;
      const key = scrollKey(node);
      this._scrollOffsets.set(key, top ?? 0);
      this._restoreMap.set(key, top ?? 0);
    });
    this._restoreToken += 1;
    this._notify();
  }

  /** Incremented by restoreScroll() so mounted ScrollViews know to scroll again. */
  getRestoreToken(): number {
    return this._restoreToken;
  }

  /** Returns and clears a pending restored offset for a scroll container. */
  takeScrollRestore(key: string): number | undefined {
    if (!this._restoreMap.has(key)) return undefined;
    const value = this._restoreMap.get(key);
    this._restoreMap.delete(key);
    return value;
  }

  // --- host-local widget state ----------------------------------------------------

  isFabOpen(key: string): boolean {
    return this._fabOpen.has(key);
  }

  toggleFab(key: string): void {
    if (this._fabOpen.has(key)) this._fabOpen.delete(key);
    else this._fabOpen.add(key);
    this._notify();
  }

  // --- diagnostics -----------------------------------------------------------------

  get mounted(): boolean {
    return this._mounted;
  }

  /** Current descriptor tree (tests / tooling). */
  toDescriptor(): RnDescriptor | null {
    return this.getSnapshot().root;
  }
}

function walk(node: MosaicNode, visit: (node: MosaicNode) => void): void {
  if (!node || node.type !== 'element') return;
  visit(node);
  for (const child of node.children ?? []) {
    if (child && child.type === 'element') walk(child, visit);
  }
}
