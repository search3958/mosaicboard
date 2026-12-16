# mosaicboard 設計メモ（Phase 1〜3 / Web）

開発仕様書（クロスプラットフォームUIランタイム開発仕様書）に対する実装範囲・設計判断・未実装項目をまとめる。

## 1. 事前調査（仕様書 13 節）

### NativeLayout

- 実体: `getnativelayout/nativelayout`（https://github.com/getnativelayout/nativelayout、MPL-2.0、Kotlin）。
  HTML 風の `.nl` ファイルから各プラットフォームのネイティブ UI を生成する。
- 機能: CSS セレクタ・変数・`if`/`for` 制御行・`{value}` 展開・差分更新・部品化・画面遷移など。
  実装は Kotlin (Android)、Python (Kivy/Tkinter)、JavaScript (エディタ) など。
- 判断: 仕様書は「CSS 相当の複雑な装飾を作らない」「UI ファイルに複雑なプログラムを書かない」「独自実装の方が小さく保守しやすい場合は独自実装を優先」と明記している。
  NativeLayout の Expander / セレクタ / スタイルエンジンは本仕様の最小構成より大きいため、コードは流用せず、構文だけ参考にして独自パーサー（約 250 行）を実装した。

### Wren

- 公式実装: `wren-lang/wren`（MIT、v0.4.0、commit `99d2f0b8fc2686134b32b18166e037639f7e9f2c`）。
  `wren/vendor/wren` に `src/vm` と `include/wren.h` を無改変で vendoring した（LICENSE 同梱）。
- 依存関係: C 標準ライブラリのみ。VM は OS 依存の I/O を持たず、出力は `writeFn`、エラーは `errorFn`、メモリ確保は `reallocateFn` としてホストから差し込む設計。
- WebAssembly 移植性: 公式の wasm ビルドはないが、wasi-sdk 35 (clang 23, `wasm32-wasip1`) で **Wren 本体は無改変のまま** ビルドできた。
  - 必要だった対応: `System.clock()` が POSIX `clock()` を使うため `-D_WASI_EMULATED_PROCESS_CLOCKS -lwasi-emulated-process-clocks` をリンク。
  - wasm 向けに `WREN_COMPUTED_GOTO=0`、optional の `meta` / `random` モジュールは無効化（`WREN_OPT_META=0`, `WREN_OPT_RANDOM=0`）。
  - 32-bit の wasm でも既定の NaN tagging はそのまま動作した。
  - 生成物: `wren/dist/mosaicboard-wren.wasm` 約 420 KB（リポジトリに同梱）。
  - wasm の import は `env` の 3 関数（ホスト通信用）と `wasi_snapshot_preview1` の `clock_time_get` / `poll_oneoff` のみ。JS 側で小さく実装しており、CDN や外部ネットワーク接続は不要。
- no_std 相当への示唆（未実装・調査のみ）:
  - アロケータは `WrenConfiguration.reallocateFn` で差し替え可能。
  - VM コアはファイル I/O や標準出力を直接呼ばない（`writeFn`/`errorFn` コールバック）。
  - ただし libc の `memcpy`/`memset`/`memmove`、libm（`fmod`/`pow`/`floor` 等）、`clock`（`System.clock`）に依存するため、no_std 化にはアロケータ・libm・clock のプラットフォームアダプタ提供と、`System.clock` など未提供関数の整理が必要。今回は Phase 1〜3 の範囲外として実装していない。

## 2. アーキテクチャ

```
manifest.json
   │
   ▼
core/runtime.js ──(fetch)──▶ app/main.ui ──▶ core/parser.js ──▶ UIツリー ──▶ core/validator.js
   │                                                                              │
   │                                                     core/state.js（Key-Value状態 + 購読）
   │                                                     core/events.js（イベント表）
   ▼
core/wren-engine.js ──(WebAssembly)──▶ wren/dist/mosaicboard-wren.wasm
   │                                         │
   │◀────── env.mb_host_ui(op, ...) ─────────┘ （UI.set/get/show/hide/navigate/alert/log）
   ▼
Renderer インターフェース ──▶ renderer/web/web-renderer.js（DOM 生成・部分更新）
```

