// mosaicboard v6 — React Native / Expo presentation layer.
//
// <MosaicHost host={...} /> subscribes to an RnHostRenderer snapshot and paints
// the descriptor tree with React Native primitives:
//   View · Text · TextInput · Pressable · ScrollView · Image · Switch
//   (+ small built-in Slider / Select / Progress wrappers).

import React, {
  createContext,
  useContext,
  useEffect,
  useRef,
  useState,
  useSyncExternalStore,
} from 'react';
import {
  ActivityIndicator,
  Image,
  Modal,
  Pressable,
  ScrollView,
  Switch,
  Text,
  TextInput,
  View,
} from 'react-native';
import type { GestureResponderEvent, LayoutChangeEvent, ScrollViewInstance } from 'react-native';
import type { RnDescriptor } from './types.ts';
import type { RnHostRenderer } from './rn-renderer.ts';

/** Optional icon font hook: replace the built-in glyph fallback with e.g. @expo/vector-icons. */
export type IconRenderer = (name: string, size: number, color: string, glyph: string) => React.ReactNode;

export interface MosaicHostProps {
  host: RnHostRenderer;
  renderIcon?: IconRenderer;
  style?: object;
}

interface HostContextValue {
  host: RnHostRenderer;
  renderIcon?: IconRenderer;
}

const HostContext = createContext<HostContextValue | null>(null);

function useHostContext(): HostContextValue {
  const value = useContext(HostContext);
  if (!value) throw new Error('mosaicboard: <MosaicHost> context is missing');
  return value;
}

/**
 * Root component of a mosaicboard app on Expo / React Native.
 * Mount it full-screen; pass `renderIcon` to draw 0f8 icon names with an icon
 * font of your choice.
 */
export function MosaicHost({ host, renderIcon, style }: MosaicHostProps) {
  const snapshot = useSyncExternalStore(host.subscribe, host.getSnapshot, host.getSnapshot);
  const theme = snapshot.theme;
  const value = React.useMemo(() => ({ host, renderIcon }), [host, renderIcon]);

  return (
    <HostContext.Provider value={value}>
      <View style={[{ flex: 1, backgroundColor: theme.surface }, style]}>
        {snapshot.root ? <MbNode descriptor={snapshot.root} /> : null}

        {snapshot.toast ? (
          <Pressable
            onPress={() => host.dismissToast()}
            style={{ position: 'absolute', left: 16, right: 16, bottom: 24, alignItems: 'center' }}
          >
            <View
              style={{
                flexDirection: 'row', alignItems: 'center', gap: 12,
                backgroundColor: theme.inverseSurface, borderRadius: 12,
                paddingHorizontal: 16, paddingVertical: 12, elevation: 4, maxWidth: 520,
              }}
            >
              <Text style={{ color: '#FFFFFF', fontSize: 14, flexShrink: 1 }}>{snapshot.toast.message}</Text>
              {snapshot.toast.action ? (
                <Pressable onPress={() => host.triggerToastAction()} accessibilityRole="button">
                  <Text style={{ color: theme.primaryTint, fontSize: 14, fontWeight: '600' }}>
                    {snapshot.toast.action}
                  </Text>
                </Pressable>
              ) : null}
            </View>
          </Pressable>
        ) : null}

        {snapshot.alert ? (
          <Modal transparent animationType="fade" visible onRequestClose={() => host.dismissAlert()}>
            <Pressable
              style={{ flex: 1, backgroundColor: 'rgba(0,0,0,0.32)', alignItems: 'center', justifyContent: 'center', padding: 24 }}
              onPress={() => host.dismissAlert()}
            >
              <View
                style={{
                  width: '100%', maxWidth: 360, backgroundColor: theme.surface,
                  borderRadius: 28, padding: 24, gap: 16, elevation: 8,
                }}
              >
                <Text style={{ color: theme.onSurface, fontSize: 20, fontWeight: '500' }}>
                  {snapshot.appName || 'mosaicboard'}
                </Text>
                <Text style={{ color: theme.onSurfaceVariant, fontSize: 14, lineHeight: 22 }}>
                  {snapshot.alert}
                </Text>
                <Pressable
                  onPress={() => host.dismissAlert()}
                  accessibilityRole="button"
                  style={{ alignSelf: 'flex-end', paddingHorizontal: 16, minHeight: 40, justifyContent: 'center', borderRadius: 999 }}
                >
                  <Text style={{ color: theme.primary, fontSize: 14, fontWeight: '600' }}>OK</Text>
                </Pressable>
              </View>
            </Pressable>
          </Modal>
        ) : null}

        {snapshot.error ? (
          <Pressable
            onPress={() => host.clearError()}
            style={{ position: 'absolute', left: 16, right: 16, top: 12 }}
            accessibilityRole="alert"
          >
            <View style={{ backgroundColor: theme.errorContainer, borderRadius: 12, paddingHorizontal: 16, paddingVertical: 10, elevation: 4 }}>
              <Text style={{ color: theme.error, fontSize: 13, fontWeight: '600' }} numberOfLines={2}>
                {snapshot.error.summary}
              </Text>
            </View>
          </Pressable>
        ) : null}
      </View>
    </HostContext.Provider>
  );
}

