# mosaicboard v6 — クロスプラットフォーム UI ランタイム（Web / React Native・Expo）

mosaicboard v6 は **v5 とは別世代の独立したエンジン**です（`v5` は 1 バイトも変更していません）。
UI 記述言語（`.ui`）・組み込みスクリプト Wren（`logic.wren`）・状態管理・画面遷移・多言語・
`Storage` / `HTTP` / `DOM` などの拡張 API は v5 とそのまま同じで、そこに **ホストレンダラー契約
（HostRenderer contract）** を追加し、同じアプリを **Web（DOM）** と **React Native / Expo** の
両方で描けるようにしました。

- 版: **`6.0.0`**（`version.js` の `VERSION` / `VERSION_MAJOR = 6`）
- エンジン本体: `core/`（パーサー・検証・状態・Wren ブリッジ・ランタイム）
- ホスト契約: `core/host.js`
- Web ホスト: `renderer/web/`（v5 の見た目・動き・スクワークル・光学カーソルを維持）
- React Native / Expo ホスト: `renderer/rn/` ＋ `expo/`（Expo SDK 58 プロジェクト）
- 同梱 Wren VM: `wren/dist/mosaicboard-wren.wasm`（無改変の Wren 0.4.0）

## ディレクトリ

```text
v6/
├── version.js                 VERSION = '6.0.0', VERSION_MAJOR = 6
├── core/
│   ├── host.js                ★ ホストレンダラー契約（createHostRenderer）
│   ├── parser.js / validator.js / runtime.js / state.js / events.js
│   ├── wren-engine.js         Wren wasm VM ブリッジ（UI prelude 付き）
│   ├── platform.js / http.js / storage.js / i18n.js / icons.js / ...
├── renderer/
│   ├── web/
│   │   ├── host.js            createWebHostRenderer（WebRenderer を契約に適合）
│   │   ├── web-renderer.js / theme.js / motion.js / caret.js / squircle.js / web-platform.js
│   └── rn/
│       ├── host.ts            createRnHostRenderer
│       ├── rn-renderer.ts     RnHostRenderer（純 TypeScript・Node でも動作）
│       ├── components.tsx     <MosaicHost/>（View/Text/TextInput/Pressable/ScrollView/Image/Switch）
│       ├── wren-bridge.ts     Expo 用 Wren エンジン解決（wasm / ネイティブブリッジ）
│       ├── theme.ts           #449966 からの Material 3 Expressive パレット導出
│       └── types.ts / index.ts
├── web/                       Web ブートストラップ（app.js / style.css / icons.css）
├── wren/dist/mosaicboard-wren.wasm
├── expo/                      Expo プロジェクト（デモ: examples/expo-demo = Kit）
├── examples/expo-demo/        Expo で動かす同梱デモアプリ（manifest/.ui/.wren/locales）
├── tools/bundle-expo-demo.mjs デモと wasm を expo/src/demo-app-data.ts へ梱包
└── tests/                     ホスト契約・RN ホスト・実 Wren 実行のテスト
```

## v6 の追加機能（v6.0 のまま後方互換で追加）

### プログレッシブブラーヘッダー `<toolbar blur="progressive">`

`toolbar` に `blur="progressive"`（または `none`、既定）を付けると、**sticky のガラスヘッダー**になります。
Web レンダラーはヘッダー内に 6 層のバックドロップ層（`blur(1.5px)` → `2.5px` → `4px` → `6px` → `9px` → `13px`）と
サーフェスの色味（tint）を `.mb-blur-layers` として描画します。各層は `mask-image: linear-gradient(...)` で
下に向かってフェードするようマスクされ（割合は 116px ヘッダー基準: 67.2% / 53.4% / 39.7% / 25.9% / 12.1% / 32.8%）、
スクロールしてヘッダーの裏を通る内容が段階的にぼけます。

```xml
<window back="false">
  <column>
    <toolbar title="今日" blur="progressive">
      <button on-click="search">検索</button>
    </toolbar>
    <column>…スクロールする内容…</column>
  </column>
</window>
```

- ヘッダーは `position: sticky; top: 0` で、**スクロールする親の中に置く**のが基本です
  （`<scroll>` 内、または `.mb-window-content` 自体がスクロールする画面）。