| モジュール | 責務 |
|---|---|
| `core/parser.js` | 独自パーサー。タグ・属性・テキスト・ネストを解析し UI ツリーを生成。行・列付きでエラー報告。 |
| `core/validator.js` | コンポーネント/属性/値の検証、id 一意性、ツリー規則、実行用フィールド付与。 |
| `core/state.js` | Runtime 所有の Key-Value 状態。型検査、未定義参照エラー、値が変わった時だけ購読者へ通知。 |
| `core/events.js` | (要素, イベント) 単位のイベント表。重複登録防止、要素削除時の解除。 |
| `core/wren-engine.js` | 公式 Wren VM (wasm) との文字列受け渡し、UI API ブリッジ、Wren エラーの構造化。 |
| `core/runtime.js` | manifest 読み込み、起動、状態・イベント・Wren・Renderer の接続、エラー報告。DOM 非依存。 |
| `renderer/web/web-renderer.js` | UI ツリーを DOM へ変換。ネイティブ要素へのマッピング、入力同期、対象要素のみ更新。 |
| `wren/bridge.c` | C ブリッジ。VM 生成、`UI` foreign static メソッド、`mb_wren_*` エクスポート。 |
| `web/app.js`, `web/index.html` | ブラウザ起動用の最小シェル。`?app=` で manifest を指定。 |

Renderer は UI ファイルも Wren も解析しない。Runtime は DOM に触れない。他プラットフォーム向け Renderer は
`mount(tree, callbacks)` / `updateElement(node, patch)` / `showAlert(message)` / `showError(error)` / `destroy()` を実装すれば差し替えられる。

## 3. UI 記述言語

### コンポーネントと属性

| コンポーネント | 種類 | 許可属性 |
|---|---|---|
| `window` | コンテナ（ルート専用） | `title` |
| `column` / `row` | コンテナ | `id`, `width`, `height`, `padding`, `spacing` |
| `text` | リーフ（テキスト可） | `id`, `bind`, `size`, `width`, `height` |
| `button` | リーフ（テキスト可） | `id`, `on-click`, `size`, `width`, `height` |
| `input` | リーフ（テキスト不可） | `id`, `bind`, `placeholder`, `size`, `width`, `height` |
| `image` | リーフ | `id`, `src`（必須）, `width`, `height` |
| `space` | リーフ | `id`, `width`, `height` |

- 仕様書 4.1 の例に合わせて `window title`、画像表示に必要な `src` を最小限追加した。それ以外の属性は仕様書 4.3 の範囲に限定。
- 寸法（`width`/`height`/`padding`/`spacing`/`size`）は非負の数値（px 相当）のみ。`px` などの単位や `fill` 等は未対応。
- `bind` は `text`/`input` のみ。`on-click` は `button` のみ。
- `id`/`bind` は識別子（英字始まり、英数字・`_`・`-`）、`on-click` は Wren メソッド名（英字始まり、英数字・`_`）。
- 属性値は `"` または `'` で囲む。`&amp;` 等の基本エンティティと数値文字参照をデコード。
- コメント `<!-- ... -->` は無視。テキストノードは前後空白をトリムし、空なら破棄。
- ルートは `<window>` 1 個のみ。`window` のネスト不可。コンテナに直接テキスト不可、リーフに要素子不可。
- `id` の重複、未定義コンポーネント、未定義属性はすべてエラー（黙って無視しない）。

### パーサーのエラー（`UI_PARSE_ERROR`）

ファイル名・行番号・列番号（1 始まり）・要素・属性を含む。
例: `Mismatched closing tag </row>: expected </text> (opened at line 3, column 9) | at app/main.ui:3:40 | element </row>`

## 4. Wren 連携・UI API

- モジュール `main` に UI プリレードを先に解釈し、続けて `main.wren` を解釈する（行番号は main.wren と一致）。
- `App` クラスを `App.new()` でインスタンス化し、`on-click` の関数名を `App` の 0 引数メソッドとして起動時に検証する（`wren_vm.h` の内部メソッド表を参照して存在確認）。
- `UI` は `main.wren` からそのまま使える foreign static クラス:

| API | 動作 |
|---|---|
| `UI.set(id, value)` | 要素 id を探し、`bind` があれば状態キーを更新して同じキーに紐づく全要素を差分更新。`bind` がない値保持要素（text/input/button）は直接値更新。要素がなく状態キーとして存在すれば状態更新。それ以外はエラー。 |
| `UI.get(id)` | 要素 id → 現在値（bind 要素は状態の値）、なければ状態キー、それもなければエラー。 |
| `UI.show(id)` / `UI.hide(id)` | 要素の表示状態を切り替える（変化がないときは更新しない）。 |
| `UI.navigate(screen)` | `manifest.json` の `screens` にある画面へ切り替える（"main" はエントリー画面）。詳細は下記。 |
| `UI.alert(message)` | Renderer の `showAlert`（Web では `window.alert`）を呼ぶ。 |
| `UI.log(message)` | Logger に info レベルで出力。 |

- 値の型: Wren の String / Num / Bool を kind タグ付きで渡す。`text`/`input` の `bind` 状態は文字列型のため、数値をそのまま `UI.set` すると `UI_STATE_TYPE_MISMATCH` になる（仕様書の例のように `.toString` を使う）。
- `UI.*` の失敗は C ブリッジが `wrenAbortFiber` で Wren ランタイムエラーにし、Runtime 側で「コード・Wren の行・要素・属性・原因・スタック」を付けて報告する。エラーを握りつぶさない。
- 実行エラー後もアプリは動作を続け、Renderer のエラーパネルに原因を表示する。

### 画面遷移（Phase 6 の一部を最小実装）

- `manifest.json` に任意で `"screens": { "settings": "app/settings.ui" }` を書くと `UI.navigate("settings")` で切り替えられる。
- 遷移時は「取得 → パース → 検証 → ハンドラ検証」がすべて成功してから、旧画面の DOM リスナー・イベント表・状態購読を破棄し、新しい UI ツリーを生成して再マウントする（画面遷移は全画面の差し替えであり、通常の状態更新では絶対に全再構築しない）。
- App インスタンスと状態キーの値は画面間で保持される。同じ状態キーを束縛する要素は既存の値を引き継ぐ。
- 未定義画面は `UI_SCREEN_NOT_FOUND`。遷移先の UI ファイル欠落・パースエラー等は `UI.navigate` 呼び出し元のイベントエラーとして報告され、旧画面は維持される。
- アニメーション、戻る履歴、パラメータ渡しは未実装。

## 5. 状態管理

- 状態は Runtime 所有の `StateStore`（Map）。キーは UI の `bind` から定義される（値は初期文字列）。未定義キーの `get`/`set`/`subscribe` はエラー。
- 値が等しい場合（`Object.is`）は通知も再描画も行わない。変更時はそのキーの購読者（束縛要素）だけを更新し、Renderer には対象要素のパッチ（`{value}` など）だけを渡す。
- 型の整合性: 状態キーの型（string/number/boolean）を保持し、異なる型の書き込みは `UI_STATE_TYPE_MISMATCH`。現状の UI バインディングは文字列のみ（StateStore 自体は数値・真偽値も扱える）。
- `<input bind="...">` の入力イベントは Runtime の `handleInput` が状態へ反映する。DOM の入力値をそのまま保つため、同じ値の再代入は行わない（カーソル飛び防止）。
- 同じ状態キーに複数要素を束縛可能（例: 同じ `note` を入力欄とテキストに表示）。

## 6. イベント管理

- `EventManager` が `(要素 uid, イベント種別)` → ハンドラ名を管理。同じ要素・同じイベントの二重登録は `UI_EVENT_DUPLICATE`。
- 起動時に `on-click` の全ハンドラが `App` クラスに存在するかを確認し、無ければ `UI_EVENT_HANDLER_NOT_FOUND`（全件のハンドラ名と行・列を列挙）。
- 画面遷移・`dispose` で `events.clear()`、Renderer の `destroy()` で DOM リスナーをすべて解除（リーク防止）。
- 1 要素 1 リスナーのみ登録し、その DOM リスナーを保持して確実に解除する。
- Wren 側で例外が起きても DOM リスナーやイベント表は壊れない（同じボタンを何度でも押せる）。