/** Renders one descriptor (recursively). */
function MbNode({ descriptor }: { descriptor: RnDescriptor }) {
  const ctx = useHostContext();
  const theme = ctx.host.getSnapshot().theme;
  const desc = descriptor;
  const props = desc.props;
  const style = props.style as object | undefined;
  const children = desc.children.length > 0
    ? desc.children.map((child) => <MbNode key={child.key} descriptor={child} />)
    : null;

  switch (desc.type) {
    case 'View':
      return (
        <View style={style} accessibilityLabel={props.accessibilityLabel as string | undefined}>
          {children}
        </View>
      );

    case 'Text':
      return (
        <Text style={style} accessibilityLabel={props.accessibilityLabel as string | undefined}>
          {desc.text ?? ''}
        </Text>
      );

    case 'Pressable':
      return (
        <Pressable
          style={style}
          disabled={props.disabled as boolean | undefined}
          onPress={props.onPress as (() => void) | undefined}
          accessibilityRole={props.accessibilityRole as 'button' | 'tab' | 'checkbox' | 'radio' | undefined}
          accessibilityLabel={props.accessibilityLabel as string | undefined}
          accessibilityState={props.accessibilityState as object | undefined}
        >
          {children}
        </Pressable>
      );

    case 'ScrollView':
      return <HostScrollView descriptor={desc} />;

    case 'TextInput':
      return (
        <TextInput
          style={style}
          value={props.value as string}
          placeholder={props.placeholder as string}
          placeholderTextColor={props.placeholderTextColor as string}
          onChangeText={props.onChangeText as (text: string) => void}
          onEndEditing={props.onEndEditing as (() => void) | undefined}
          onSubmitEditing={props.onSubmitEditing as (() => void) | undefined}
          multiline={props.multiline as boolean | undefined}
          numberOfLines={props.numberOfLines as number | undefined}
          accessibilityLabel={props.accessibilityLabel as string | undefined}
        />
      );

    case 'Image': {
      const source = props.source as { uri: string };
      return (
        <Image
          source={source}
          resizeMode="cover"
          style={style}
          accessibilityLabel={props.accessibilityLabel as string | undefined}
        />
      );
    }

    case 'Switch':
      return (
        <Switch
          value={props.value as boolean}
          onValueChange={props.onValueChange as (value: boolean) => void}
          trackColor={props.trackColor as { false?: string; true?: string }}
          thumbColor={props.thumbColor as string}
        />
      );

    case 'ActivityIndicator':
      return <ActivityIndicator color={theme.primary} />;

    case 'Slider':
      return <HostSlider descriptor={desc} />;

    case 'Select':
      return <HostSelect descriptor={desc} />;

    case 'Progress':
      return <HostProgress descriptor={desc} />;

    case 'Icon': {
      const name = props.name as string;
      const size = props.size as number;
      const color = props.color as string;
      const glyph = (props.glyph as string) ?? '•';
      if (ctx.renderIcon) {
        return <>{ctx.renderIcon(name, size, color, glyph)}</>;
      }
      return (
        <Text
          accessibilityLabel={(props.accessibilityLabel as string) ?? name}
          style={{ color, fontSize: size, lineHeight: Math.round(size * 1.15), textAlign: 'center' }}
        >
          {glyph}
        </Text>
      );
    }

    default:
      return (
        <View style={style}>{children}</View>
      );
  }
}

function HostScrollView({ descriptor }: { descriptor: RnDescriptor }) {
  const ctx = useHostContext();
  const host = ctx.host;
  const ref = useRef<ScrollViewInstance>(null);
  const props = descriptor.props;
  const scrollKey = props.hostScrollKey as string;
  const token = props.restoreToken as number;

  useEffect(() => {
    const y = host.takeScrollRestore(scrollKey);
    if (typeof y === 'number' && y > 0) {
      ref.current?.scrollTo({ y, animated: false });
    }
  }, [host, scrollKey, token]);

  return (
    <ScrollView
      ref={ref}
      style={props.style as object | undefined}
      contentContainerStyle={props.contentContainerStyle as object | undefined}
      onScroll={props.onScroll as ((event: unknown) => void) | undefined}
      scrollEventThrottle={props.scrollEventThrottle as number | undefined}
      keyboardShouldPersistTaps="handled"
    >
      {descriptor.children.map((child) => <MbNode key={child.key} descriptor={child} />)}
    </ScrollView>
  );
}