- tint の色は `--mb-blur-tint` で差し替えられます（ライトは白 78%→0、ダークは黒 82%→0 が既定）。
- `blur` は `toolbar` 専用の属性で、`toolbar` 以外に書くと検証エラーになります。値は `progressive` / `none` のみ。
- RN ホストでは無視されます（ヘッダーは通常の `View` のまま）。

### iOS 風スライド遷移 `transition="slide"`

画面遷移モードに `slide` を追加しました（`window` / `button` / `list-item` / `fab-action` / `bottom-nav-item` /
`manifest.json` の `transition`）。

- 進む: 新画面が**右端から全画面のままスライドイン**（`translateX(100%) → 0`、380ms、`cubic-bezier(.65,.29,.01,1)`）。
  背後の画面は左へ 30% 退き、`brightness(0.86)` で少し暗くなります。押した要素の矩形（origin）は不要です。
- 戻る: 逆再生（子画面が右へ抜け、親画面が -30% から戻る）。`UI.back()` / ヘッダー戻るの履歴にモードが保存されます。
- `prefers-reduced-motion: reduce` ではフェードのみ。RN ホストでは従来どおりアトミックな差し替えです。

## ホストレンダラー契約（`createHostRenderer`）

ランタイムは DOM に一切触れません。描画はすべて「ホストレンダラー」が担当し、
`core/host.js` の `createHostRenderer()` が実装を検証して `renderer.host` にメタデータを付けます。

```js
import { createHostRenderer, HOST_KINDS } from './core/host.js';

const renderer = createHostRenderer({
  kind: HOST_KINDS.WEB,          // 'web' | 'react-native'
  renderer: implementation,      // 同じインスタンスがそのまま返る
  capabilities: { platform: 'dom' },
});
renderer.host // { apiVersion: 6, kind: 'web', engine: 'mosaicboard v6', capabilities: {...} }
```

| 必須 | 任意（ランタイムが存在を確認して呼ぶ） |
|---|---|
| `mount(rootNode, callbacks)` | `updateElement` / `updateTextNode` / `refreshElement` / `bindEvent` / `updateLocale` / `showAlert` / `showToast` / `showError` / `captureScroll` / `restoreScroll` / `captureOrigin` / `clearOrigin` / `pendingTransition` / `prepareSwap` / `leaveScreen` / `removeSubtreeDom` / `insertSubtrees` |
| `destroy()` | |

- **Web ホスト**（`renderer/web/host.js` の `createWebHostRenderer({ container })`）は
  既存の `WebRenderer` インスタンスそのものを返し、`host` メタデータを付けるだけです。
  ページ側が `window.mosaicboard.renderer` の内部（`_originStack` など）に触れている
  既存アプリもそのまま動きます。
- **RN ホスト**（`renderer/rn/host.ts` の `createRnHostRenderer()`）は
  `RnHostRenderer` に同じメタデータを付けます。ランタイムがツリーを書き換えるたびに
  ディスクリプタツリーのスナップショットを作り直し、React の
  `useSyncExternalStore` で再描画します。

## Web ホスト（v5 と同じ見た目・動き）

```html
<div id="app-root"></div>
<script type="module"
        src="/frameworks/mosaicboard/v6/web/app.js?app=./manifest.json"></script>
```

- `?app=` は必須（v5 と同じ）。`?top=52` で固定ヘッダー分のインセット可。
- `style.css` / `icons.css` は `app.js` が自動注入、wasm も自身の URL から読み込みます。
- ブート後 `window.mosaicboard` に `version: '6.0.0'`, `versionMajor: 6`, `host: 'web'`,
  `hostInfo`, `runtime`, `renderer`, `engine` … を公開し、`mosaicboard:ready` を発火します。
- v5 の Web エンジン（`frameworks/mosaicboard/v5/`）は**変更していません**。
  Text4pro の `test`（`test.ceephi.com`）だけが v6 を読み込みます。

## React Native / Expo ホスト

`renderer/rn/` は UI 言語の全 41 コンポーネントを React Native の部品へ対応付けます。