## 7. エラー処理・ログ

- `MosaicError` が `code` / `message` / `file` / `line` / `column` / `element` / `attribute` / `cause` / `related` を持つ。
- 主なコード:
  - ファイル: `MANIFEST_NOT_FOUND`, `MANIFEST_INVALID`, `UI_FILE_NOT_FOUND`, `WREN_FILE_NOT_FOUND`
  - UI: `UI_PARSE_ERROR`, `UI_UNKNOWN_COMPONENT`, `UI_UNKNOWN_ATTRIBUTE`, `UI_INVALID_ATTRIBUTE_VALUE`, `UI_MISSING_ATTRIBUTE`, `UI_DUPLICATE_ID`, `UI_INVALID_ROOT`, `UI_INVALID_CHILD`
  - 接続: `UI_EVENT_HANDLER_NOT_FOUND`, `UI_EVENT_DUPLICATE`, `WREN_COMPILE_ERROR`, `WREN_RUNTIME_ERROR`, `WREN_APP_NOT_FOUND`, `WREN_APP_INSTANTIATION_ERROR`
  - API/状態: `UI_ELEMENT_NOT_FOUND`, `UI_STATE_NOT_FOUND`, `UI_STATE_TYPE_MISMATCH`, `UI_ELEMENT_NOT_VALUE_BEARING`, `UI_SCREEN_NOT_FOUND`, `UI_API_ERROR`
  - 描画/基盤: `RENDER_ERROR`, `WREN_LOAD_ERROR`, `RUNTIME_NOT_STARTED`
- ログレベル: `debug` < `info` < `warn` < `error`。既定は `info`、`manifest.runtime.logLevel` で変更可能。起動時に「アプリ名・要素数・イベント数・状態キー数」を 1 行出力し、通常の UI 操作では大量ログを出さない。`UI.log` と `System.print` は info、エラーは error。
- ブラウザではエラーをエラーパネル（`role="alert"`）に表示し、コンソールにも出力する。起動時エラーはアプリをマウントせずパネルのみ表示。イベント実行時エラーはパネルに追記しつつアプリは操作可能なまま。

## 8. manifest.json

```json
{
  "name": "Counter",
  "version": "1.0.0",
  "description": "…（任意）",
  "entry": { "ui": "app/main.ui", "wren": "app/main.wren" },
  "screens": { "settings": "app/settings.ui" },
  "runtime": { "logLevel": "info", "appClass": "App" }
}
```

- `name` と `entry.ui` / `entry.wren` は必須。未知のフィールドは `MANIFEST_INVALID` で拒否（画面構造やロジックは書けない）。
- パスは manifest.json からの相対パス。`assets/` 内の画像参照（`src`）は UI ファイルの場所からの相対パスとして解決。

## 9. Web Renderer の対応

| UI | DOM | 備考 |
|---|---|---|
| `window` | `div.mb-window[role=application]` + `.mb-window-title` + `.mb-window-content` | |
| `column` / `row` | `div.mb-column` / `div.mb-row` | flex 縦/横、`spacing` → `gap`、`padding` → `padding` |
| `text` | `span.mb-text` | `textContent` |
| `button` | `button[type=button]` | `click` リスナー 1 個 |
| `input` | `input[type=text]` | `input` リスナー 1 個。`placeholder` |
| `image` | `img` | `src` を解決、`alt=""`、`draggable=false` |
| `space` | `div.mb-space[aria-hidden=true]` | width/height |

- 各要素に `data-mb-component`, `data-mb-uid`, `data-mb-id` を付与（テスト・デバッグ用）。
- 幅・高さ・余白・間隔・文字サイズのみインラインスタイルで反映。色・影・角丸などの装飾は持たない（ボタン・入力欄はブラウザ標準の外観）。
- 非表示は `hidden` 属性で切り替え（CSS で `display:none !important`）。
- `updateElement(node, patch)` は `value`（input は `.value`、それ以外は `textContent`）と `visible`（`hidden`）だけを対象要素に反映する。
- `mount` した DOM のルートは状態更新で差し替えない（部分更新のため要素の同一性が保たれる）。

