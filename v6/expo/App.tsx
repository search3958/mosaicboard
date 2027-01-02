// mosaicboard v6 — Expo host demo.
//
// Boots the bundled Kit example (v6/examples/expo-demo) on the React Native
// host renderer: the same manifest.json + .ui screens + logic.wren that run on
// the Web host. On Expo Web the official Wren wasm VM runs as-is; on Android /
// iOS a native Wren bridge (see renderer/rn/wren-bridge.ts) supplies the VM.

import React, { useEffect, useRef, useState } from 'react';
import { ActivityIndicator, Text, View } from 'react-native';
import { StatusBar } from 'expo-status-bar';
import { MosaicRuntime } from '../core/runtime.js';
import { Logger } from '../core/logger.js';
import { createHeadlessPlatform } from '../core/platform.js';
import type { WrenEngine } from '../core/wren-engine.js';
import { createRnHostRenderer, createExpoWrenEngine, MosaicHost } from '../renderer/rn/index.ts';
import type { RnHostRenderer } from '../renderer/rn/index.ts';
import { createMapLoader } from './src/map-loader.ts';
import { decodeBase64 } from './src/base64.ts';
import { DEMO_FILES, DEMO_MANIFEST_URL, DEMO_WREN_WASM_BASE64 } from './src/demo-app-data.ts';

type BootStatus = 'loading' | 'ready' | 'error';

export default function App() {
  const hostRef = useRef<RnHostRenderer | null>(null);
  if (!hostRef.current) {
    hostRef.current = createRnHostRenderer({
      onError: (error) => console.warn('[mosaicboard v6]', error),
    });
  }
  const host = hostRef.current;
  const [status, setStatus] = useState<BootStatus>('loading');
  const [message, setMessage] = useState('');

  useEffect(() => {
    let cancelled = false;
    (async () => {
      try {
        const loader = createMapLoader(DEMO_FILES, DEMO_MANIFEST_URL);
        const engine = await createExpoWrenEngine({
          wasmBytes: decodeBase64(DEMO_WREN_WASM_BASE64),
          onOutput: (line) => console.log('[wren]', line),
        });
        const runtime = new MosaicRuntime({
          loader,
          renderer: host,
          engine: engine as unknown as WrenEngine,
          logger: new Logger({ level: 'info', scope: 'mosaicboard' }),
          platform: createHeadlessPlatform(),
        } as unknown as ConstructorParameters<typeof MosaicRuntime>[0]);
        await runtime.start(DEMO_MANIFEST_URL);
        (globalThis as unknown as Record<string, unknown>).mosaicboard = {
          version: '6.0.0',
          versionMajor: 6,
          host: 'react-native',
          hostInfo: host.host,
          runtime,
          renderer: host,
          engine,
        };
        if (!cancelled) setStatus('ready');
      } catch (error) {
        if (!cancelled) {
          setStatus('error');
          setMessage((error as Error)?.message ?? String(error));
        }
      }
    })();
    return () => { cancelled = true; };
  }, [host]);

  return (
    <View style={{ flex: 1, backgroundColor: '#FFFFFF' }}>
      <StatusBar style="dark" />
      <MosaicHost host={host} />
      {status === 'loading' ? (
        <View style={{ position: 'absolute', top: 0, left: 0, right: 0, bottom: 0, alignItems: 'center', justifyContent: 'center', gap: 12, backgroundColor: '#EEF2F0' }}>
          <ActivityIndicator color="#449966" />
          <Text style={{ color: '#2B2D2C', fontSize: 14 }}>mosaicboard v6 · Expo host</Text>
        </View>
      ) : null}
      {status === 'error' ? (
        <View style={{ position: 'absolute', left: 16, right: 16, top: 24, backgroundColor: '#F9DEDC', borderRadius: 12, padding: 14, gap: 6 }}>
          <Text style={{ color: '#B3261E', fontSize: 14, fontWeight: '600' }}>Wren engine unavailable</Text>
          <Text style={{ color: '#2B2D2C', fontSize: 12 }}>{message}</Text>
        </View>
      ) : null}
    </View>
  );
}