| mosaicboard | React Native |
|---|---|
| `window` / `column` / `row` / `frame` / `card` / `grid` / `divider` / `space` / `embed` | `View`（`window` 直下は `ScrollView` のコンテンツ） |
| `text` / `badge` / `option` / `tab` | `Text` |
| `input` / `textarea` | `TextInput`（`textarea` は `multiline`） |
| `button` / `chip` / `list-item` / `checkbox` / `radio` / `fab` / `fab-action` | `Pressable` |
| `switch` | `Switch` |
| `slider` / `select` / `progress` | 内蔵 `Slider` / `Select`（Modal リスト）/ `Progress`（`ActivityIndicator`・バー） |
| `icon` | `renderIcon` フック（既定は同梱グリフ） |
| `scroll` / `window` コンテンツ | `ScrollView`（スクロール位置の capture / restore 対応） |
| `list` / `accordion` / `tabs` / `bottom-nav` / `bottom-sheet` / `sidebar` / `chat-bubble` / `toolbar` | それぞれ素の RN 部品の組み合わせ |

### 使い方（Expo アプリ）

```tsx
import {
  createRnHostRenderer, createExpoWrenEngine, MosaicHost,
} from '../renderer/rn/index.ts';
import { MosaicRuntime } from '../core/runtime.js';

const host = createRnHostRenderer();
const engine = await createExpoWrenEngine({ wasmUrl, nativeBridge }); // 下記
const runtime = new MosaicRuntime({ loader, renderer: host, engine, platform });
await runtime.start(manifestUrl);

return <MosaicHost host={host} />; // 全画面に置く
```

### Wren の実行（Expo Web は wasm、Android / iOS はブリッジ）

- **Expo Web**（react-native-web）と Node では `WebAssembly` があるので、
  同梱の `core/wren-engine.js` がそのまま wasm VM を動かします
  （`createExpoWrenEngine({ wasmUrl })` または `{ wasmBytes }`）。
- **Android / iOS の Hermes** には WebAssembly がありません。そこで
  `createExpoWrenEngine()` は **Wren ブリッジ**を探します:
  1. 引数 `nativeBridge`（`WrenEngineLike` を実装したオブジェクト）
  2. `globalThis.__mosaicboardWrenNative` または Expo Modules の `MosaicWren`
  3. どちらも無ければ `WREN_LOAD_ERROR`（何を用意すればよいかをメッセージで返す）

  Expo Module が満たすべきメソッドは `renderer/rn/wren-bridge.ts` の
  `WrenBridgeNative`（`init` / `attachUi` / `interpret` / `hasVariable` /
  `instantiate` / `hasMethod` / `callApp` / `callAppWithString` / `shutdown`）です。
  Android 版アプリ（`android/`）と同じ Chicory Wren 0.4.0 をネイティブ側に置けば、
  `.ui` と `logic.wren` を 1 文字も変えずに動かせます。

### RN ホストの既知の近似（v6.0）

`RN_HOST_LIMITS`（`renderer/rn/rn-renderer.ts`）に明記:

- 画面遷移はアトミックな差し替え（コンテナ拡大遷移・ブラー変形は Web ホストのみ）
- スクワークル角丸は `borderRadius` で近似
- `list sortable` のドラッグ並べ替えは未配線（文書順で描画）
- `DOM.*` のツリー操作はスナップショット再構築として反映（HTML 断片は無し）
- 0f8 アイコンは `renderIcon` を渡さない限り同梱グリフで代替

## Expo プロジェクト（`expo/`）

```bash
cd v6/expo
npm install
npm run typecheck        # tsc --noEmit
npm run bundle:demo      # examples/expo-demo + wasm を src/demo-app-data.ts へ梱包
npx expo export --platform web      # dist/ に Web バンドル
npx expo export --platform android  # Android 向けバンドル（Hermes・要ブリッジ）
```

- `expo/App.tsx` は `examples/expo-demo`（Kit: manifest + 3 画面 + Wren）を
  同梱のメモリローダーと wasm で起動します。
- `expo/tsconfig.json` は `../renderer/rn/**` と `../core/host.js` を含めて
  厳格（`strict: true`）に型検査します。

## テスト

```bash
cd v6
node --experimental-strip-types --test tests/*.test.mjs
```

- `tests/host-contract.test.mjs`: `createHostRenderer` の検証、ホストメタデータ、
  Web / RN アダプタ、オーバーレイ（alert / toast / error）。
- `tests/rn-host.test.mjs`: 実際の Wren wasm VM と一緒に Kit アプリを
  RnHostRenderer で起動し、バインド更新・入力・Select の言語切替・ボトムシート・
  alert / toast・bottom-nav 遷移と `back()`・スクロール復元・全 41 コンポーネントの
  対応・Wren ブリッジの適応を検証します。