/** Minimal cross-platform slider built from Pressable + View (no extra dependency). */
function HostSlider({ descriptor }: { descriptor: RnDescriptor }) {
  const ctx = useHostContext();
  const theme = ctx.host.getSnapshot().theme;
  const props = descriptor.props;
  const min = props.min as number;
  const max = props.max as number;
  const step = props.step as number;
  const value = props.value as number;
  const [trackWidth, setTrackWidth] = useState<number>(typeof props.width === 'number' ? props.width : 240);
  const ratio = max > min ? Math.min(1, Math.max(0, (value - min) / (max - min))) : 0;

  const commit = (locationX: number) => {
    const r = Math.min(1, Math.max(0, locationX / Math.max(1, trackWidth)));
    let next = min + r * (max - min);
    if (step > 0) next = Math.round((next - min) / step) * step + min;
    next = Math.min(max, Math.max(min, Number(next.toFixed(6))));
    (props.onChange as (v: number) => void)(next);
    (props.onComplete as (v: number) => void)(next);
  };

  return (
    <Pressable
      accessibilityRole="adjustable"
      style={{
        height: (props.height as number) ?? 40,
        width: typeof props.width === 'number' ? props.width : undefined,
        alignSelf: props.width ? 'flex-start' : 'stretch',
        justifyContent: 'center',
      }}
      onLayout={(event: LayoutChangeEvent) => setTrackWidth(event.nativeEvent.layout.width)}
      onPress={(event: GestureResponderEvent) => commit(event.nativeEvent.locationX)}
    >
      <View style={{ height: 4, borderRadius: 2, backgroundColor: theme.primaryContainer }}>
        <View style={{ width: `${ratio * 100}%`, height: 4, borderRadius: 2, backgroundColor: theme.primary }} />
      </View>
    </Pressable>
  );
}

/** Material 2 style dropdown: field + Modal option list. */
function HostSelect({ descriptor }: { descriptor: RnDescriptor }) {
  const ctx = useHostContext();
  const theme = ctx.host.getSnapshot().theme;
  const props = descriptor.props;
  const options = props.options as { value: string; label: string }[];
  const [open, setOpen] = useState(false);
  const selected = options.find((option) => option.value === props.value) ?? options[0];

  return (
    <>
      <Pressable
        accessibilityRole="button"
        onPress={() => setOpen(true)}
        style={{
          flexDirection: 'row', alignItems: 'center', justifyContent: 'space-between',
          minHeight: 52, paddingHorizontal: 14,
          backgroundColor: theme.surfaceContainerHigh,
          borderBottomWidth: 1, borderBottomColor: theme.outlineVariant,
          borderRadius: 4,
          ...(props.style as object | undefined),
        }}
      >
        <Text style={{ color: theme.onSurface, fontSize: 16 }}>{selected?.label ?? ''}</Text>
        <Text style={{ color: theme.onSurfaceVariant, fontSize: 16 }}>▾</Text>
      </Pressable>
      <Modal visible={open} transparent animationType="fade" onRequestClose={() => setOpen(false)}>
        <Pressable
          style={{ flex: 1, backgroundColor: 'rgba(0,0,0,0.32)', justifyContent: 'center', padding: 24 }}
          onPress={() => setOpen(false)}
        >
          <View style={{ backgroundColor: theme.surface, borderRadius: 16, paddingVertical: 8, elevation: 6 }}>
            {options.map((option) => (
              <Pressable
                key={option.value}
                accessibilityRole="button"
                onPress={() => {
                  setOpen(false);
                  if (option.value !== props.value) (props.onChange as (v: string) => void)(option.value);
                }}
                style={{ flexDirection: 'row', alignItems: 'center', justifyContent: 'space-between', paddingHorizontal: 16, minHeight: 48 }}
              >
                <Text style={{ color: theme.onSurface, fontSize: 15 }}>{option.label}</Text>
                {option.value === props.value ? <Text style={{ color: theme.primary, fontSize: 15 }}>✓</Text> : null}
              </Pressable>
            ))}
          </View>
        </Pressable>
      </Modal>
    </>
  );
}

function HostProgress({ descriptor }: { descriptor: RnDescriptor }) {
  const ctx = useHostContext();
  const theme = ctx.host.getSnapshot().theme;
  const props = descriptor.props;
  const width = props.width as number | undefined;
  const height = props.height as number | undefined;

  if (props.indeterminate) {
    const size = height !== undefined && height > 24 ? 'large' : 'small';
    return (
      <ActivityIndicator
        size={size}
        color={theme.primary}
        style={width !== undefined || height !== undefined ? { width: width ?? height, height: height ?? width } : undefined}
      />
    );
  }
  if (props.variant === 'linear') {
    const pct = Math.min(1, Math.max(0, (props.value as number) / (props.max as number)));
    return (
      <View style={{ height: 4, borderRadius: 2, backgroundColor: theme.primaryContainer, overflow: 'hidden', width: width ?? '100%' }}>
        <View style={{ width: `${pct * 100}%`, height: 4, backgroundColor: theme.primary }} />
      </View>
    );
  }
  return <ActivityIndicator size="small" color={theme.primary} />;
}