## 10. 未実装・未検証（Phase 4 以降 / 残課題）

- **Phase 4 Android Renderer**（Kotlin + Jetpack Compose、JNI での Wren VM 組み込み、実機テスト）: 未実装。
- **Phase 5 iOS Renderer**（SwiftUI、C ブリッジ、実機テスト）: 未実装。
- **no_std 環境**: 未実装（上記 1 節に調査メモのみ）。
- **Phase 6 拡張**: リスト、スクロール、永続化、非同期処理、`Platform.*` API、画面遷移の完全機能（履歴・パラメータ・アニメーション）、画像以外のアセット管理は未実装。画面遷移は `manifest.screens` による単純な画面差し替えのみ。
- Wren からの動的要素生成・削除は無し（固定ツリーに対する値変更・表示切替のみ）。
- 属性の動的変更（例: placeholder を後から変える）は未対応（Renderer は `attrs` パッチを拒否）。
- テキストのリッチ表現（子要素混在・インライン書式）は無し。
- 数値・真偽値は StateStore では扱えるが、UI の `bind` は文字列のみ。
- 画像 `src` の存在確認は起動時に行わない（ブラウザの読み込み成否に委ねる）。
- wasm メモリ上限 16 MiB、初期 1 MiB。`UI.get` の戻り値は 32 KiB まで（超過はエラー）。
- ブラウザ検証は Linux 上の Chromium headless（Playwright）のみ。Safari / Firefox / モバイル実機は未検証。
- Wren ランタイムエラーの行番号は Wren が報告する失敗行（トップスタックフレーム）に基づく。

## 11. テストと検証結果

- 単体テスト: Node 22 の `node --test tests/*.test.mjs`、**63 件すべてパス**。
  - `parser.test.mjs` — 正常解析、終了タグ不一致、未閉鎖、属性構文、エンティティ、コメント、構造エラー
  - `validator.test.mjs` — 未定義コンポーネント/属性、属性値、id 重複、ルート/子規則
  - `state.test.mjs` — 定義/取得/更新、通知の抑制、購読解除、未定義・型不一致エラー
  - `events.test.mjs` — 登録/取得/重複防止/解除/クリア
  - `wren-engine.test.mjs` — 公式 Wren 0.4.0 wasm の読み込み、解釈、メソッド確認、呼び出し、UI API 転送、コンパイル/実行エラー、引数型エラー
  - `runtime.test.mjs` — counter / showcase / エラー例アプリの起動、部分更新、入力同期、show/hide、alert、log、画面遷移と状態保持、遷移失敗時の旧画面維持、未定義ハンドラ・構文エラー・実行時エラーの表示、manifest/ファイル欠落、Renderer 例外
- ブラウザ E2E（Chromium headless + Playwright、`tests/e2e/browser_check.py`）:
  - Counter: `+`/`-` で Wren の `increment`/`decrement` が呼ばれ表示が更新されること、DOM ノードが差し替わらない（部分更新）こと、入力欄→`UI.get`→`UI.set` で挨拶が変わること。
  - Showcase: `UI.show`/`UI.hide`、`UI.alert`（`Note: hello`）、`UI.navigate` での画面切替、状態保持、`UI.log`。
  - エラー表示: 構文エラー（`app/main.ui:3:40`）、未定義ハンドラ（`app/main.ui:3:17`）、実行時エラー（`app/main.wren:5` + 要素 + 原因 + スタック）、manifest 欠落。
  - スクリーンショット: `docs/screenshots/`（counter / showcase / showcase-settings / error-parse / error-handler / error-runtime）。
- スクリーンショット取得環境: Chromium headless shell はシステムライブラリ不足のため、Debian trixie の必要ライブラリ（libnspr4, libnss3 等）をワークスペース側に展開して `LD_LIBRARY_PATH` で読み込ませた。リポジトリ本体の動作には関係しない。
