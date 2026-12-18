# mosaicboard 設計メモ（Phase 1〜3 / Web 拡張）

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
  - 生成物: `wren/dist/mosaicboard-wren.wasm` 約 437 KB（リポジトリに同梱）。
  - wasm の import は `env` の 5 関数（`mb_host_output` / `mb_host_error` / `mb_host_ui` / `mb_host_http` / `mb_host_web`）と `wasi_snapshot_preview1` の `clock_time_get` / `poll_oneoff` のみ。JS 側で小さく実装しており、CDN や外部ネットワーク接続は不要。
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
   │                                                     core/http.js（HTTP.get 用 fetch クライアント）
   ▼
core/wren-engine.js ──(WebAssembly)──▶ wren/dist/mosaicboard-wren.wasm
   │                                         │
   │◀── env.mb_host_ui / mb_host_http ────────┘（UI API・HTTP 開始）
   │── mb_wren_call / mb_wren_call_string ──▶（イベントハンドラ・HTTP コールバック呼び出し）
   ▼
Renderer インターフェース ──▶ renderer/web/web-renderer.js（DOM 生成・部分更新・ダイアログ）
```

| モジュール | 責務 |
|---|---|
| `core/parser.js` | 独自パーサー。タグ・属性・テキスト・ネストを解析し UI ツリーを生成。行・列付きでエラー報告。 |
| `core/validator.js` | コンポーネント/属性/値の検証、id 一意性、ツリー規則、型付きバインディング情報、実行用フィールド付与。 |
| `core/state.js` | Runtime 所有の Key-Value 状態。型検査（string/number/boolean）、未定義参照エラー、値が変わった時だけ購読者へ通知。 |
| `core/events.js` | (要素オブジェクト, イベント種別) 単位のイベント表。重複登録防止、要素削除・画面切替時の解除。 |
| `core/http.js` | `HTTP.get` のホスト側実装。`fetch` GET、15 秒タイムアウト、非 2xx / ネットワークエラーの正規化。 |
| `core/platform.js` | Web プラットフォーム API の純粋関数（`sanitizeFilename` / `defaultMimeType` / `resolveNavigationUrl` / 正規化関数）、共有 op コード `WEB_OPS`、ヘッドレス実装。 |
| `core/wren-engine.js` | 公式 Wren VM (wasm) との文字列受け渡し、UI/HTTP/Web API ブリッジ、Wren エラーの構造化。 |
| `core/runtime.js` | manifest 読み込み、起動、状態・イベント・Wren・Renderer の接続、画面遷移・履歴・埋め込み・HTTP 完了処理、プラットフォーム API と動的 DOM 操作、エラー報告。DOM 非依存。 |
| `renderer/web/web-renderer.js` | UI ツリーを DOM へ変換。ネイティブ要素へのマッピング、入力同期、対象要素のみ更新、独自モーダルダイアログ、各ウィジェット（リスト / アコーディオン / プルダウン / サイドバー / FAB / タブ / 写真付きカード / 独自チェック・ラジオ・スイッチ）、コンテナ拡大遷移。動的 DOM 用の `refreshElement` / `insertSubtrees` / `removeSubtreeDom` / `bindEvent` / `updateTextNode` を持つ。 |
| `renderer/web/web-platform.js` | ブラウザ実装のプラットフォームサービス（Clipboard / Download / Device / Location / Notification）。遷移フック `setNavigateHook` を備える。 |
| `renderer/web/theme.js` | ブランドカラーから Material 3 のトーンを導出する純粋関数と CSS 変数の適用。DOM 非依存（単体テスト対象）。 |
| `renderer/web/motion.js` | Web Animations API によるモーション（遷移・展開・フェード・リップル・チェック描画）。`prefers-reduced-motion` を尊重。 |
| `wren/bridge.c` | C ブリッジ。VM 生成、`UI` / `Storage` / `HTTP` / `I18n` / `Clipboard` / `Download` / `Device` / `Location` / `Notify` / `DOM` foreign static メソッド、`mb_wren_*` エクスポート。新型は `mb_host_web(op, a..e, out, outCap)` に集約。 |
| `web/app.js`, `web/index.html`, `web/style.css` | ブラウザ起動用シェル（Examples ▾ ランチャー、Material 3 Expressive の CSS）。`?app=` で manifest を指定。 |

Renderer は UI ファイルも Wren も解析しない。Runtime は DOM に触れない。他プラットフォーム向け Renderer は
`mount(tree, callbacks)` / `updateElement(node, patch)` / `showAlert(message)` / `showError(error)` / `destroy()` を実装すれば差し替えられる。
遷移アニメーション用の `captureOrigin(node)` / `clearOrigin()` / `leaveScreen(direction)` は任意実装で、無い場合は
Runtime がアニメーションなしで画面を差し替える（`direction` / `canBack` / `themePrimary` は `mount` の callbacks で渡る）。

## 3. UI 記述言語

### コンポーネントと属性

既存 8 種（`window`, `column`, `row`, `text`, `button`, `input`, `image`, `space`）に加え、Android XML の主要コンポーネントに対応する要素を追加した。CSS 相当の装飾属性は持たず、寸法・間隔・配置・値のみを扱う。

| コンポーネント | 種類 | 許可属性 | 対応元・備考 |
|---|---|---|---|
| `window` | コンテナ（ルート専用） | `title`, `primary`, `back` | Web では標準で全画面。`primary` は画面単位のブランドカラー、`back` は `auto`/`true`/`false` |
| `column` / `row` | コンテナ | `id`, `width`, `height`, `padding`, `spacing` | LinearLayout 縦 / 横 |
| `scroll` | コンテナ | `id`, `width`, `height`, `padding`, `spacing` | ScrollView |
| `frame` | コンテナ | `id`, `width`, `height`, `padding` | FrameLayout（子を重ね配置） |
| `card` | コンテナ | `id`, `width`, `height`, `padding`, `spacing` | CardView。直下の `image` を端まで広げて写真付きカードにする |
| `grid` | コンテナ | `id`, `width`, `height`, `padding`, `spacing`, `columns` | GridLayout（`columns` は正の整数） |
| `divider` | リーフ | `id`, `width`, `height` | 区切り線 |
| `embed` | リーフ | `id`, `screen`（必須）, `width`, `height` | 別画面の `<window>` を埋め込む |
| `space` | リーフ | `id`, `width`, `height` | 空白領域 |
| `text` | リーフ（テキスト可） | `id`, `bind`, `size`, `width`, `height` | TextView |
| `badge` | リーフ（テキスト可） | `id`, `bind`, `size`, `width`, `height` | バッジ |
| `image` | リーフ | `id`, `src`（必須）, `width`, `height` | ImageView |
| `button` | リーフ（テキスト可） | `id`, `on-click`, `to`, `toggle`, `variant`, `size`, `width`, `height` | Button。`variant` は filled/tonal/outlined/text、`to` は遷移、`toggle` は開閉 |
| `chip` | リーフ（テキスト可） | `id`, `on-click`, `size`, `width`, `height` | Chip（クリック可能） |
| `input` | リーフ | `id`, `bind`, `placeholder`, `size`, `width`, `height`, `on-change` | EditText 1 行 |
| `textarea` | リーフ（テキスト可） | `id`, `bind`, `placeholder`, `rows`, `size`, `width`, `height`, `on-change` | EditText 複数行。テキスト内容は初期値 |
| `checkbox` | リーフ（テキスト可） | `id`, `bind`, `checked`, `size`, `width`, `height`, `on-change` | CheckBox（真偽値） |
| `switch` | リーフ（テキスト可） | `id`, `bind`, `checked`, `size`, `width`, `height`, `on-change` | Switch（真偽値） |
| `radio-group` | コンテナ | `id`, `bind`, `width`, `height`, `padding`, `spacing`, `on-change` | RadioGroup。子は `radio` のみ |
| `radio` | リーフ（テキスト可） | `value`（必須）, `checked`, `size` | RadioButton。`radio-group` 専用 |
| `slider` | リーフ | `id`, `bind`, `value`, `min`, `max`, `step`, `width`, `height`, `on-change` | SeekBar / Slider（数値） |
| `select` | コンテナ | `id`, `bind`, `size`, `width`, `height`, `on-change` | Spinner。子は `option` のみ |
| `option` | リーフ（テキスト可） | `value`（必須）, `selected` | `select` 専用 |
| `progress` | リーフ | `id`, `bind`, `value`, `max`, `indeterminate`, `width`, `height` | ProgressBar（数値進捗バー / 不確定スピナー） |
| `list` | コンテナ | `id`, `width`, `height`, `padding` | 連結リスト。子は `list-item` のみ |
| `list-item` | コンテナ（テキスト可） | `id`, `bind`, `on-click`, `to`, `toggle`, `size`, `width`, `height` | 行自体がボタン / 遷移起点 / トグル。子要素は trailing に並ぶ |
| `accordion` | コンテナ | `id`, `width`, `height`, `padding` | 子は `accordion-item` のみ |
| `accordion-item` | コンテナ | `id`, `bind`, `title`（必須）, `open`, `on-change` | 高さの伸縮＋中身フェードで開閉。値は開閉の真偽値 |
| `sidebar` | コンテナ | `id`, `bind`, `open`, `width`, `padding`, `spacing`, `on-change` | 横からスライドインするドロワー（スクリム付き）。値は開閉の真偽値 |
| `fab` | コンテナ（テキスト可） | `id`, `on-click`, `to`, `size`, `width`, `height` | 浮遊ボタン。`fab-action` を持つと拡張 FAB |
| `fab-action` | リーフ | `id`, `label`（必須）, `on-click`, `to` | 拡張 FAB の項目 |
| `tabs` | コンテナ | `id`, `bind`, `size`, `width`, `on-change` | 子は `tab` のみ。インジケータがスライド |
| `tab` | リーフ（テキスト可） | `value`（必須）, `panel` | `panel="id"` でパネルを自動開閉 |

### 属性・型の規則

- 寸法（`width`/`height`/`padding`/`spacing`/`size`）は非負の数値（px 相当）。`px` などの単位や `fill` は未対応。
- `id` / `bind` は識別子（英字・`_` 始まり、英数字・`_`・`-`）。`on-click` / `on-change` は Wren メソッド名（英字・`_` 始まり、英数字・`_`）。
- `columns` / `rows` は正の整数。`checked` / `selected` / `indeterminate` は `"true"` / `"false"`。`min`/`max`/`value`/`step`（`slider`/`progress`）は数値で、`min < max`、`step > 0`、`progress` の `max > 0` を検証。
- `bind` の期待型はコンポーネントで決まる: `text`/`badge`/`input`/`textarea`/`radio-group`/`select` → string、`checkbox`/`switch` → boolean、`slider`/`progress` → number。同じ状態キーを異なる型で束縛すると `UI_STATE_TYPE_MISMATCH`。
- 値保持要素（`UI.get`/`UI.set` 可能）: `text`, `badge`, `button`, `chip`, `input`, `textarea`, `checkbox`, `switch`, `radio-group`, `select`, `slider`, `progress`。
- `radio-group` と `select` はそれぞれ `radio` / `option` のみを子に持ち、最低 1 個必要。`radio` は `radio-group` 外、`option` は `select` 外ではエラー。
- `embed` は作者による子要素・テキストを持てない（実行時に埋め込みツリーが子として付与される）。
- 属性値は `"` または `'` で囲む。`&amp;` 等の基本エンティティと数値文字参照をデコード。
- コメント `<!-- ... -->` は無視。テキストノードは前後空白をトリムし、空なら破棄。
- ルートは `<window>` 1 個のみ。`window` のネスト不可。コンテナに直接テキスト不可、リーフに要素子不可。
- `id` の重複、未定義コンポーネント、未定義属性、属性値の不正はすべてエラー（黙って無視しない）。
- 初期値: `checkbox`/`switch` は `checked`（既定 false）、`radio-group` は `checked` の `radio` の `value`（無ければ先頭）、`select` は `selected` の `option` の `value`（無ければ先頭）、`slider` は `value`（無ければ `min` か 0）、`progress` は `value`（既定 0）、`textarea` はテキスト内容、`input` は空文字。`accordion-item` / `sidebar` は `open`（既定 false＝折りたたみ / 閉）、`tabs` は先頭タブの `value`、`list-item` はテキスト内容。
- `list-item` は `list` の中、`accordion-item` は `accordion` の中、`tab` は `tabs` の中、`fab-action` は `fab` の中でのみ使える（それ以外は `UI_INVALID_CHILD`）。
- `to` は画面名、`toggle` / `panel` は要素 id、`primary` は `#RGB` / `#RRGGBB`、`back` は `auto`/`true`/`false`、`variant` は filled/tonal/outlined/text のみ許可。

### パーサーのエラー（`UI_PARSE_ERROR`）

ファイル名・行番号・列番号（1 始まり）・要素・属性を含む。
例: `Mismatched closing tag </row>: expected </text> (opened at line 3, column 9) | at app/main.ui:3:40 | element </row>`

## 4. Wren 連携・UI API

- モジュール `main` に UI プリレード（`class UI` / `class Storage` / `class HTTP` / `class I18n`）を先に解釈し、続けて `main.wren` を解釈する（行番号は main.wren と一致）。
- `App` クラスを `App.new()` でインスタンス化し、`on-click` / `on-change` の関数名を `App` の 0 引数メソッドとして起動時に検証する（`wren_vm.h` の内部メソッド表を参照して存在確認）。
- `UI` は `main.wren` からそのまま使える foreign static クラス:

| API | 動作 |
|---|---|
| `UI.set(id, value)` | 要素 id を探し、`bind` があれば状態キーを更新して同じキーに紐づく全要素を差分更新。`bind` がない値保持要素は型に合う値を直接更新（boolean/number/string）。要素がなく状態キーとして存在すれば状態更新。それ以外はエラー。 |
| `UI.get(id)` | 要素 id → 現在値（bind 要素は状態の値）、なければ状態キー、それもなければエラー。戻り値は文字列。 |
| `UI.show(id)` / `UI.hide(id)` | 要素の表示状態を切り替える（変化がないときは更新しない）。`embed` や新コンテナにも使える。 |
| `UI.navigate(screen)` | `manifest.json` の `screens` にある画面へ切り替え、現在の画面を履歴に積む。 |
| `UI.back()` | 履歴から 1 つ前の画面へ戻る（履歴に積まない）。履歴が空なら `UI_HISTORY_EMPTY`。 |
| `UI.canBack()` | 戻れる画面があるか（Bool）。 |
| `UI.alert(message)` | Renderer の `showAlert(message)` を呼ぶ。Web では独自モーダルダイアログ。 |
| `UI.log(message)` | Logger に info レベルで出力。 |
| `I18n.locale` / `I18n.setLocale(locale)` | 現在ロケールの取得 / 切替。切替時は現在画面の `@string/key` をその場で再展開し、Renderer の `updateLocale()` で各ウィジェットの表示を更新する。未対応ロケールは `UI_API_ERROR`。 |
| `I18n.t(key)` / `I18n.has(key)` | 現在ロケール→既定ロケール→キーの順で取得 / 存在確認。 |

- 値の型: Wren の String / Num / Bool を kind タグ付きで渡す。`text`/`input` 等の文字列バインド状態に数値をそのまま `UI.set` すると `UI_STATE_TYPE_MISMATCH`。数値バインド（`slider`/`progress`）には Num、真偽値バインド（`checkbox`/`switch`）には Bool を渡す。
- `UI.*` / `HTTP.get` の失敗は C ブリッジが `wrenAbortFiber` で Wren ランタイムエラーにし、Runtime 側で「コード・Wren の行・要素・属性・原因・スタック」を付けて報告する。エラーを握りつぶさない。
- 実行エラー後もアプリは動作を続け、Renderer は**エラー色のトースト**（`.mb-error-panel.mb-error-toast`、アニメーションなし、先頭約 20 文字＋省略の概要）を即時表示する。詳細は Logger の error（コンソール）に出力される。
- Wren のスタックフレームのうち、プリレードの Wren ラッパー（`HTTP.get` の `get(_,_,_)` 等）の行はエラー行の決定から除き、呼び出し元の App メソッドの行（main.wren 基準）を報告する。

### 画面遷移と履歴

- `manifest.json` に任意で `"screens": { "settings": "app/settings.ui" }` を書くと `UI.navigate("settings")` で切り替えられる。`"main"` はエントリー画面。
- Runtime は `history` 配列を持つ。`navigate(screen)` は画面の読み込み・検証に成功した後、現在の画面と異なる場合に `history.push(currentScreen)` してから切り替える。`back()` は履歴末尾の画面を読み込み・検証してから `pop` して切り替える（失敗時は履歴を減らさない）。
- 遷移時は「取得 → パース → 検証 → 埋め込み読み込み → 実行時検証（id 一意性・バインド型） → ハンドラ検証」がすべて成功してから、旧画面の DOM リスナー・イベント表・状態購読を破棄し、新しい UI ツリーを生成して再マウントする（画面遷移は全画面の差し替えであり、通常の状態更新では絶対に全再構築しない）。
- App インスタンスと状態キーの値は画面間で保持される。同じ状態キーを束縛する要素は既存の値を引き継ぐ（型が合わない場合は遷移エラー）。
- 未定義画面は `UI_SCREEN_NOT_FOUND`。遷移先の UI ファイル欠落・パースエラー等は `UI.navigate` / `UI.back` 呼び出し元のイベントエラーとして報告され、旧画面・履歴は維持される。
- 履歴エントリは画面名に加えて、前進時に使った遷移モード（`transition`）と、離れる前のスクロール位置（`.mb-window-content` と各 `.mb-scroll` の `scrollTop`）を `_historyEntries` に保存する。`back()` は同じモードで逆再生し、マウント直後にスクロール位置を `behavior: 'instant'` で復元する（`.mb-window-content` の `scroll-behavior: smooth` により復元がアニメーションしないようにするため）。
- 画面遷移パラメータの渡し合いは未実装。

### ウィンドウ埋め込み（`<embed screen="..."/>`）

- `<embed screen="widget"/>` は `manifest.json` の `screens` にある画面名を参照し、その UI ファイル（ルートは `<window>`）を現在のツリーの子として読み込む。
- 起動時・画面遷移時に、画面差し替えの前に埋め込み先を再帰的に読み込み・検証する（`_loadEmbeds`）。読み込まれた `<window>` ツリーは `embed` ノードの `children` に付与され、`id` 索引・状態バインディング・イベント登録・ハンドラ検証は通常の要素と同じ経路で処理される。
- 埋め込み先のイベントハンドラは同じ `App` クラスのメソッド。状態キーは共有され、外側の束縛要素にも反映される。
- 画面遷移・`dispose` では `events.clear()`、状態購読解除、Renderer の `destroy()`（DOM リスナー解除）が全画面（埋め込み含む）に及ぶ。イベント表はノードの文字列 uid ではなく要素オブジェクトをキーにしているため、画面ごとに uid がリセットされても古いノードの参照と衝突しない。
- 埋め込み先の画面名不明は `UI_SCREEN_NOT_FOUND`（メッセージは `UI.embed: ...`、要素・`screen` 属性付き）、ファイル欠落は `UI_FILE_NOT_FOUND`、ハンドラ欠落は `UI_EVENT_HANDLER_NOT_FOUND`（埋め込みファイル名・行付き）。
- 画面の循環参照は `UI_EMBED_CYCLE`、入れ子が 5 段を超える場合は `UI_EMBED_DEPTH`。外側と埋め込み先の `id` 重複は `UI_DUPLICATE_ID`、バインド型の衝突は `UI_STATE_TYPE_MISMATCH`（実行前検査）。
- 埋め込み先に独立した Wren ファイルは持たない（エントリーの `App` クラスを共有する）。

### HTTP API（`HTTP.get`）

- Wren プリレード:

```wren
class HTTP {
  foreign static get_(url, onSuccess, onError)
  static get(url, onSuccess) { get_(url, onSuccess, null) }
  static get(url, onSuccess, onError) { get_(url, onSuccess, onError) }
}
```

- host import `env.mb_host_http(url, onSuccess, onError, out, outCap)` が非同期リクエストを開始し、`UI.*` と同様に同期エラー時は out バッファにエラーを書いて `-1` を返す（C 側で `wrenAbortFiber`）。
- Runtime は呼び出し時点で以下を同期検証する: URL が非空、スキームが `http`/`https`（相対 URL は `manifest.json` を基準に `loader.resolve`）、`onSuccess` が `App` の 1 引数メソッド `name(_)` として存在、`onError`（指定時）も同様。この検査は Wren 実行中に行うため、VM API スタックを触らない `mb_wren_has_app_method` export を使う（`mb_wren_has_method` は `wrenGetVariable` で API スタックを使うため実行中の再入に不適）。
- 完了時は `mb_wren_call_string` で `onSuccess(body)` または `onError(reason)` を呼ぶ。コールバック内の Wren エラーは `UI_ELEMENT_NOT_FOUND` 等の原因・ファイル・行・スタック付きでエラートーストとコンソールログへ報告される。コールバックが `UI.navigate` / `UI.back` を呼んだ場合は完了後に画面反映する。
- `onError` 省略時は `HTTP_ERROR` として報告（アプリは動作継続）。`dispose` 後に届いたレスポンスは無視する。
- `core/http.js` の `createFetchHttpClient` は `fetch(url, { method: 'GET', headers: { Accept: ... }, cache: 'no-store', signal })` を使い、15 秒の `AbortController` タイムアウト、非 2xx は `HTTP <status> <statusText>`、ネットワークエラーは `Network error: ...` として理由文字列を作る。テストでは `httpClient` を注入可能。
- 公開時間 API の選定:
  - `https://timeapi.io/api/Time/current/zone?timeZone=Asia/Tokyo` は `Access-Control-Allow-Origin: *` を返すことを curl で確認したが、実測で断続的に `502 Bad Gateway`（CORS ヘッダー無し）を返し、ブラウザでは CORS エラーになることを確認した。
  - `https://worldtimeapi.org/api/timezone/Asia/Tokyo` と `https://worldclockapi.com/api/json/utc/now` はこの環境から到達できなかった。
  - 複数のキー不要 CORS 対応 API を Chromium から繰り返し取得して検証し、安定して取得できた `https://clockoftheworld.com/api/time/Asia/Tokyo`（`timezone` / `datetime` を返す、CORS `*`）を採用した。
  - ローカルテスト用に `tools/serve.mjs` が `GET /api/time?timeZone=Asia/Tokyo`（`dateTime` / `timeZone` 形式の JSON、`Access-Control-Allow-Origin: *`）を提供する。`examples/http-time` は両方のキー形式を Wren 側で抽出して表示する。

## 5. 状態管理

- 状態は Runtime 所有の `StateStore`（Map）。キーは UI の `bind` から定義される。未定義キーの `get`/`set`/`subscribe` はエラー。
- 型は string / number / boolean。最初に定義された型を保持し、以降の束縛・書き込みは同じ型のみ許可（`UI_STATE_TYPE_MISMATCH`）。画面遷移・埋め込みで同じキーを同じ型で再束縛した場合は既存の値を保持する。
- 値が等しい場合（`Object.is`）は通知も再描画も行わない。変更時はそのキーの購読者（束縛要素）だけを更新し、Renderer には対象要素のパッチ（`{value}` など）だけを渡す。
- `<input>` / `<textarea>` の `input` イベントは Runtime の `handleInput` が文字列として状態へ反映する。`<checkbox>` / `<switch>` は真偽値、`<slider>` は数値、`<radio-group>` / `<select>` は文字列として反映し、`on-change` がある要素は値の同期後に `change` イベントとしてハンドラを呼ぶ（`handleChange`）。
- DOM の入力値をそのまま保つため、同じ値の再代入は行わない（カーソル飛び防止）。
- 同じ状態キーに複数要素を束縛可能（例: `note` をメイン画面の入力欄・埋め込み内の入力欄・テキストに表示）。

## 6. イベント管理

- `EventManager` が要素オブジェクト → (イベント種別 → ハンドラ) を管理。同じ要素・同じイベントの二重登録は `UI_EVENT_DUPLICATE`。文字列 uid ではなくオブジェクトをキーにするため、画面遷移で uid が再利用されても古い要素の参照と衝突しない。
- 起動時・画面遷移時に `on-click` と `on-change` の全ハンドラが `App` クラスに存在するかを確認し、無ければ `UI_EVENT_HANDLER_NOT_FOUND`（全件のハンドラ名・属性・ファイル・行・列を列挙）。
- 画面遷移・`dispose` で `events.clear()`、Renderer の `destroy()` で DOM リスナーをすべて解除（リーク防止）。埋め込み先のイベントも同様に解除される。
- 1 要素 1 リスナーのみ登録し、その DOM リスナーを保持して確実に解除する。
- Wren 側で例外が起きても DOM リスナーやイベント表は壊れない（同じボタンを何度でも押せる）。

## 7. エラー処理・ログ

- `MosaicError` が `code` / `message` / `file` / `line` / `column` / `element` / `attribute` / `cause` / `related` を持つ。
- 主なコード:
  - ファイル: `MANIFEST_NOT_FOUND`, `MANIFEST_INVALID`, `LOCALE_NOT_FOUND`, `LOCALE_INVALID`, `UI_FILE_NOT_FOUND`, `WREN_FILE_NOT_FOUND`
  - UI: `UI_PARSE_ERROR`, `UI_UNKNOWN_COMPONENT`, `UI_UNKNOWN_ATTRIBUTE`, `UI_INVALID_ATTRIBUTE_VALUE`, `UI_MISSING_ATTRIBUTE`, `UI_DUPLICATE_ID`, `UI_INVALID_ROOT`, `UI_INVALID_CHILD`
  - 接続: `UI_EVENT_HANDLER_NOT_FOUND`, `UI_EVENT_DUPLICATE`, `WREN_COMPILE_ERROR`, `WREN_RUNTIME_ERROR`, `WREN_APP_NOT_FOUND`, `WREN_APP_INSTANTIATION_ERROR`
  - API/状態: `UI_ELEMENT_NOT_FOUND`, `UI_STATE_NOT_FOUND`, `UI_STATE_TYPE_MISMATCH`, `UI_ELEMENT_NOT_VALUE_BEARING`, `UI_SCREEN_NOT_FOUND`, `UI_NAVIGATE_FAILED`, `UI_HISTORY_EMPTY`, `UI_EMBED_CYCLE`, `UI_EMBED_DEPTH`, `UI_API_ERROR`
  - HTTP: `HTTP_ERROR`
  - 描画/基盤: `RENDER_ERROR`, `WREN_LOAD_ERROR`, `RUNTIME_NOT_STARTED`
- ログレベル: `debug` < `info` < `warn` < `error`。既定は `info`、`manifest.runtime.logLevel` で変更可能。起動時に「アプリ名・要素数・イベント数・状態キー数」を 1 行出力し、通常の UI 操作では大量ログを出さない。`UI.log` と `System.print` は info、エラーは error。
- ブラウザではエラーを**エラートースト**（`.mb-error-panel.mb-error-toast`、`role="alert"`、画面下部中央、エラー色背景＋白文字、左ボーダーなし、`animation: none` / `transition: none`、約 20 文字の概要のみ）で即時表示し、詳細（コード・ファイル:行:列・要素・原因・スタック）はコンソールログに出力する。8 秒で自動的に消える。起動時エラーはアプリをマウントせずトーストのみ。イベント実行時エラーはトーストを差し替えつつアプリは操作可能なまま。`errorSummary()` は `error.message` の先頭 1 行を 20 文字（コードポイント単位）で切り、省略時は `…` を付ける。

## 8. manifest.json

```json
{
  "name": "Counter",
  "version": "1.0.0",
  "description": "…（任意）",
  "entry": { "ui": "app/main.ui", "wren": "app/main.wren" },
  "screens": { "settings": "app/settings.ui", "widget": "app/widget.ui" },
  "theme": { "primary": "#449966" },
  "defaultLocale": "en",
  "locales": { "en": "locales/en.json", "ja": "locales/ja.json" },
  "runtime": { "logLevel": "info", "appClass": "App" }
}
```

- `name` と `entry.ui` / `entry.wren` は必須。未知のフィールドは `MANIFEST_INVALID` で拒否（画面構造やロジックは書けない）。
- `defaultLocale` はロケールタグ（`en` / `ja-JP` など）、`locales` はロケールタグ→ JSON パスの対応。`locales` は 1 件以上必須で、`defaultLocale` を書く場合は `locales` のキーのいずれかでなければならない。
- `theme.primary` はアプリのブランドカラー（`#RGB` / `#RRGGBB` のみ、未指定は `#449966`）。`theme` に他のキーは書けない。
- パスは manifest.json からの相対パス。`assets/` 内の画像参照（`src`）は UI ファイルの場所から、`HTTP.get` の相対 URL は manifest.json の場所から解決。

## 9. Web Renderer の対応

| UI | DOM | 備考 |
|---|---|---|
| `window` | `div.mb-window[role=application]` + `.mb-window-bar`（`.mb-window-back` + `.mb-window-title`）+ `.mb-window-content` + `.mb-window-overlays` + `.mb-fab-layer` | ルートの `window` は `.app-root`（`position: fixed; inset: 0`）いっぱいに広がる。`title` はアプリバー（64px）、`back` に応じて戻るボタン、`primary` はそのウィンドウ要素の CSS 変数のみ上書き |
| `column` / `row` | `div.mb-column` / `div.mb-row` | flex 縦/横、`spacing` → `gap`、`padding` → `padding` |
| `scroll` | `div.mb-scroll` | flex 縦、`overflow: auto`。画面直下（`.mb-window-content > .mb-scroll`）のときは `padding: 0 !important` で window content の余白（20px/8px/40px）と二重にしない（カード内などの子スクロールは固有 padding を維持） |
| `frame` | `div.mb-frame` | CSS grid で全子を同じセル（`grid-area: 1 / 1`）に重ねる |
| `card` | `div.mb-card` | 白サーフェス + 角丸 20px + 柔らかい薄影（`--mb-drop-card`、α 0.04/0.025）。直下に `image` があると `.mb-card-media`（画像を端まで、残りを `.mb-card-body`） |
| `grid` | `div.mb-grid` | `columns` → `grid-template-columns: repeat(N, minmax(0, 1fr))` |
| `divider` | `div.mb-divider[role=separator]` | 1px の区切り線 |
| `embed` | `div.mb-embed` 内に埋め込み先の `div.mb-window` | 埋め込みウィンドウは枠・影付きのサブウィンドウ表示 |
| `text` | `span.mb-text` | `textContent` |
| `badge` | `span.mb-badge` | プライマリー色の小さなバッジ |
| `button` | `button[type=button].mb-button.mb-button-{variant}` | `click` リスナー 1 個。`variant` で filled / tonal / outlined / text のクラス |
| `chip` | `button[type=button].mb-chip` | `click` リスナー 1 個 |
| `input` | `input[type=text].mb-input` | `input` / `change` リスナー。`placeholder` |
| `textarea` | `textarea.mb-textarea` | `rows`、`input` / `change` リスナー |
| `checkbox` | `label.mb-checkbox` + 透明な `input[type=checkbox]`（全面オーバーレイ）+ `.mb-checkbox-box > svg.mb-checkbox-mark` | 独自描画。チェックは SVG パスの `stroke-dashoffset` 描画、押下時にスプリング＋リップル。`aria`/キーボードはネイティブ input が担保 |
| `switch` | `label.mb-switch` + 透明な `input` + `.mb-switch-track > .mb-switch-handle` | 独自描画。トラック色とノブ移動を CSS transition |
| `radio-group` / `radio` | `div.mb-radio-group` + `label.mb-radio` + 透明な `input[type=radio]` + `.mb-radio-circle > .mb-radio-dot` | グループの uid から name を生成。内ドットはスプリングで拡大 |
| `select` / `option` | `div.mb-select[role=combobox]` + `.mb-select-value` + body 直下の `.mb-menu[role=listbox] > .mb-menu-item[role=option]`（`.mb-menu-label` + `.mb-menu-check`） | **ネイティブ `<select>` は使わない**。Material 2 風メニュー：外枠は角丸 20px・`--mb-shadow-4`、**外枠の padding は 0**で項目は**角丸 0**・左右 20px パディング、項目幅＝メニュー幅（全幅の矩形ホバー／キーボードフォーカス）。選択中は背景色を変えず**右端のチェックアイコンのみ**。開いた直後は行をハイライトせず、ポインタ移動／キー操作で初めてアクティブ行を塗る。↑↓ / Home / End / Enter / Space / Escape / Tab とマウスで選択 |
| `slider` | `input[type=range].mb-slider` | `min`/`max`/`step`、`input` / `change` リスナー |
| `progress` | `div.mb-progress[role=progressbar]` + 確定バー `.mb-progress-track > .mb-progress-bar` / 円形不確定 `svg.mb-progress-spinner`（track + arc の 2 円） / 横長不確定 `.mb-progress-linear-track > .mb-progress-linear-bar` | 円形は CSS の `stroke-dasharray` / `stroke-dashoffset` アニメーション（`mb-spinner-snake`）＋回転。`variant="linear"` は `value` 未指定または `indeterminate="true"` で左右ループ（`mb-linear-loop`）。`indeterminate="true"` で circular、`variant="linear"` で linear |
| `image` | `img.mb-image` | `src` を解決、`alt=""`、`draggable=false` |
| `space` | `div.mb-space[aria-hidden=true]` | width/height |
| `list` / `list-item` | `div.mb-list[role=list]` + `div.mb-list-item`（`.mb-label`, `.mb-list-item-trailing`, `.mb-list-item-chevron`） | 連結グループ（角丸 24px、行間 0、行間の 1px 罫線）。`on-click`/`to`/`toggle` がある行は `role=button`・tabindex・Enter/Space 対応 |
| `accordion` / `accordion-item` | `div.mb-accordion` + `.mb-accordion-header`（`aria-expanded`）+ `.mb-accordion-body > .mb-accordion-content` | ヘッダークリックで高さを伸縮し中身をフェード。開閉状態は要素の `data-open` と `visible` が一致 |
| `sidebar` | `div.mb-sidebar`（`.mb-sidebar-scrim` + `aside.mb-sidebar-panel[role=dialog]`） | `window` の `.mb-window-overlays` に配置。CSS transition でスライド、スクリムで暗転、Escape・スクリムクリックで閉じる。閉時は `inert` + `aria-hidden` |
| `fab` / `fab-action` | `div.mb-fab-host` + `.mb-fab-actions > button.mb-fab-action` + `button.mb-fab` | `.mb-fab-layer` に右下固定。`fab-action` を持つと拡張 FAB になり、ステガーで展開・アイコンが 45° 回転 |
| `tabs` / `tab` | `div.mb-tabs[role=tablist]` + `button.mb-tab[role=tab]` + `.mb-tab-indicator` | インジケータの幅と位置を補間。`panel="id"` のパネルを自動開閉（マウント時は無アニメーション） |

- 各要素に `data-mb-component`, `data-mb-uid`, `data-mb-id` を付与（テスト・デバッグ用）。`radio` / `option` / `tab` は `data-mb-component` と `data-mb-value` を持つ。
- 幅・高さ・余白・間隔・文字サイズ・グリッド列数のみインラインスタイルで反映。色・影・角丸などの装飾属性は持たない（見た目は `web/style.css` の Material 3 Expressive テーマと `theme.js` のトーンで統一）。`sidebar` の `width` はパネルに適用する。
- 非表示は `hidden` 属性で切り替え（CSS で `display:none !important`）。ただし汎用要素の show/hide は高さアニメーションの完了後に `hidden` を立て、表示時は `hidden` を外してから高さを広げる。`accordion-item` / `sidebar` は `visible` を開閉状態として扱う。
- `updateElement(node, patch)` は `value` と `visible` だけを対象要素に反映する。`value` は要素種別に応じて `.value` / `.checked` / `.textContent` / プログレスバー幅 / ラジオ選択 / プルダウンの表示値 / タブ選択へ反映する。
- `updateLocale(node)` はロケール切替後に Runtime から全ノードに対して呼ばれ、そのノードが所有する DOM（ウィンドウタイトル、ツールバー、placeholder、セレクトの選択肢、タブ、ボトムナビ、ラジオ、アコーディオン、チャットの作者/時刻、チェック/スイッチのラベル等）を新しい翻訳文字列へ更新する。
- `captureScroll()` / `restoreScroll(state)` は `.mb-window-content` と全 `.mb-scroll` の `scrollTop` を DOM 順で保存・復元する（復元は `behavior: 'instant'`）。
- `showError(error)` は `.mb-error-panel.mb-error-toast` を即時追加する（トースト用の WAAPI アニメーションは使わない）。
- `mount` した DOM のルートは状態更新で差し替えない（部分更新のため要素の同一性が保たれる）。
- `UI.alert` は `document.body` に `.mb-dialog-backdrop` + `div.mb-dialog[role=alertdialog][aria-modal=true]`（タイトル・本文・OK ボタン）を追加する独自モーダル。OK ボタン、Enter、Escape で閉じ、フォーカスを OK に移す。連続呼び出しはキュー表示。`window.alert()` は使用しない。`destroy()` で開いているダイアログとキューを破棄する。
- `web/style.css` は Material 3 Expressive のテーマ。色は `--mb-*` 変数（`theme.js` が要素へ設定）だけを参照し、既定値はブランドカラー `#449966` から導出したもの。角丸は M3 と M2 の中間（カード 20px / グループ 16px / メニュー 20px / ダイアログ・シート 24px / 入力・プルダウンは M2 風の 4px ＋下線 / ボタンはピル＝**長辺 / 2 を上限**）、白サーフェス＋最小限の枠線、補助文字は無彩色グレー。チャットバブルは影なし（受信 = Primary Container、送信 = Primary / on-primary）。グラデーションやガラス調の装飾、リップルは使わない。
- `web/icons.css` は 0f8 アイコン 100 種の mask 画像（`tools/sync-icons.mjs` が生成）。`<icon>` と各ウィジェットの `icon=` はこのファイルだけで描画され、外部 CDN を参照しない。
- `web/index.html` の右上に **Examples ▾** フローティングランチャーがあり、全 Example へ切り替えられる（現在の Example をハイライト）。

## 10. 未実装・未検証（Phase 4 以降 / 残課題）

- **Phase 4 Android Renderer**（Kotlin + Jetpack Compose、JNI での Wren VM 組み込み、実機テスト）: 未実装。
- **Phase 5 iOS Renderer**（SwiftUI、C ブリッジ、実機テスト）: 未実装。
- **no_std 環境**: 未実装（上記 1 節に調査メモのみ）。
- **Phase 6 拡張の残り**: 汎用 `Platform.*` API、画面遷移パラメータ渡し、画像以外のアセット管理は未実装（画面遷移アニメーション・永続化・プラットフォーム API・動的 DOM は Web のみ実装済み）。
- 遷移アニメーションの戻り先は新規マウントだが、履歴に保存したスクロール位置を復元する。ウィンドウ内の複数 `.mb-scroll` は DOM 順で対応付けている。
- アニメーションは Web Animations API と CSS transition に依存。`prefers-reduced-motion: reduce` では即時反映。他ブラウザ（Safari / Firefox）とモバイル実機での挙動は未検証（`clip-path` の keyframe 補間、SVG `stroke-dasharray` の補間、`inert` は特に未確認）。
- 多言語はフラットな key→文字列 JSON のみ。複数形・補間・RTL・日付/数値書式は未対応。
- `bottom-sheet` はドラッグで閉じられない（スクリム / Escape / `UI.hide` のみ）。並び替えリストはタッチ長押し・自動スクロール・行高の変化アニメーションに未対応。
- 光学カーソル `caret="smooth"` は任意・実験的機能で、既定は無効（理由と限界は 16 節）。`caret` を有効にした入力欄では、テキスト選択のハイライトと IME 変換中のカーソルはネイティブ描画に戻る。入力イベント／カーソル移動の直後は点滅を止めて常時点灯し、入力が 700ms 止まると点滅を再開する（`.mb-caret-typing` が `animation: none` を付ける）。
- `<tab panel="...">` のパネル開閉は Renderer が所有するため、同じパネルを Wren の `UI.show`/`UI.hide` と併用すると状態がずれる可能性がある（併用しない前提）。
- `sidebar` は `window` 直下、`fab` は `window` 直下（右下固定）に置く前提。埋め込みウィンドウ内の `sidebar` はそのウィンドウ内に重なる。
- 埋め込み画面は UI ファイルのみを持ち、エントリーの `App` クラスのロジックと状態を共有する（埋め込み専用 Wren・独立状態は未対応）。
- 動的 DOM（`DOM.*`）は Web 実装のみ。`<embed>` の動的追加、`tab` / `option` / `radio` 単体の `DOM.create`（id 属性を持てないため）、属性パッチの差分適用（`setAttr` は対象 DOM の再構築で反映）は未対応・対象外です。
- プラットフォーム API（`Clipboard` / `Download` / `Device` / `Location` / `Notify`）は Web 実装のみで、ネイティブ（Android / iOS）は後続です。Node は安全なヘッドレス実装です。
- テキストのリッチ表現（子要素混在・インライン書式）は無し。
- HTTP は GET のみ。リクエストヘッダー指定、POST 等、キャンセル API は未実装。ブラウザの CORS ポリシーに従う。公開 API は外部サービスのため可用性は保証されない（timeapi.io のように断続的に 502 を返すサービスもあった）。
- 画像 `src` の存在確認は起動時に行わない（ブラウザの読み込み成否に委ねる）。
- wasm メモリ上限 16 MiB、初期 1 MiB。`UI.get` の戻り値は 32 KiB まで（超過はエラー）。
- ブラウザ検証は Linux 上の Chromium headless（Playwright）のみ。Safari / Firefox / モバイル実機は未検証。
- Wren ランタイムエラーの行番号は Wren が報告する失敗行（プリレードのラッパーを除くトップスタックフレーム）に基づく。

## 11. テストと検証結果

- 単体テスト: Node 22 の `node --test tests/*.test.mjs`、**194 件すべてパス**（新規 `platform.test.mjs` 15 件、`dom.test.mjs` 15 件、`squircle.test.mjs` 14 件を含む）。
  - `parser.test.mjs` — 正常解析、終了タグ不一致、未閉鎖、属性構文、エンティティ、コメント、構造エラー
  - `validator.test.mjs` — 未定義コンポーネント/属性、属性値、id 重複、ルート/子規則
  - `state.test.mjs` — 定義/取得/更新、通知の抑制、購読解除、未定義・型不一致エラー
  - `events.test.mjs` — 登録/取得/重複防止/解除/クリア
  - `wren-engine.test.mjs` — 公式 Wren 0.4.0 wasm の読み込み、解釈、メソッド確認、呼び出し、UI API 転送、コンパイル/実行エラー、引数型エラー
  - `runtime.test.mjs` — counter / showcase / エラー例アプリの起動、部分更新、入力同期、show/hide、alert、log、画面遷移と状態保持、遷移失敗時の旧画面維持、未定義ハンドラ・構文エラー・実行時エラーの表示、manifest/ファイル欠落、Renderer 例外
  - `components.test.mjs` — 全新コンポーネントの検証・不正属性/子規則、型付き初期状態、文字列入力/textarea、checkbox/switch（真偽値）、radio-group/select、slider/progress（数値）、バッジ、未束縛要素の型検査、非値要素の拒否、show/hide、`on-change` ハンドラ検証、components Example の操作
  - `navigation.test.mjs` — navigation Example の埋め込み共有状態・イベント解除・履歴（main→details→settings→details→main）・再構築、`UI.back`/`UI.canBack` と空履歴エラー、遷移/戻り失敗時の旧画面・履歴維持、埋め込みの画面不明・ファイル欠落・ハンドラ欠落・id 重複・バインド型衝突・循環・深さ制限
  - `http.test.mjs` — `UI.back`/`UI.canBack`/`HTTP.get` の Wren 転送、1 引数コールバック、非同期成功（ローカル HTTP サーバー）、404/ネットワークエラーの `onError`、`onError` なしの `HTTP_ERROR` 報告、コールバック内エラーと `UI.navigate`、ハンドラ/スキーム検証、相対 URL 解決、`dispose` 後の無視、http-time Example の本番形式（整形 JSON）・ローカル形式パース
  - `expressive.test.mjs` — 新コンポーネント 11 種の検証（親子規則・必須属性・`to`/`toggle`/`panel`/`primary`/`back`/`variant`/`open` の値検証 18 ケース）、`theme` の manifest 検証、初期状態（アコーディオン折りたたみ・サイドバー閉・タブ先頭）、`toggle` による bound state の開閉と `on-change`、アコーディオン開閉と `UI.set` の真偽値、`list-item`/`button` の `to` 遷移と `UI.back`、タブの値更新、存在しない toggle 先・遷移先のエラー報告、expressive / brand-theme Example の起動と操作
  - `theme.test.mjs` — ブランドカラーのパース（`#RGB`/`#RRGGBB`）、トーン導出（コンテナ・背景・グレー）、別 primary での配色差とコントラスト、CSS 変数の網羅、`mix` の境界
  - `squircle.test.mjs`（14 件） — 数式の定数一致、`r` / `lx` / `ly` / `d1` / `d2` の計算とクランプ、公開制御点表との一致（左上コーナーの 3 本と単調性）、時計回りの 4 辺＋12 本の 3 次ベジェと `Z`、全座標の矩形内収容、x / y 対称、`r = 短辺/2` での円弧近似、角ごとの半径（上端のみ・1 コーナーのみ 4px）、ピル、退化入力（`w=0` / `h=0` / `NaN` / `r=0`）、出力精度
  - `kit.test.mjs`（24 件） — 同梱アイコン名の検査と未知名エラー、`radius` 属性の拒否、`button size` トークン、`transition` 属性・manifest の検証、`bottom-nav` の重複/親子規則、`chat-bubble side`、`caret` の列挙値、並び替えの行キー、`bottom-sheet` の真偽値強制・`on-change`、並び替えリストの `bind`/`on-change`、ボトムナビ選択、`UI.toast`（ラベル生成・実行・未知ハンドラ）、`UI.alert`、`Storage`（正規化・名前空間分離・壊れた値・容量超過・Wren からの永続化と再起動後の復元・構造化エラー）
  - `i18n.test.mjs`（10 件） — manifest の `defaultLocale`/`locales`、`@string/key` 展開、`detectLocale`、`I18nCatalog` のフォールバック・未知ロケール、リソース検証、実行時の自動選択と Wren `I18n` API、セレクト連動、エラーコード、kit の英語/日本語とライブ切替
  - `transitions.test.mjs`（3 件） — 前進時の遷移モードとスクロール位置の履歴記録、戻り時のモード（fullscreen/instant）再現とスクロール復元、失敗した戻りでの履歴維持
  - `motion.test.mjs`（10 件） — 画面遷移のイージング（開く・閉じる・smooth / fullscreen の全レイヤーが `cubic-bezier(0.65, 0.29, 0.01, 1)`）、`radiusCap()`（長辺 / 2 の上限・未知値・負値）、キャップ済み角丸のモーフィング幾何、光学カーソルの点滅停止と 700ms 後の再開（`createCaretBlinker()`・フェイクタイマー）、プルダウンのスタイル契約（外枠 padding 0 / 項目角丸 0 / 選択行に背景なし・チェックのみ）、`.mb-caret-typing` の `animation: none`
  - `platform.test.mjs`（15 件） — `sanitizeFilename`（パス・予約文字・制御文字・Windows 予約名・長さ上限）、`defaultMimeType`、URL スキーム検証と相対 URL 解決、JSON 正規化、ヘッドレス実装、Clipboard の成功／失敗コールバック、Download のサニタイズ・MIME・相対 URL・`javascript:` 拒否、Device の battery / network / info / onNetworkChange と `dispose` 解除、Location の各 getter と assign / replace / open（遷移フック・相対 URL 解決・`newTab`）、`Notify` の permission / requestPermission / show 成功・失敗、0/1 引数コールバックと未定義コールバック
  - `dom.test.mjs`（15 件） — `DOM.create` / `createFromXml`（未知タグ・必須属性・rootOnly・id 不可要素・重複 id・`radius` 拒否、detached の orphan 許容と nested orphan 拒否）、append / prepend / insertBefore の順序とハンドラ、親子規則・重複 id の拒否、値リストウィジェットの value 重複、replace（同一 id 再利用）・remove、clear / setContent（XML・テキスト・leaf・childrenOnly 制約）、事前検証（ハンドラ不在・bind 型衝突）、setAttr / getAttr / removeAttr（`variant` / `disabled` / `placeholder` / id 変更 / on-click 変更 / bind 張り替え / `radius`・必須属性拒否）、setText / getText（bind 同期）、DOM.on（click / input / 差し替え / 未定義コールバック）、サブツリー削除時のイベント・購読解除
- ブラウザ E2E（Chromium headless + Playwright、`tests/e2e/browser_check.py`、全項目パス）:
  - 全画面ウィンドウ: `.app-root > .mb-window` がビューポート全体（例: 960×720、x=0、y=0）を覆うこと
  - ランチャー: **Examples ▾** を開閉でき、各 Example へのリンクと現在ページのハイライトがあること
  - Counter: `+`/`-` で Wren の `increment`/`decrement` が呼ばれ表示が更新されること、DOM ノードが差し替わらない（部分更新）こと、入力欄→`UI.get`→`UI.set` で挨拶が変わること
  - Showcase: `UI.show`/`UI.hide`、`UI.alert` が独自モーダル（`role="alertdialog"`・アプリ名タイトル・本文）として表示され、OK ボタン / Enter / Escape で閉じられること、`window.alert` が一度も使われないこと、`UI.navigate` での画面切替、状態保持、`UI.log`
  - Components: components Example の 23 種のコンポーネントが描画されること、入力と blur による `on-change`、チップ/バッジ、チェックボックス、スイッチ、ラジオ、セレクト、スライダー（input/change）、進捗バー幅 25% と不確定スピナー、show/hide、グリッド 3 列、フレーム 2 子の重ね、スクロール可能、区切り線
  - Dialog: 独自ダイアログの表示、連続アラート 2 件のキュー（Enter → 次、Escape → 閉じる）
  - Navigation & embed: 埋め込みウィンドウ（`.mb-window` 2 個、タイトル `Embedded widget`）、共有状態の双方向同期（widget→main / main→widget）、履歴（main→details→settings→details→main）、各遷移後の再構築と状態保持、破棄済み旧埋め込みボタンのクリックでハンドラが呼ばれないこと
  - HTTP time: ローカル `/api/time?timeZone=Asia/Tokyo` と公開 API `clockoftheworld.com` から取得して表示。fetch を 450ms 遅延させ、**読み込み中に `progress` の横長不確定バーがカードの上に表示されること（`mb-progress-linear`・`mb-linear-loop`・左から右へのキーフレーム）と完了後に `hidden` で高さ 0 になること**を確認
  - エラー表示: 構文エラー、未定義ハンドラ、実行時エラー、manifest 欠落。`error_toast_state` で**アニメーション 0 件・`animationName: none`・左ボーダー 0px・エラー色 `rgb(179, 38, 30)`・白文字・20 文字＋`…` の概要**を確認し、詳細（`app/main.ui:3:40` 等）が `console_errors` に残ることを確認
  - Expressive: ブランドカラー `#449966`・補助グレー `#5F5F5F` の適用、新コンポーネント 16 種の描画、写真付きカード（画像幅＝カード幅・`object-fit: cover`・角丸 20px）、タブ（インジケータ移動・`aria-selected`・`panel` 自動開閉）、リスト（0px ギャップ・角丸 24px・行クリック）、アコーディオン（高さの途中値 < 開き切り）、コンテナ拡大遷移（ボタン起点 / リスト項目起点 / ヘッダー戻る逆再生を WAAPI キーフレームの始点・終点と途中のバウンディングで検証）、`<window primary>` の `#3A6DF0` 適用と戻り後の `#449966` 復帰、サイドバー（スライド・スクリム・Escape・`inert`/`aria-hidden`・状態ログ）、拡張 FAB（3 アクション・ステガー・実行後クローズ）、独自プルダウン（4 項目・アニメーション・キーボード/マウス/Escape）、**プルダウンが外枠 padding 0・項目角丸 0・メニュー幅＝項目幅・全幅の矩形ホバー・選択行は背景なしでチェックのみ**であること、**開閉とも `cubic-bezier(.65, .29, .01, 1)`**、**button / chip の角丸が 999px にならず長辺 / 2 以下**であること、独自チェックボックス（`mb-checkbox-on`・パス描画中の中間値・リップル）、ラジオ、スイッチ、show/hide の高さアニメーション
  - Brand theme: `theme.primary`（`#B24A00`）がボタン背景 `rgb(178, 74, 0)`・タブ・チェック・FAB に反映され、トーンが既定と異なること
  - Kit: ツールバー / ボタングループ / アイコン / ボトムナビ / ボトムシート / チャットバブル / 並び替えリストの描画、アイコンがローカル CSS の mask で描かれ CDN を参照しないこと、ボタンサイズの高さ階段（32/40/48/56/64px）・`aria-pressed`・`disabled`・アイコンオンリーボタンの `aria-label`、ボトムナビがウィンドウ下端に固定されること、チャットの左右寄せと時刻および**バブルの色（受信 = Primary Container / 送信 = Primary・影なし）**、数値カウンタの上下方向フェードとゴースト除去、ドラッグ／`Alt+↑↓` の並び替えと `bind`/`on-change`、ボトムシートのスライド・スクリム・Escape・外側タップ・`inert`・開閉イージング、トーストの拡大＋ブラー・アクション実行・自動消滅、`Storage` の保存→リロード復元とキー名前空間、**smooth アラートの移動＋長辺スケール＋クロップ・背後画面が縮小しないこと・内容の同時開始**、**ダイアログを OK / Enter / Escape / スクリムで閉じた後にトリガーの文字が `opacity 1` / `filter: none` で残ること**、fullscreen の `translateX(50%)`＋左半分クロップと旧画面の `translateX(-50%)` スライド、**戻りでの fullscreen / instant 維持**、**ヘッダー戻る／UI.back のスクロール位置復元**、`caret="smooth"` の追従と IME 中のフォールバック、**入力中は `animation: none` で点滅が止まり、1000ms 後に `mb-caret-blink` へ戻ること**
  - 遷移の詳細（E2E 追加分）: smooth の**背後のブラーなし（`backdrop: none`）・旧画面の `scale(1)→scale(0.94)`・新画面の `translate(dx,dy) scale(s)`（長辺比）＋ローカルクロップの幾何一致・内容アニメーションの delay 0 / 同一 startTime**、戻り時の**子縮小・背景復帰（0.94→1）・スクリム・内容ブラーの同一 duration/easing/startTime**、ヘッダー戻る／`UI.back()` の**スクロール位置復元**、fullscreen の旧画面 `translateX(-50%)`、**戻りでの fullscreen / instant モード維持**、smooth アラートの**移動＋拡大（scale < 0.8）・背後画面が縮小しないこと**、**Material 2 風プルダウンの角丸 20px / shadow / 外枠余白 0 / 項目 48px・角丸 0 / メニュー幅＝項目幅 / 全幅ホバー / 選択色なし・チェックのみ**、カード内スクロールの padding 保持と画面直下スクロールの二重余白解消、スネークスピナー（SVG・`stroke-dasharray`・`border 0px`）、チャットバブルとカードの影、tonal 多用（outlined 0）、**ja-JP ロケール自動選択と kit ライブ切替**
  - Platform & DOM（E2E 追加分）: 実ブラウザのクリップボード（`navigator.clipboard.readText()` で内容一致、ペーストで textarea に反映）、Download の `expect_download`（`../../evil:name?.txt` → `evil_name_.txt`、本文一致、相対 URL の `downloaded-sample.txt`）、Device の battery / network / info JSON、offline / connectionchange イベント、Location の getter と遷移フック（assign / replace / open（newTab true/false）、相対 URL を current URL 基準で解決、ページ遷移なし）、通知の permission → requestPermission（granted）→ show（`Notification shown`）、動的 DOM の create+append / prepend / insertBefore / replace / remove / clear / setContent / inspect（`data-mb-id` と順序、実際の DOM ノード）、追加ボタンの Material 3 ピル角丸キャップ（長辺 / 2 上限）、setAttr による再構築（`mb-button-elevated`・`disabled`/`aria-disabled`）と removeAttr、再構築後もクリックハンドラが動くこと、setText / getText と DOM ノード同一性、DOM.on の click / input
  - スクワークル（E2E 追加分）: カード・ボタン・チップ・バッジが `path("M …")` でクリップされ、先頭制御点が `1.528665 × min(半径, 半辺)` に一致し、全座標が実寸の矩形に収まること。ピルが 24px 相当・入力欄が 4px のままであること、影が `filter: drop-shadow()` になり `box-shadow` は none（チップの内側 1px リングは box-shadow のまま）であること、開いたメニュー・ダイアログ（インライン `path()` ＋ drop-shadow・角丸 24px）・チャットバブル（送信側と受信側で 4px のコーナーが逆）・DOM API で実行時に作ったボタンにも付くこと
  - Reduced motion: `reduced_motion='reduce'` のコンテキストでインジケータのアニメーションが 0 件、遷移中クラスが付かず、show/hide が即時に `hidden` になること
  - スクリーンショット: `docs/screenshots/`（`expressive.png`, `expressive-motion.png`, `expressive-controls.png`, `expressive-details.png`, `expressive-accordion.png`, `expressive-sidebar.png`, `expressive-fab.png`, `expressive-select.png`, `brand-theme.png`, `counter.png`, `showcase.png`, `showcase-dialog.png`, `showcase-settings.png`, `components.png`, `components-controls.png`, `dialog.png`, `navigation.png`, `navigation-details.png`, `http-time-local.png`, `http-time.png`, `platform-dom.png`, `platform-dom-dom.png`, `error-parse.png`, `error-handler.png`, `error-runtime.png`）
- スクリーンショット取得環境: Chromium headless はシステムライブラリ不足のため、Debian trixie の必要ライブラリをワークスペース側に展開して `LD_LIBRARY_PATH` で読み込ませた。リポジトリ本体の動作には関係しない。
- 公開時間 API の検証メモ: `timeapi.io` は断続的に 502（CORS ヘッダー無し）を返してブラウザで失敗することを確認、`worldtimeapi.org` / `worldclockapi.com` はこの環境から到達不可。`clockoftheworld.com` は Chromium から繰り返し取得成功できたため採用した。

## 12. Material 3 Expressive デザインシステム

### ブランドカラーからのトーン導出（`renderer/web/theme.js`）

- 入力は 1 色（既定 `#449966`）。`deriveTheme()` が Material 3 の考え方でトーンを作る:
  - `primaryContainer = mix(primary, white, 0.8)`（非常に薄い同色の面）、`onPrimaryContainer = mix(primary, black, 0.62)`
  - `background = mix(neutral #F6F6F6, primary, 0.05)` → 既定で `#EDF1EF`（指定の `#EEF2F0` 相当）、`surfaceDim = mix(white, primary, 0.045)` → `#F7FAF8`
  - 補助テキスト・アウトラインは無彩色（`#5F5F5F` / `#6E6E6E`）に固定し、ブランド色を文字に使わない
- すべて純粋関数（DOM 非依存）なので `tests/theme.test.mjs` で数値として検証できる。CSS 変数名への変換も同じモジュールが持つ。
- 適用範囲: `manifest.theme.primary` は `documentElement` / `.app-root` / `body`（＝ポータルのメニュー・ダイアログも含む）、`<window primary>` はそのウィンドウ要素だけに `style.setProperty` する。画面を戻れば app テーマに戻る（E2E で `#3A6DF0` → `#449966` の復帰を確認）。
- Primary の使い方: 塗りボタン・選択タブ・チェック済みコントロール・FAB・フォーカスリングだけ。補助操作は `variant="tonal|outlined|text"` と `chip` に逃がす。Example 全体では `tonal`（Primary Container の淡いミント、`#DAEBE0` 系）を中心に使い、`outlined` は使っていない。これは「気安く Primary を使わない」という要件を、コンポーネント側の既定値で守るための設計。

### 形・余白

- 角丸: カード 20px、リスト・アコーディオン・ツールバー・トースト 16px、**メニュー 20px（項目は角丸 0 の全幅行）**、ダイアログ・ボトムシート 24px、FAB 本体 16px、ボタン・チップ・バッジ・下部ナビのインジケータはピル（**計算値は長辺 / 2 を上限**）。入力欄とプルダウンは **Material 2 風**の塗り（`surface-container-high`）＋下端 1px の線、角丸は上端のみ 4px。フォーカス時は下線が Primary の 2px 相当になる（`box-shadow: inset 0 -1px 0`）。これらの角丸は丸い 1/4 円ではなく、**`renderer/web/squircle.js` の連続カーブ（スクワークル）**で描く（第 20 節）。
- 枠線は最小限: カード・リスト・アコーディオン・メニュー・ツールバー・埋め込みウィンドウは外枠を持たず、サーフェス色の差・影・余白で整理する。リストとアコーディオンの行間、入力欄の下線だけをヘアラインとして残す。
- 影は 4 段階（1〜4）にカード専用の薄い `--mb-drop-card`（広い 10px ブラーの α 0.04 ＋ 0.025）を加える。主役の面（ダイアログ・シート・トースト・FAB・メニュー）だけが強い影を持ち、グラデーションやガラス表現は使わない。チャットバブルは影を持たない。スクワークルのクリップで外側の box-shadow が消えるため、この 4 段階は `--mb-drop-1` 〜 `--mb-drop-4` として `filter: drop-shadow()` でも同じ値を持っている（第 20 節）。
- チャットバブル: 受信（`received`）は Primary Container ＋ on-primary-container、送信（`sent`）は Primary ＋ on-primary（白）。作者名・時刻もその色に追従する。
- スネークスピナー: 円形の不確定 `<progress>` は SVG の 2 円（track / arc）で描き、arc は `stroke-dasharray` と `stroke-dashoffset` を伸縮（`mb-spinner-snake`）しつつ全体が回転する。素材の「単純な等速回転」は廃止。横長は `variant="linear"` の左右ループバー（`mb-linear-loop`）。
- タブは**ホバーで背景を変えない**（アクティブ時のみ Primary の文字色）。押下の手応えは色・スケール・バネで出し、**リップルは全廃**した。
- 角丸・色・影を UI ファイルから指定する属性は用意しない。`<button radius="...">` は `UI_UNKNOWN_ATTRIBUTE` で拒否し、各 OS のネイティブ感覚に揃える。
- コンテンツは `max-width: 880px` で読みやすい行長にし、アプリバーも同じ幅に揃える（中央寄せの乱用ではなく、エディトリアルな 1 カラム）。
- テキスト階層は `size` 属性（30/22/18/15px を例で使用）＋補助グレーで作る。

## 13. モーション設計

すべて `renderer/web/motion.js` に集約。`prefers-reduced-motion: reduce` の判定は `animate()` の中で行い、呼び出し側は「アニメーションが返るか」だけを見る。

### 画面遷移モード（`smooth` / `fullscreen` / `instant`）

遷移モードは `manifest.transition` → `<window transition>` → 起点要素の `transition` の順で上書きでき、起点要素が最優先。`Runtime.navigate()` は前進時の実効モード（`renderer.pendingTransition()` → 遷移先の既定）をそのまま履歴エントリに記録し、`_swapScreen()` を通じて `Renderer.prepareSwap(direction, mode)` と `mount(..., { transition: mode })` に明示的に渡す。これにより **`back()` でも前進時と同じモード**（`fullscreen` / `instant` / `smooth`）で戻れる。

- **旧画面と新画面の同時表示**: `instant` 以外では、`prepareSwap()` が旧画面の DOM リスナー・イベント・状態購読を外し（`_teardownTree({ keepRoot: true })`）、旧画面の要素を `_outgoing` として保持する。ランタイムは `destroy()` を呼ばずに新画面をマウントし、アニメーション完了後に旧画面とスクリムを破棄する。これにより「片方が消えてから新しい方を描く」のではなく、本当に両方が描画される。
- **smooth（開く）**: 押下要素の矩形から `scale = max(w,h) / max(vw,vh)`（長辺比の等倍率スケール、アスペクト比維持）、中心合わせの `translate(dx,dy)`、および**新しい画面のローカル座標系**での `clip-path: inset(...)` を計算する（`smoothGeometry()`）。変換後の可視領域が押下矩形にピッタリ重なるよう、ローカルクロップは `(vw/2 - w/(2s), vh/2 - h/(2s))` で求める。キーフレームは `{ transform: translate(dx,dy) scale(s); clipPath: inset(local) }` → `{ transform: translate(0,0) scale(1); clipPath: inset(0) }` の 1 本で、位置・スケール・クロップを同時に補間する。背後の旧画面は `scale(1) → scale(0.94)` に縮小し、スクリム（`backdrop-filter: none`、暗いベールのみ）が暗転させる。**背後のブラーは廃止**。新画面の `.mb-window-content` は同じ duration・**delay 0**・`fill: both` で `opacity 0 + blur(4px)` からフェードインし、変形と同一 `startTime` で始まる（70ms 遅れのチラつきを解消）。
- **smooth（戻る）**: 入ってきた画面（子）を上に残したまま、逆のキーフレーム（全画面 → `translate(dx,dy) scale(s)` ＋ローカルクロップ）を `EASING.transition` で再生する。背後の親画面は `scale(0.94) → scale(1)`、スクリムは `opacity 1 → 0`、子の内容は `opacity 1 + blur(0) → 0 + blur(4px)` をすべて**同じ duration / easing / 開始時刻**で動かす。旧画面がペアの親を背面に置く。
- **fullscreen**: 新画面を `translateX(50%)`（幅 100% なので中心が画面右端）＋`clip-path: inset(0 0 0 50%)`（左半分をクロップ）から、`translateX(0)` ＋`inset(0)` へ。**旧画面は `translateX(0%) → translateX(-50%)`（50vw 左へスライド）＋ `brightness(1) → brightness(0.72)`** で暗転する。戻りは逆再生（子が右 50% へ抜け、親が `translateX(-50%) + brightness(0.72)` から `translateX(0%) + brightness(1)` へ同じ duration / easing / startTime で戻る）。
- **instant**: `prepareSwap()` が `false` を返して旧画面を破棄し、アニメーションなしでマウントする（戻りも同じ）。
- **スクロール位置の復元**: `navigate()` で離れる直前に `renderer.captureScroll()` が `.mb-window-content` と全 `.mb-scroll` の `scrollTop` を採取し、履歴エントリに保存。戻り先マウント直後に `restoreScroll()` が `behavior: 'instant'` で書き戻す（CSS の `scroll-behavior: smooth` によるフラッシュを避けるため）。
- **`fill: both` の後始末**: 遷移アニメーションはすべて終了時に `cancel()` する。完了済みアニメーションが `fill: both` のまま残ると、次の戻り遷移が古いアニメーションを誤検出するため。
- 起点スタック `_originStack` は「開く」たびに積み、「戻る」で 1 つ pop する。画面遷移を伴わないクリック（アラート・トースト）では `_pendingOrigin` をその場で読み、`dispatch()` の最後に `clearOrigin()` で捨てる。

### アラートの演出

- **smooth**: ダイアログの自然サイズ（`offsetWidth/Height`）から `scale = 長辺(トリガー) / 長辺(ダイアログ)` を求め、トリガー中心への `translate(dx,dy)` とローカルクロップを計算（`_dialogGeometry()`、クロップの角丸も `radiusCap()` で長辺 / 2 にクランプ）。`{ transform, clipPath, opacity }` を 420ms で補間し、**位置移動と拡大がはっきり見える**ようにした。タイトル・本文・操作は delay 0・同じ duration のブラー＋フェード。**背後の画面は一切縮小しない**（暗転のバックドロップのみ、`backdrop-filter: none`）。**起点ボタンの `.mb-label` はブラーしながら透明になる**（閉じると元に戻る）。閉じると押した要素へ向かって縮小して戻る。起点が無い場合（タイマー等）は下からのスライドインにフォールバックする。
- **トリガー文字が消えたままになるバグ（原因と対策）**: エントランスの `.mb-label` アニメーションは `fill: 'both'` で `opacity: .1` ＋ `blur(5px)` を保持する。旧実装は閉じる時に `fill: none` の逆フェードを重ねていただけだったため、その逆フェードが終わると**まだ生きているエントランスの forwards fill が再び勝ち**、ボタンの文字が透明・ぼけたまま残った。対策として `_restoreTriggerLabel()` がエントランスの Animation を参照保持し、閉じる時に「現在値 → `opacity 1` / `filter: none`」の復帰アニメーションを先に作ってからエントランスを `cancel()` する。OK / Enter / Escape / スクリムタップ / 連続アラート / teardown のどの経路でも同じ処理を通る。
- **fullscreen**: 従来の「下からの小さなスライドイン」（`translateY(28px)` + `scale(0.98)` → なし）。
- **instant**: アニメーションなし。
- 外側（バックドロップ）のクリックでも閉じる。OK / Enter / Escape は従来どおり。
- 閉じるアニメーションは `EASING.close = cubic-bezier(1, 0, .52, .94)`。ボトムシート・サイドバー・プルダウン・アコーディオン・show/hide の閉じ側も同じイージングに統一した（開く側は emphasized）。

### 画面遷移のイージングと角丸の上限

- **画面遷移は開くも閉じるも `EASING.transition = cubic-bezier(.65, .29, .01, 1)`** に統一した。`smooth` / `fullscreen` の画面本体・内容のブラー／フェード・背後の縮小と復帰・スクリムはすべて同じタイミングオブジェクトを共有する。アラートの拡大は画面遷移ではないため従来どおり（開く: emphasized、閉じる: close）。
- ピルの角丸は CSS では `999px` のままだと**計算値**が過大になり、コンテナ拡大の補間が「角が最初だけ丸すぎて途中で戻る」不自然な動きになる。そこで `radiusCap(radius, rect) = min(radius, 長辺 / 2)` を導入し、(1) マウント時に `.mb-button` / `.mb-chip` / `.mb-tab` / `.mb-fab` / `.mb-fab-action` / `.mb-window-back` / `.mb-dialog-button` / `.mb-toast` のインライン角丸を長辺 / 2 に丸め（見た目は変わらない）、(2) `captureOrigin()` と `_dialogGeometry()` / `enterScreen()` / `leaveScreen()` の起点角丸も同じ関数でクランプする。`radius` 属性を UI ファイルから指定できない制約は従来どおり。

### テキストの方向付きフェード

- `text` の旧値と新値がどちらも数値（`^-?\d+(\.\d+)?$`）のとき、増加なら「下から上」、減少なら「上から下」にスライド＋フェードする。数値でなければ短いクロスフェード。
- 旧文字は**ホスト要素の中ではなく、隣に `position: fixed` で重ねたゴースト要素**（`.mb-text-ghost`、`aria-hidden`、`data-mb-text-anim="up|down"`）に出す。ホストの `textContent` は常に新値だけなので、テストや読み上げが二重文字列を見ることがない。位置は `getBoundingClientRect()` で合わせ、アニメーション完了後に削除する。

### トースト / スナックバー

- `UI.toast(message[, action])`。`action` は `App` の 0 引数メソッド名で、ラベルは自動生成（`markRead` → "Mark read"、`undo` → "Undo"）。存在しないメソッドは `UI_EVENT_HANDLER_NOT_FOUND` として、呼び出し元の要素・行付きで報告される。
- `scale(0.9)` ＋ `blur(8px)` ＋ フェードイン、閉じは `scale(0.94)` ＋ `blur(6px)` ＋ `EASING.close`。3.6 秒で自動消滅し、新しいトーストが来たら古いものは即座に消える。`role="status"` / `aria-live="polite"`。
- ボトムナビがある画面では、ナビの高さぶん持ち上げて表示する（`_positionToastHost()`）。

### チェックボックスの二重アニメーション（原因と対策）

- 症状: チェックを入れるとチェックマークが 2 回描かれたように見え、`getAnimations()` も 2 件観測された。
- 原因: 同じ `stroke-dashoffset` を **CSS transition（`.mb-checkbox-mark path`）と WAAPI（`drawCheck()`）の両方**が動かしていた。クラス付与で CSS 側が 0 へ向かい、WAAPI が 24 → 0 を別途補間するため、開始位置とタイミングがずれて二重に描画される。
- 対策: パスの `transition` を `none` にし、アニメーション中の書き込みを `drawCheck()` だけに限定。完了時にインラインで 0 を書き戻し、CSS 側は静止状態（`stroke-dashoffset: 24` / `.mb-checkbox-on` で 0）だけを持つ。E2E で「パスのアニメーションが 1 件」「`transition: none`」を検証している。
- スイッチも同様の理由で、ノブの移動を CSS transition、押下のバネを WAAPI に分けていたのをやめ、移動とサイズ変化を CSS transition だけに統一した（WAAPI の `transform` が CSS の `translateX` を上書きして瞬間移動していた）。

### 並び替えリスト

- `sortable="true"` の `list` は、各行の `value`（無ければラベルのテキスト）をキーにする。並び替え後は `Runtime.handleChange(list, "a,b,c")` → `bind` の文字列更新＋`on-change`。外部から `UI.set` で順序を書き戻すと `_applyListOrder()` が DOM を並べ直す。
- ポインター: `pointerdown` から 6px 動いたらドラッグ開始。ポインター位置と行の中点を比較して `insertBefore` する（DOM を実際に動かすので、ドロップ位置がそのまま見た目になる）。ドラッグ中はテキスト選択を解除し、直後の click を 1 回だけ抑制する（行が `to` を持つ場合の誤遷移防止）。
- キーボード: 行にフォーカスして `Alt+↑↓`。フォーカスは移動後も維持する。
- 並び替え中は `getSelection().removeAllRanges()` で選択を解除（ドラッグで本文が青くならないように）。

## 14. 追加コンポーネントの設計判断

- **`list` / `list-item`**: M3 の「connected list」を 1 コンポーネントで表現する。行間 0・行間罫線・グループ角丸 16px はコンポーネント側が持ち、`on-click` / `to` / `toggle` を書くだけで行全体が操作対象（`role=button`・Enter/Space）。子要素は右端の trailing に寄せるので、`badge` や `text` を並べるだけで副次情報を出せる。`list-item` 単体を遷移起点にするため、コンテナ拡大遷移は「リスト全体ではなく押された行の矩形」を使う。
- **`accordion` / `accordion-item`**: 見出しは `title` 属性（本文は子要素）。開閉状態を真偽値の値として持つので、`bind` で状態と同期でき、`UI.show`/`UI.hide` でも操作できる。`toggle="id"` の対象にもなる。
- **`select`**: ネイティブ `<select>` は見た目を M3 にできず、`option` のスタイルも効かないため、`role=combobox` + `role=listbox` の独自メニューに置き換えた。メニューは `body` へポータルし `position: fixed` で配置するので、スクロールコンテナ内でも切れない。外枠は角丸 20px・elevation を持ち、**padding は 0**。項目は角丸 0・左右 20px パディングでメニュー幅いっぱいに広がり、ホバー／キーボードフォーカスは全幅の矩形ハイライトになる（Material 2 のプルダウンの見え方）。選択状態は**右端のチェックアイコンだけで示し、行の背景色は変えない**。開いた直後はアクティブ行を塗らず、ポインタ／キー操作で初めて塗る（選択中の行が背景で強調されているように見えないようにするため）。キーボードは ↑↓ / Home / End / Enter / Space / Escape / Tab、`aria-activedescendant` を更新する。値のバインディングと `on-change` は従来どおり。
- **`sidebar`**: `window` 直下に置くと `window` 全体に重なるオーバーレイとして描画される（コンテンツの flow を崩さない）。開閉は `UI.show`/`UI.hide`、`bind`（真偽値）、`toggle="id"` のどれでも同じ状態に収束する。閉じている間は `inert` でフォーカス不能。
- **`fab`**: `<window>` 直下に置くと右下固定のレイヤーに入る。`fab-action` を持つと拡張 FAB。アクションは通常のボタンと同じイベント・遷移処理を通るため、`to="details"` もコンテナ拡大遷移の起点になる。
- **`tabs`**: インジケータはタブ要素の `offsetLeft` / `offsetWidth` から計算するので、ラベルの長さが変わっても追従する。`panel="id"` を書くと選択タブのパネルだけを開き、他を折りたたむ（マウント時は無アニメーションで即時、切替時は高さアニメーション）。パネルの開閉を Renderer が所有することで、画面を再マウントしても「選択タブ以外は閉じている」状態が保たれる。
- **写真付きカード**: `card` の直下に `image` があれば、画像を端まで広げ（`width: 100%`, `height: 220px`, `object-fit: cover`）、残りを `.mb-card-body` にまとめる。専用コンポーネントを増やさず、既存 `card` の構成で M3 の「media card」を表現する。
- **`button variant`**: Primary の乱用を避けるため、filled / tonal / outlined / text の 4 種を追加した。既定は filled（主役）。補助操作は tonal / outlined を使う。
- **真偽値を持つウィジェット**: `accordion-item` / `sidebar` を `COLLAPSIBLE` として扱い、Runtime 側で `value`（真偽値）と `visible` を同期させる。`UI.set`/`UI.get`/`UI.show`/`UI.hide`/`bind` のすべてが同じ状態を見る。


## 15. 大型拡張の設計判断（アイコン・シート・ナビ・チャット・保存）

### アイコン（0f8 symbols の同梱）

- 調査結果: `search3958.github.io/0f8/symbols/` は `frameworks/icons/icons.css` を読み込み、`<span class="icon icon-add">` で使う仕様。実体は **10×10 viewBox の SVG を data URI 化した `--icon-<name>` 変数 ＋ `mask-image`** で、`background-color: currentColor` により文字色に追従する。100 種。
- 同梱方法: `tools/sync-icons.mjs` が元 CSS から `--icon-*` 宣言を抽出し、`core/icons.js`（名前リスト、validator 用）と `web/icons.css`（アートワーク）を生成する。クラス名だけ `.icon-*` → `.mb-icon-*` に書き換え、共有フックは **`.mb-symbol`** にした。
  - `.mb-icon` を共有フックにしなかった理由: Renderer 自身が戻る矢印・シェブロン・チェックにインライン SVG を使い、それらも `class="mb-icon"` を付けている。共有フックを `.mb-icon` にすると `background-color: currentColor` が SVG に当たり、**アイコンが黒い四角になる**（実機で発生し、E2E のスクリーンショットで発見した）。
- 検証: アイコン名は `ICON_NAMES` に対して検証するので、綴り間違いは `UI_INVALID_ATTRIBUTE_VALUE` になる（空の箱を黙って出さない）。
- 用途: `<icon name="..."/>`、`button` / `chip` / `list-item` / `fab` / `fab-action` の `icon`・`icon-end`、`tab`、`bottom-nav-item`、ツールバー内の子要素。アイコンだけのボタンは `aria-label` にアイコン名を入れる。

### ボトムシート

- `sidebar` と同じ「window 直下ならオーバーレイ」方式。`COLLAPSIBLE` に追加し、`open` / `bind`（真偽値）/ `UI.show` / `UI.hide` / `toggle` のどれでも同じ状態に収束する。
- 開閉は CSS transition（開く: emphasized、閉じる: `EASING.close`）。`data-open` を唯一の真実にし、`inert` と `aria-hidden` を同期。スクリムのクリックと Escape は `onChange(false)` を経由するので、bound state と Wren のハンドラが必ず一致する。
- `Runtime._coerceControlValue` に `bottom-sheet` を追加した（Renderer は真偽値を渡すが、文字列 `"false"` に変換されると型エラーになるため）。

### ボトムナビゲーション

- `<window>` 直下の `bottom-nav` は `mb-window-nav` レイヤーへ移し、`flex` の兄弟としてコンテンツの下に固定する（コンテンツのスクロール領域を侵さない）。インジケータはアイコン背後のピルで、選択項目だけフェード＋スケールで現れる。
- 選択値は文字列で `bind` に反映し、`on-change` を呼ぶ。`to` を持つ項目は選択と同時に画面遷移する。`to` もハンドラも無い項目は「選択だけ」にして、未登録イベントのエラーを出さない（タブ的な使い方）。
- トーストはナビの高さぶん持ち上げて重ならないようにする。

### ツールバー・ボタングループ・チャット

- `toolbar` は M3 Expressive の「leading icon ＋ title ＋ trailing actions」を 1 行のコンテナで表現する。子は自由（`icon` / `button` / `text`）。ボタンは `variant="text"`・`size="s"` を推奨。
- `button` の `size` は `xs/s/m/l/xl` のトークンで、高さ 32/40/48/56/64px に対応。`variant` は `filled/tonal/outlined/text/elevated`。`selected` は `aria-pressed` ＋ tonal 相当の塗り、`disabled` は 38% 不透明。**radius 属性は作らない**（角丸はデザインシステムの所有）。
- `button-group` は単なる flex 行。サイズ・種類・選択状態の混在を許すのが目的で、M3 の split button のような結合形状は持たない。
- `chat-bubble` は `side`（sent / received）で左右の寄せと角の処理を変える。本文は `.mb-label` に入るので `bind` で `UI.set` すると方向付きフェードで更新される。`time` / `author` は補助テキスト、子要素は添付（画像は角丸 10px）。

### 永続保存（`Storage`）

- Wren 側は `Storage.set(key, value)` / `get` / `remove` / `clear` の 4 つ。`set` は `UI.set` と同じ型（文字列・数値・真偽値）を受け、`{kind, value}` の JSON として保存する。`get` は Wren に文字列で返す（真偽値は `"true"`/`"false"`）。
- キーは `mosaicboard:<namespace>:<key>`。namespace は manifest の `name` から作るスラッグ（`Kit` → `kit`）。`clear()` は接頭辞で絞るので他アプリのデータを消さない。E2E でキーが `mosaicboard:kit:note` だけであること、リロード後に復元されることを確認。
- バックエンドは差し替え可能（`StorageStore({ backend, namespace })`）。ブラウザでは `localStorage`、Node ではメモリ。`localStorage` が例外を投げる環境（プライベートモード等）でもメモリに落ちて動作を続ける。容量超過などは `UI_API_ERROR` として行・要素付きで報告する。
- ブリッジは `mb_host_ui` の op 9〜13（toast / storage set / get / remove / clear）を追加し、`wren/bridge.c` を再ビルドして wasm を差し替えた（既存 op 0〜8 は不変）。

## 16. 光学カーソル（`caret="smooth"`）の安定性判断

要件は「Word のようにカーソルと選択が滑らかに動くこと。ただし日本語 IME・選択・スクロール・アクセシビリティを壊さず安定して動く場合のみ有効化し、限界は正直に書くこと」。

- 調査: ブラウザはキャレットを自前で描画し、CSS で位置を補間する方法はない。実現するには (a) ネイティブキャレットを `caret-color: transparent` で隠し、(b) 同じ書式のミラー要素に「カーソルまでの文字列＋ゼロ幅マーカー」を入れて座標を測り、(c) その座標へ CSS transition で動く代理キャレットを重ねる、という方法しかない。
- 選択範囲のハイライトはブラウザが描くため、**滑らかに動かすことはできない**（代理で描くと日本語の行折り返し・双方向テキスト・絵文字でずれる）。そこで「選択中は代理キャレットを隠し、ネイティブのハイライトに任せる」方式にした。
- IME は特に危険: 変換候補ウィンドウは**ネイティブキャレットの位置**に紐づくため、隠したままだと候補が画面外や別位置に出る環境がある。そこで `compositionstart` で代理キャレットを隠し `caret-color` を戻し、`compositionend` で再開する。E2E で compositionstart 中はネイティブ（`caret-color` が Primary）に戻り、終了後に代理に戻ることを確認した。
- 点滅: 代理キャレットは CSS の `mb-caret-blink`（1.1s steps）で点滅するが、**入力中やカーソル移動直後に点滅すると目障り**なので、`input` / `keyup` / `click` / `selectionchange` のたびに `.mb-caret-typing`（`animation: none` ＋ Primary の塗り）を付け、最後の操作から 700ms で外して点滅を先頭から再開する（`createCaretBlinker()`、Word と同じ振る舞い）。
- その他の限界: Web フォントの読み込みや祖先の `transform` / ズームでミラー計測が一時的にずれる、`scrollLeft`/`scrollTop` の補正は行うがスクロールバーの幅は考慮しない、`input type=text` と `textarea` のみ対応（数値・日付型は未対応）。
- 判断: **既定はネイティブキャレット**。`caret="smooth"` を書いた入力欄だけが代理キャレットになる（オプトイン）。この機能は「動くが限界のある演出」であり、安定性を優先して既定にはしない。安定して動くのは Chromium の通常の日本語入力（変換中はネイティブに戻る）までで、Safari / Firefox / モバイル実機は未検証。

## 17. 多言語対応（i18n）の設計判断

- **方針**: Android の文字列リソース（`res/values/strings.xml` と `@string/name`）に倣い、`manifest.json` の `defaultLocale` / `locales` とフラットな JSON（key → string）で言語を宣言する。UI ファイルには翻訳文を直接書かず `@string/key` を書く。Wren からは `I18n.locale` / `I18n.setLocale(locale)` / `I18n.t(key)` / `I18n.has(key)` を使う。
- **モジュール**: `core/i18n.js` に純粋関数と `I18nCatalog` を分離した（`normalizeLocale` / `isLocaleTag` / `detectLocale` / `hasStringRefs` / `resolveStringRefs` / `validateLocaleResource`）。Runtime はファイルの読み込み・選択・ツリーへの展開・Renderer への反映だけを担う。
- **自動選択**: 起動時に `navigator.languages`（Node テストでは `preferredLanguages`）を順に照合し、完全一致 → 基本言語一致（`ja-JP` → `ja`） → `defaultLocale` → 先頭のロケールの順で決める。ブラウザの言語を尊重し、未対応言語では既定に落ちる。
- **展開のタイミング**: `_localizeTree(root)` が読み込み直後のツリーを 1 回走査し、`@string/key` を含む文字列属性とテキスト子の**原文**を `node._i18nOrigin` に保存して、現在ロケールの翻訳値を `attrs` / text child に書き込む。`bind` を持つ要素は状態の値が優先されるので、Wren 側で `I18n.t(key)` を使って `UI.set` する。`_installTree` は展開後の値から初期状態を作る。
- **ライブ切替**: `I18n.setLocale(locale)`（Wren の foreign static → `mb_host_ui` op 15）はカタログを切り替え、`_relocalizeTree(this.tree)` で `_i18nOrigin` から再翻訳する。未束縛のテキスト系ノードは `node.value` を更新し、Renderer の `updateLocale(node)` が `window` のタイトル、`toolbar`、`input`/`textarea` の placeholder、`select` の選択肢ラベル（メニューが開いていれば項目も）、`tabs` / `bottom-nav` / `radio-group` / `accordion-item` / `bottom-sheet` の見出し、`chat-bubble` の作者・時刻、`fab` / `checkbox` / `switch` / `button` / `list-item` のラベルをその場で更新する。**画面の再構築やリロードは行わない**。
- **Wren ブリッジ**: `wren/bridge.c` に `I18n` の foreign static（`locale_()` / `setLocale_(_)` / `t_(_)` / `has_(_)`）を追加し、`mb_host_ui` の op 14〜17 に割り当てた。`wren/dist/mosaicboard-wren.wasm` は wasi-sdk 35 で再ビルド済み（既存の op 0〜13 は不変）。
- **エラー**: リソース欠落は `LOCALE_NOT_FOUND`、JSON 不正・非オブジェクト・非文字列値は `LOCALE_INVALID`、未対応ロケールへの `setLocale` は `UI_API_ERROR`（`I18n.setLocale: unknown locale 'fr' (available: en, ja)`）。未知のキーは既定ロケールにフォールバックし、それでも無ければ `@string/key`（`I18n.t` はキー名）をそのまま返す。
- **デモ**: `examples/kit` に `locales/en.json` / `locales/ja.json` と「言語 / Language」カード（`<select id="language">` → `languageChanged()` → `I18n.setLocale`）を置いた。E2E は `locale='ja-JP'` のコンテキストで自動選択・画面遷移後の維持・プルダウンでの英語⇔日本語ライブ切替（リロードなし）を確認する。
- **限界**: フラットな key→string のみで、複数形（plurals）・プレースホルダ補間・RTL・日付/数値フォーマット・翻訳のフォールバックチェーン（`ja-JP` → `ja` の先の地域差）は未実装。`@string/key` は文字列属性とテキストのみで、`icon` 名や `value` など列挙値・識別子は翻訳しない。

## 18. Web プラットフォーム API（Clipboard / Download / Device / Location / Notify）

### ブリッジと op コード

- Wren 側の foreign static メソッドは 1 つの host import `mb_host_web(op, a..e, out, outCap)` に集約した。既存の `mb_host_ui` は 3 文字列引数だが、新 API には 5 引数（`Notify.show(title, body, icon, onDone, onError)`）や数値を含む値があるため、6 文字列（`a`〜`e` は省略可能を `NULL`/`""` で表現）を渡せる別 import を追加している。
- C 側の `web_arg()` / `web_collect()` / `web_simple()` が「必須文字列」「文字列または null」の型検査を行い、違反は `wrenAbortFiber` で Wren ランタイムエラーにする。値の検証（空 URL・禁止スキーム・空タイトルなど）は `core/runtime.js` の `_handlePlatform` が行う。
- op コードは `core/platform.js` の `WEB_OPS`、`wren/bridge.c`、`core/wren-engine.js` の 3 か所で一致させる（0..17 = プラットフォーム、20..37 = DOM）。未知の op は `UI_API_ERROR`。
- Wren のクラス名は `Clipboard` / `Download` / `Device` / `Location` / `Notify` / `DOM`。通知は Wren コアや既存プリレードと衝突しないよう `Notify` とした（`WebNotification` 等の別名は設けていない）。
- コールバックは `App` クラスのメソッド名で指定する。未定義は呼び出し時点で `UI_EVENT_HANDLER_NOT_FOUND`（`Http.get` と同じ方針）。非同期完了時は 1 引数メソッド `name(_)` があれば文字列ペイロード付きで、無ければ 0 引数メソッド `name()` を呼ぶ。引数検査は Wren 実行中の再入に安全な `mb_wren_has_app_method` を使う。

### 各 API の判断

- **Clipboard**: `navigator.clipboard.writeText/readText` を優先し、`writeText` が権限拒否・非 HTTPS で失敗したときは非表示 textarea + `document.execCommand('copy')` にフォールバックする。それでも失敗した場合は `onError(reason)` または `UI_API_ERROR`（`Clipboard.writeText failed: ...`）。`readText` には確実なレガシー代替が無いため、使えない環境では理由付きで失敗する。成功時の `onDone` は引数なし（1 引数定義なら空文字）で呼ぶ。
- **Download**: ファイル名は `sanitizeFilename()` でパス成分（`/`・`\`）を除去し、`<>:"/\|?*` と制御文字を `_` に置換、前後空白・末尾ドットを除去、Windows 予約名に `_` を付け、120 文字に制限する。空になった場合は `download`。MIME は明示値、無ければ拡張子から推定（既定 `text/plain;charset=utf-8`）。`saveUrl` は `http:` / `https:` / manifest 相対 URL のみ許可し、`javascript:` 等は `UI_API_ERROR`。相対 URL は `loader.resolve(manifestUrl, url)` で解決する。`filename` 省略時は URL パス末尾から作る。ブラウザ実装は `Blob` + `URL.createObjectURL` + `<a download>`（1 秒後に `revokeObjectURL`）。
- **Device**: `navigator.getBattery()` は非対応環境で `{supported:false, level:null, ...}` を返し、失敗しても reject せず同じ形に落とす。`chargingTime` / `dischargingTime` の `Infinity` は JSON で表現できないため `null` に正規化（`normalizeBattery`）。`Device.network()` / `info()` は JSON 文字列を返す（Wren に JSON パーサは持たせず、既存 API と同じ文字列返し）。`Device.onNetworkChange` は `window` の `online` / `offline` と `navigator.connection` の `change` を購読し、`{event, ...network()}` を JSON で渡す。購読解除関数は `dispose()` で呼ぶ。`Device.info()` の `viewportWidth/Height` は `window.innerWidth/innerHeight`、`platform` は `navigator.platform`（空なら `userAgentData.platform`）、`timezone` は `Intl.DateTimeFormat().resolvedOptions().timeZone`。
- **Location**: `href/pathname/search/hash` はプラットフォームの `location()` から読む。`assign` / `replace` / `open` は `resolveNavigationUrl(url, baseHref)` で検証する。スキームがある場合は `http:` / `https:` のみ許可し、`javascript:` / `data:` / `file:` 等は `UI_API_ERROR`。相対は現在の `href` を基準に `new URL()` で解決。`newTab` は Wren ラッパーで Bool を検証して `"true"`/`"false"`/`""` に変換する。
  - **遷移フック**: `WebPlatform.setNavigateHook(fn)` を付けると、各遷移は `{action:'assign'|'replace'|'open', url, newTab}` としてフックに渡り、`fn` が厳密に `true` を返した場合だけ実際の `location.assign/replace` や `window.open` を実行する。E2E はフックを設定して記録だけ行い、実ページ遷移なしで検証する（`window.mosaicboard.platform` として公開）。
- **Notify**: `Notification` が無い環境は `"unsupported"`。`permission()` は `default/granted/denied/unsupported` に正規化。`requestPermission` は Promise とレガシーコールバックの両方に対応し、結果を正規化して `onResult` に渡す。`show` は許可が `granted` でなければ `Notification permission is <state>` で失敗し、非対応環境では `Notifications are not supported in this environment`。タイトルは非空必須。
  - **ヘッドレス環境の癖**: Chrome headless shell では `Notification.requestPermission()` が `"granted"` を返しても `Notification.permission` が `"denied"` のまま残ることがある。要求結果が `granted` でブラウザ値が `denied` の場合に限り要求結果を優先する（`_requestedPermission`）。実ブラウザでは両者が一致するため影響しない。E2E は Playwright の `permissions=['notifications']` で要求→granted→表示成功を確認している。
- **ヘッドレス実装（`core/platform.js`）**: Node・テスト向けの安全な既定実装。Clipboard / Download / showNotification は使えない旨の Error を返し、battery は `supported:false`、network / info は安全な既定値、notificationPermission は `"unsupported"`。`MosaicRuntime` は `platform` を注入可能（`createMemoryRuntime` のオプションにも追加）。ブラウザ起動は `web/app.js` が `createWebPlatform()` を渡す。

## 19. 動的 DOM API（`DOM.*`）と差分描画

### ルール

- 動的フラグメントも通常の `.ui` と同じ検証器を通す。`core/parser.js` に `parseUiFragment()`（複数兄弟・テキストノード可）を追加し、`core/validator.js` の検証ロジックを `visitNode` として共通化したうえで、以下を export した。
  - `validateUiFragment(root, { parentTag, allowOrphans })` — document と同じ属性・子規則・必須属性・重複 id。`<window>` は不可。`allowOrphans` は detached 作成用にトップ要素の親規則だけ保留する（ネストされた子の規則は通常どおり）。
  - `validateInsertion(parentNode, childNode)` — 親子規則（leaf は子要素不可、childrenOnly、`list-item` は `list` 内のみ等、テキストは `allowsText` のみ）。
  - `validateParentChildren(parentNode, children)` — 変更後の子配列に対する childrenOnly の最低 1 子、および `select` / `tabs` / `radio-group` / `bottom-nav` の value 重複検査。
  - `validateAttrChange` / `validateAttrRemoval` — 単一属性の変更・削除を既存の属性検証器（`validateAttributeValue`）、選択肢ルール、必須属性検査に通す。`<button radius="...">` はスキーマに無いので `UI_UNKNOWN_ATTRIBUTE`。
- Runtime 側は `_preflightNodes()` で、挿入・置換・`setContent` の前に必ず (1) 画面内・断片内の id 重複（置換で消える id は除外）、(2) 状態キーの型衝突（既存 state とフラグメント内の新規 bind の型）、(3) `on-click` / `on-change` ハンドラの存在（Wren 実行中なので `hasAppMethod`）を検査する。失敗時はツリーも状態も変更しない。
- `<embed>` は読み込みが非同期なため動的に追加できない（`UI_API_ERROR`）。`DOM.create` の対象は id 属性を持てる要素のみ（`tab` / `option` / `radio` は親の XML 経由）。`DOM.append` にテキストのみは渡せない（`setText` / `setContent`）。
- detached ノード（`DOM.create` / `createFromXml` 直後、または detached 親の子）は `_detachedIds` に置き、状態購読・イベント登録・Renderer の DOM はアタッチまで行わない。`DOM.setAttr` / `setText` / `DOM.on` は detached でも設定可能で、アタッチ時に反映される。画面遷移（`_installTree`）で detached 追跡と動的イベント追跡はクリアする。
- 挿入・削除・置換・クリア・`setContent` は、削除されるサブツリーの状態購読解除・`events.removeElement`・`_dynamicEvents` 削除・id 索引削除を行う。`_installTree` と `_activateSubtree` は `node._active` / `_attached` を設定し、detached と画面上を区別する。
- `DOM.setText` は `allowsText` の要素のみ。テキスト子を置き換えて要素子は保持し、`bind` されたテキスト系要素は状態にも反映する。`DOM.getText` は `subtreeText()`（子孫のテキスト連結）を返す。
- 属性変更のうち `id` は索引の張り替え、`bind` は購読の張り替え、`on-click` / `on-change` はハンドラ存在確認のうえイベント表の更新、`checked` / `open` は値・表示状態の同期、`value`（slider / progress）は数値同期と、それぞれ通常の属性変更と分けて処理する。`value` を `bottom-nav-item` 等に設定する場合は兄弟との重複を検査する。

### Renderer 側の差分反映

- `web-renderer.js` に動的操作用の API を追加した。
  - `refreshElement(node)` — 対象ノードの DOM サブツリーを `_createElement()` で作り直して差し替える。`_forgetSubtree(node, {keepDomEvents:true})` で旧 DOM のリスナー・カーソル・並び替えハンドル・`nodeMap`・`_idNodes` を整理し、新 DOM に `_capPillRadii()` と `_attachCarets()` と動的イベント再付与を行う。`fab` は host ラッパー、`window` はルート要素の差し替えにも対応。
  - `insertSubtrees(parentNode, nodes, anchorNode)` / `removeSubtreeDom(node)` — 単純コンテナ向けの直接挿入・削除。
  - `updateTextNode(node)` — テキスト系は `_applyValue` の部分更新、ラベルや複合ウィジェットは `refreshElement` / 親ホスト再構築。
  - `bindEvent(node, type)` — 動的イベント。ウィジェット自身が既に emit しているイベント（`button` の `click`、入力欄の `input` 等）は二重登録せず、それ以外は汎用リスナーを 1 個だけ付ける。`change` は `checkbox` / `switch` / `select` / `radio-group` / `list` / `tabs` / `bottom-nav` / `accordion-item` / `sidebar` / `bottom-sheet` の既存 `onChange → handleChange` 経路に乗せ、`handleChange` は `events.has(node,'change')` で発火を判定するよう変更した。`handleInput` もイベント表に `input` バインドがあれば同期後に Wren を呼ぶ。
  - リスナーの所有者を `_buildStack` で記録し、`_forgetSubtree` がサブツリー所有のリスナー（document レベルの fab keydown を含む）と DOM 内包のリスナーを確実に解除する。`window` の resize リスナーなど Node 以外のターゲットは `nodeType` で判定して `contains` を呼ばない（実機で発生した例外の修正）。
- 単純コンテナ（`column` / `row` / `scroll` / `frame` / `grid` / `list`（sortable 以外）/ `accordion` / `button-group`）への append / prepend / insertBefore / remove は対象 DOM だけを操作する。複合ウィジェット（`card` / `window` / `toolbar` / `sidebar` / `bottom-sheet` / `accordion-item` / `list-item`（sortable 含む）/ `chat-bubble` / `fab` / `tabs` / `bottom-nav` / `select` / `radio-group`）や `replace` / `clear` / `setContent` は、影響する親ウィジェットを `refreshElement` で再構築する（ホスト側の `_mbTabs` / `_mbItems` 等の内部参照を壊さないため）。`option` / `radio` / `tab` / `bottom-nav-item` / `fab-action` のように親が描画する子の属性変更は、子ではなく親ホストを再構築する。
- 動的に追加したボタン等も `_createElement` を通るため、M3 のピル角丸キャップ（長辺 / 2 上限）・`_listen` 登録・`data-mb-*` 属性が自動で付く。E2E で `beforeBtn` の角丸が 999px にならず長辺 / 2 以下であることを確認した。
- 既知の限界: 属性変更は差分パッチではなく対象 DOM の再構築で反映するため、その要素内の入力フォーカスやスクロール位置はリセットされうる。`setContent` 等で大量の DOM を作り直す場合も同様。`DOM.getAttr` の未設定値は `""`（null との区別なし）。`DOM.children` は id を持つ直下要素のみを JSON 配列で返す（`option` 等 id を持てない子は含まれない）。

## 20. スクワークル（連続カーブ角丸）の設計判断

ユーザーから提示された Figma 風の連続カーブ（`SmoothCornerShape`）の数式を、Web 版の全サーフェスと、
Android 版の `SmoothCornerShape`（`android/runtime/.../SmoothCornerShape.kt`）の両方に組み込んだ。
両者は同じ定数・同じ式・同じコーナーの向きを使うので、`card` も `chat-bubble` も両プラットフォームで同じ曲線になる。

### 数式の解釈

提示された定数（`1.528665` / `0.63148` / `0.37282` / `0.16905` / `0.07491` / `d1 = 0.04 + 0.75697(x)` / `d2 = 0.18 + 0.90847(x)`）は、Apple の `kCACornerCurveContinuous` を逆算した公開値（1.528665, 1.08849296, 0.86840694, 0.63149379, 0.37282383, 0.16905956, 0.07491139）と同じ曲線族で、`d1` / `d2` は「辺に沿った制御点までの距離」を `lx - r` で補間したものになる。実装では提示された式をそのまま使い（`lx = min(w/2, 1.528665r)`、`d1x = 0.04r + 0.75697(lx - r)` など）、コーナーを次の 3 本で描いている。

```text
M (lx, 0)
C (lx - d1x, 0) (lx - d2x, 0) (cx6, cy3)
C (cx5, cy4)    (cx4, cy5)    (cx3, cy6)
C (0, ly - d2y) (0, ly - d1y) (0, ly)
```

この並びは公開されている制御点表（左上コーナー、左辺から上辺へ向かう向き）と一致する。単体テスト `squircle.test.mjs` が表との一致・対称性・`r = 短辺/2` での円弧近似（45° の点が `r(1 - 1/√2)`）を検証している。向きの取り違え（`C3`/`C6` と `C4`/`C5` の入れ替え）は実際に一度混入し、対角線上の点が辺側へ飛ぶ不自然な形になったため、表との突き合わせテストを追加した。

### 3 つの実装課題と判断

1. **影が消える** — `clip-path` は要素の描画全体（外側の `box-shadow` を含む）を切り抜く。実験用ページで「clip + box-shadow」が完全に影を失い、「clip + drop-shadow」がクリップ後の形に沿った影を描くことを確認した。そこで影を持つサーフェス（カード・リスト・アコーディオン・塗りボタン・elevated・FAB・メニュー・ダイアログ・シート・サイドバー・トースト・エラートースト）は、同じ 2 層の影を `filter: drop-shadow()` に置き換えた（`--mb-drop-1` 〜 `--mb-drop-4` / `--mb-drop-card`）。値は box-shadow のブラー・α をそのまま移している。**内側の影**（outlined ボタンとチップの 1px リング、入力欄の下線、フォーカス下線）はクリップの内側なので box-shadow のまま残した。
2. **フォーカスリングが消える** — `outline` はボックス外側に描かれるため、クリップすると完全に消える（プローブで確認: 左右の端の弧だけが残った）。切り抜くコントロールだけ `outline-offset: -3px` に変更し、色と太さはそのまま形状の内側に描く。透明なコントロール（タブ・テキストボタン・下部ナビ項目・ダイアログのボタン）は切り抜かないので従来の外側リングのまま。
3. **枠線が切れるか** — 仕様書には「切れる場合は同じパスの SVG ストロークを重ねる」とあったが、測定では不要だった。連続カーブは 45° で従来の円弧とほぼ同じ位置（r=24 で 7.00px 対 7.03px）を通り、辺側ではむしろ円弧より外へ張り出す。つまり 1px の内側リングはクリップ領域の内側に完全に残る（4 倍拡大のスクリーンショットでチップ・チェックボックスを目視確認）。SVG オーバーレイは追加していない。

### 適用の仕組み

- `squircle.js` の `SquircleClipper` が `SQUIRCLE_SELECTOR` に一致する要素を実測し、`clip-path: path("…")` をインラインで設定する。半径は**新しい表を持たず、要素の computed `border-radius`**（4 隅それぞれ）を使う。入力欄の上端 4px、シートの上端のみ 24px、チャットバブルの送信側だけ 4px といった既存の指定がそのまま形状になる。
- 寸法は共有の `ResizeObserver`（`box: 'border-box'`）で測る。`borderBoxSize` はレイアウト寸法なので、画面遷移中に `.mb-window` が `scale()` されていても正しい。`_plan()`（読み取りのみ）→ `_commit()`（書き込みのみ）の 2 段にして、数十個のサーフェスでもレイアウトは 1 回で済むようにした。
- メニュー・ダイアログ・トーストは `<body>` にポータルされ、`DOM.*` は実行時に要素を増やすので、`MutationObserver`（`childList` + `subtree`）で追加サブツリーにも適用する。削除されたノードは `ResizeObserver` から外して参照を残さない。
- **透明な容器は対象外**にした（`column` / `row` / `scroll` / `frame` / `tab` / `bottom-nav-item` / テキストボタン / ダイアログのボタン / トーストのアクション）。塗りがなく、切り抜いても見た目は変わらないのに、フォーカスリングと子の影だけを切ってしまうため。
- 画面遷移は `.mb-window` の `clip-path: inset(...)` と `transform` で動く（子サーフェスとは別要素）ので競合しない。ダイアログの開閉は自身の `clip-path` を WAAPI で一時的に上書きするが、終了時に `cancel()` するので次のフレームからはスクワークルに戻る。遷移の起点半径は `captureOrigin()` が computed `border-radius` から取るため、モーフィングの開始半径は従来どおり（`radiusCap()` で長辺 / 2 上限）。

### 既知の限界

- `clip-path` は子要素の描画も切るため、リスト内でドラッグ中の行の影（`--mb-shadow-3`）はリストの外枠で切れる。行の影はリスト内でしか意味を持たないので許容した。
- `filter` は `position: fixed` の子孫の包含ブロックを作る。対象サーフェスに固定配置の子はない（メニュー・ダイアログ・トーストはもともと `<body>` 直下）ため問題ないが、今後サーフェス内に固定配置を入れる場合は注意がいる。
- `clip-path: path()` 非対応のブラウザでは `border-radius` だけが残る（`radius` は消していないので従来の角丸として表示される）。
- ダイアログ・メニューの開閉アニメーション中は、その要素だけ一時的に `inset()` のクリップになる（意図した動き）。

### テストの変更

- 単体: `tests/squircle.test.mjs`（14 件）を追加。定数・式・制御点表・対称性・退化入力・角ごとの半径・ピルを検証。
- Android: `SmoothCornerShapeTest`（14 件）を追加。同じ 14 項目を JVM で検証する（幾何はプラットフォーム非依存の
  `Squircle.commands` として公開してあるので、Android の `Path` 無しで座標そのものを確認できる）。
- E2E: カード・ボタン・チップ・バッジの `path()` と先頭制御点（1.528665 × 実効半径）、矩形内に収まること、`box-shadow: none` ＋ `filter: drop-shadow()`、開いたメニュー／ダイアログ／シート、チャットバブルの向き、DOM API で作ったボタンまで確認する項目を追加した。`card_shadow` とプルダウンの `shadow` 検証は、影の出所が box-shadow から filter に変わったので読み替えた。
- 既存の 2 つの時間依存アサーションを待機に置き換えた（この変更とは独立に、この環境で不安定だったもの）。光学カーソルの `opacity` を 120ms 固定 sleep 後に読む箇所は、110ms のフェードが次のフレームから始まるため取りこぼすことがあり、`opacity === '1'` を待つ形にした。Web 通知の `requestPermission` 結果は、許可自体の反映と 1 tick ずれるため `wait_for_function` にした。どちらも検証内容は変えていない。

## 21. Android 版（Jetpack Compose ホスト）

### 目的と方針

「Web で動く `.ui` / Wren アプリを、Android でも同じ意味のままネイティブに動かす」。UI 言語・検証規則・
状態・イベント・i18n・Storage・HTTP・DOM の仕様は **1 つ**に保ち、プラットフォームごとに差し替えるのは
「描画」と「プラットフォームサービス」だけ、という Phase 1 からの方針をそのまま Android に適用した。
ポリシー（何が合法か、どんなエラーか）は Kotlin 側でも同じコード構造・同じエラーコード・同じメッセージに
なるよう `core/*.js` を移植し、勝手に緩めていない。

### Wren の動かし方（Chicory）

- 公式 Wren 0.4.0 は **無改変**。`wren/vendor/wren` を wasi-sdk で wasm 化したものを、JVM/Android で動く
  WebAssembly ランタイム **Chicory 1.7.5** で実行する（NDK/JNI 不要、ユニットテストでも同じバイト列を実行）。
- wasm の import は 7 個だけ（`env.mb_host_*` 5 個 + `wasi_snapshot_preview1.clock_time_get` / `poll_oneoff`）。
  Kotlin 側はこれを `HostFunction` で実装し、メモリは `Instance.memory()` を毎回引き直して読み書きする
  （Wren がメモリを grow しても壊れない）。文字列は UTF-8 で受け渡し、`out` バッファの上限超過と
  `UI` API 例外は JS 版と同じく `-1` + エラー文字列で返し、Wren の foreign 呼び出しが
  `UI_API_ERROR` として投げ直される。
- **2 つのモジュールを持つ**: Web 用 `dist/mosaicboard-wren.wasm` は既存のまま（wasi-sdk 35 で
  バイト単位に再現できることを確認済み）。Android 用 `dist/mosaicboard-wren-android.wasm` は
  `bridge.c` に `#ifdef MB_ANDROID` で `AppLauncher` の foreign メソッド（web op 40..43）を足したもの。
  新しい API を足すために **Web 側の成果物と挙動を一切変えない**ことを優先した（Web は Node が無い環境で
  検証できないため、既存 wasm を触らないのが最も安全）。Wren 本体はどちらも同じソース。

### Android 固有 API: `AppLauncher`

要件は「リンクを開くだけでなく、アプリを開けること」。`Location.open(url)` は http(s) をブラウザに渡すだけ
なので、パッケージ起動用に別クラスを用意した。

- `openPackage(package)` / `canOpenPackage(package)` / `openIntent(uri, package)` / `packageName()`。
- **ポリシーは純粋関数**（`AppLaunchPolicy`）に分離し、Android 抜きで単体テストする:
  パッケージ名の形式検証、`intent:` URI / スキーム付き URI / アクション名の判別、`IntentSpec`（MAIN / VIEW /
  ACTION / URI_STRING）への変換。Android 層（`AndroidPlatform`）は `IntentSpec` を実際の `Intent` にして
  `PackageManager` / `startActivity` に渡すだけ。
- **失敗は例外で返す**: 未インストール・起動アクティビティ無し・`ActivityNotFoundException`・
  `SecurityException` は `UI_API_ERROR` に変換し、Wren 側で捕捉できる（アプリは落ちない）。
  `canOpenPackage` は Android 11+ の可視性で見えない場合も `false` を返す。
- **パッケージ可視性**: ホストアプリの `<queries>` に宣言したものだけが見える。デモは
  Settings / Chrome / Gmail / Maps / Dialer / Camera / Clock / Play と `VIEW https` / `MAIN LAUNCHER` を宣言。
  見えないパッケージは「未インストール」と同じ扱いになるため、エラーメッセージで `<queries>` に触れる。
- `Location.open("app://<package>")` も同じ経路でアプリを起動する（URL 起動とアプリ起動を 1 つの API に集約）。

### ランタイムの移植判断

- **スレッド**: Wren は 1 本の executor 上でのみ実行する（クリック、HTTP 完了、トーストのアクション、
  画面遷移が同時に VM に入らない）。`UI.set` → 状態購読 → `renderer.invalidate()` はホストの
  dispatcher（Android では main Handler）にポストする。単体テストは dispatcher を inline にする。
  これにより Compose の状態更新は常に main スレッドで起きる。
- **起動順序は JS 版と同じ**: ツリー検証 → embed 展開 → ランタイム検証 → i18n 展開 → install（状態定義）→
  Wren prelude 解釈 → main.wren 解釈 → `App` クラス存在/コンストラクタ確認 → ハンドラ検証 → インスタンス化 →
  イベント登録 → マウント。`UI.set` をコンストラクタで呼ぶ例（counter / http-time）がそのまま動く。
- **エラー**: `MosaicException`（code / file / line / column / element / attribute）を JS と同じ形で持ち、
  画面にはスナックバーで `code: message` を出し、詳細は logcat に残す。
- **DOM API**: ツリーを直接編集し、変更後に全体を invalidate する（Web の差分描画に相当する最適化は
  Compose の再コンポーズに任せる）。検証は `validateUiFragment` / `validateInsertion` /
  `validateParentChildren` / `validateAttrChange` / `validateAttrRemoval` を document と共有する。
  削除時は状態購読・イベント・id 索引を解除し、detached ノードは `detached` マップで保持する。
- **i18n**: `@string/key` の原文を `i18nOrigin*` に保持し、`I18n.setLocale` で再展開してから invalidate する
  （カタログは Web と同じフォールバック規則）。

### レンダラー

- `MosaicHost` が `renderer.revision` を読むだけで、`invalidate()` のたびにツリー全体を再評価する。
  node は runtime が直接書き換えるため、別の状態モデルを持たない（二重管理を避ける）。
- **Material 3 の既定見た目には寄せない**。ユーザーの指示（「Android 版で Web 版と同じ動き、同じ見た目に
  してほしい。Jetpack Compose に寄られすぎなくて大丈夫」）を受け、`Widgets.kt` に Web の各サーフェスを
  Compose で描き直した：カード（20dp・薄い 2 層影）、ピルボタン（filled / tonal / outlined / text / elevated、
  size xs〜xl、押下 0.985）、チップ、バッジ、M2 風入力欄（上端 4dp＋下端 1dp、フォーカスで Primary の下線）、
  M2 風プルダウン（20dp のメニュー・項目角丸 0・右端チェック・シェブロン回転）、チェックボックス（パス描画）、
  スイッチ（52×32 トラック・ノブ 22→24dp）、ラジオ、スライダ、進捗（スネークスピナー／40% ループ）、
  リスト・アコーディオン・ツールバー・タブ（スライドする 3dp インジケータ）・ボトムナビ（56×30 のピル）・
  チャットバブル・FAB、ドロワー・ボトムシート・ダイアログ・トースト・エラートースト。
- 色は `MosaicTheme.derive()` が `theme.js` と同じ混色で 24 色を作り、`LocalMosaicPalette` で配る。
  角丸はすべて `SmoothCornerShape`（第 20 節）。影は `Modifier.shadow(..., shape = SmoothCornerShape)` で
  輪郭に沿わせる。**リップルは全廃**（`indication = null`）。
- ツリー構造の扱いは Web と同じ：`bottom-nav` は本文の兄弟として下端に、`fab` は右下に固定、`sidebar` と
  `bottom-sheet` は画面全体のオーバーレイ（暗幕＋スライド）として、本文の流れから`lift`して描く。
- **`radius` / 色 / 影を UI から指定できない**という言語の制約はそのまま効く。
- テキスト入力はローカル状態 + `node.value` の同期（外部から `UI.set` されたときだけ反映）にして、
  1 文字ごとの再コンポーズでカーソルが飛ばないようにした。
- アイコンは 0f8 の名前を Material Icons に割り当てる（未知の名前は検証で落ちるので、描画時の
  フォールバックは保険）。

## 22. Android 版のモーション（Web 互換）

`renderer/web/motion.js` を `Motion.kt`（数値・イージング・純粋な幾何）と `Renderer.kt`（再生）に分けて移植した。

- **`smooth`**: 押した要素の矩形を `onGloballyPositioned` で記録し、`smoothGeometry()` で「長辺を基準にした一様
  スケール・中心の移動量・ローカルなクロップ・スケール後の角丸」を出す（Web と同じ式、`0.02` でクランプ）。
  画面は `graphicsLayer` の translate/scale と `drawWithContent` の `clipPath`（スクワークル）で、押した要素の
  矩形から全画面へ 420ms・`cubic-bezier(0.65, 0.29, 0.01, 1)` で開く。背後は `scale(1)→0.94` と 28% の暗幕。
- **`fullscreen`**: 新画面は `translateX(+50%)` ＋左 50% クロップから 0 へ、旧画面は `-50%` スライド＋暗転。
- **`instant`**: アニメーションなし。
- **戻り**: 開くときに使った矩形を画面ごとに積んでおき、`back` では `runtime.historyDepth` が減ったことを
  検出して**逆再生**（前進と同じタイムライン）。Wren からの `UI.back()`、ツールバーの戻る、Android の戻るキー
  のどれでも同じ経路になる。
- **重ね順と入力**: 前進は「旧画面（背後）→暗幕→新画面（前面）」、戻りは「親（背後）→暗幕→閉じる画面（前面）」。
  離れていく画面は全ポインタを消費し、遷移中の誤タップで二重遷移しない。
- `UI.show/hide` は `Collapsible`（子を自然な高さで測ってから高さをアニメーションし、中身はフェード）で、
  ブロック文脈のノードすべてに効く。ダイアログ・シート・ドロワー・スイッチ・チェックボックス・タブ・ナビの
  動きも Web の時間とイージングに合わせている。
- 検証は JVM テスト（`MosaicMotionTest` 8 件・`RendererTransitionTest` 8 件）で、スケール・中心移動・クロップ・
  可視矩形・戻りの矩形・`instant`・優先順位を数値で確かめている。実機での目視確認はしていない。

### ビルドとテスト

- `android/` は AGP 9.5.3 / Kotlin 2.3.21 / Compose BOM 2026.02.01。`minSdk 26`（Chicory が
  `MethodHandle.invokeExact` を使うため。24 では D8 が拒否する）。`compileSdk`/`targetSdk` 36。
- ビルド環境の制約（4 GB 級 RAM）に合わせ、`gradle.properties` でヒープを絞り、Kotlin を in-process 実行に
  している（`org.gradle.jvmargs=-Xmx896m`, `kotlin.compiler.execution.strategy=in-process`,
  `org.gradle.workers.max=1`）。これで daemon の OOM が解消した。
- Wren wasm はリポジトリに二重で置かず、ビルド時に `wren/dist/mosaicboard-wren-android.wasm` を
  `build/generated/wren` へコピーして main / test のリソースにする（APK 内ではクラスパスリソース）。
- テスト 76 件: パーサー、検証（`radius` 拒否含む）、i18n、**Chicory 上での実 Wren 実行**（UI API・数値/真偽値・
  Storage・I18n・`AppLauncher` の foreign バインディング・ホスト例外の伝播・コンパイルエラーの行）、
  counter の起動と操作、画面遷移と戻る、i18n ライブ切替、DOM の追加/編集/削除/動的イベント、Storage 永続化、
  HTTP コールバック、エラー報告、**リポジトリの Example 10 本が Android ランタイムで起動すること**、
  `AppLaunchPolicy` の Intent 組み立て、**スクワークルの幾何**（14 件）、**画面遷移の幾何と状態**（16 件）。
- APK は `:app:assembleDebug` で生成（`examples/` をそのまま asset に同梱）。

### デザイン精度の合わせ方（数値は CSS から実測）

Web 版と並べて同じに見えることが Android 版の要件なので、寸法・字・色・動きの数値は
**`web/style.css` から写して 1 か所に置く**（`Design.kt` の `MosaicDesign` / `MosaicElevation`）。
`DesignParityTest` が CSS（と `caret.js`）をリポジトリから読み、`body` の 15px・行間 1.5・字間 0.005em、
タイトル 24px / -0.015em、角丸スケール（カード 20 / グループ 16 / フィールド 4 / ダイアログ 24 / メニュー 20）、
ウィンドウバー 64px・戻る 44px・`margin-left: -8px`、カード 20px・gap 12px、リスト行 60px・14/20px・gap 12px、
ボタン 48px・0/24px・15px・0.01em、チップ 40px・0/18px、入力欄 52px、プルダウン最小 210px、メニュー最大 360px・行 48px、
ダイアログ 420/280/26px・アクション gap 8px・margin-top 26px・OK 12/22px、トースト 52px・14px・行間 1.4、
シートの `max-height: 86%` と 8/20/28px、サイドバー 320px、スピナー 32px、FAB 60px、タブ 48px・0/18px、
ツールバー 56px、フォーカスリング 3px、カーソルの 90ms と 1.1s（49% 点灯）・700ms 再開 —— を照合する。
片側だけ変えるとテストが落ちるので、2 つのレンダラが黙ってずれない。

### Web の hover / active をタッチで表す

リップルは全廃のまま。`:hover` の塗り（`surfaceContainerHigh` など）を**押している間の塗り**に、
`:active` の一段濃い塗りを filled ボタンの押下色に、`:active { transform: scale(.985) }` を `pressScale` に、
`:focus-visible` の 3px Primary-Tint リングを**形の内側**に描く（スクワークルのクリップで外側は消えるため）。
対象はボタン・チップ・リスト行・タブ・戻る・チェック/スイッチ・入力欄・プルダウン・メニュー行・
アコーディオンヘッダー・FAB・トーストのアクション。

### `UI.alert` の拡大とブラー（`_alertEnter()` の移植）

押した要素の矩形を `onGloballyPositioned` で記録し、`MosaicMotion.dialogGeometry()`（Web の
`_dialogGeometry()` と同じ式：長辺スケール `clamp(max(rw,rh)/max(dw,dh), .05, 1)`、中心移動、
`scale` 後の角丸 `radius/scale`、左右上下のクロップ）で、ダイアログを押した要素の位置・大きさから
420ms・`cubic-bezier(0.65, 0.29, 0.01, 1)` で開く。タイトル・本文・アクションは同じ時間で
`blur(6px)` → 0、暗幕（36%）は 0 → 1。**押した側の文字**も同時に `opacity .1 / blur(5px)` へ消え、
閉じるとき（OK・外側タップ）は `cubic-bezier(1, 0, .52, .94)` で逆再生してから元に戻る。
トリガーの文字は `LocalAlertLabelBlur`（ノード＋進行度のラムダ）で各コントロールが自分の層として読むので、
毎フレームの画面全体の再コンポーズは起きない。押した要素が無い（コードからの `UI.alert`）ときは
Web と同じ控えめなスライドイン。

### `caret="smooth"`（光学カーソル）

ネイティブのカーソルを透明にし、`TextLayoutResult.getCursorRect()` の位置へ 2dp・Primary のバーを
90ms（`cubic-bezier(0.2, 0, 0, 1)`）で滑らせ、高さは 120ms で追従する。入力中は点灯したまま
（最後の入力から 700ms）、その後 1.1s・`steps(1)` 相当（49% 点灯）で点滅。選択範囲があるとき・
IME 変換中はネイティブのカーソルに戻す（変換候補ウィンドウがネイティブ位置に紐づくため）。

### `list sortable`（並び替え）

`sortable="true"` の行は `value`（無ければラベルのテキスト）をキーにし、**長押しでつかんで**
上下に動かす（ブラウザの pointer ドラッグはタッチのスクロールと競合するため）。行はドラッグ中
`--mb-shadow-3` 相当の浮きと `surfaceContainerHigh` の塗りになり、隣の行の中点を越えると入れ替わる。
離すと `Runtime.handleChange(list, "a,b,c")` → `bind` 更新と `on-change`（Web と同じ契約）。
bound 値が全行を 1 回ずつ挙げていれば `orderedListItems()` がその順で描く（`_applyListOrder()` 相当）。
ドロップ直後のタップは行の遷移に化けない。

### 既知の制約（Android）

- ぼかしは API 31+（`Modifier.blur` の制約）。それ以前は同じ時間のフェードのみ。
- 影は 2 層 drop-shadow を 1 層のプラットフォーム影で近似（高さ＝CSS のぼけ幅、濃さ＝CSS の alpha）。
- `list sortable` の `Alt+↑↓` キーボード並び替えは未移植（タッチ前提）。
- Android の戻るキーはアラートを閉じずに画面を戻す（ホスト Activity の `BackHandler` 経由）。
- `Notify.requestPermission` は Activity の権限ダイアログを代行せず現在の許可状態を返す。
- `Download` は API 29+ で MediaStore、それ以前はアプリ専用外部領域。`image` は asset 相対パスのみ。
- 実機・エミュレータでの目視確認はこの環境では行っていない（APK のビルド・JVM テスト・
  **Robolectric による描画キャプチャ** `DesignScreenshotTest` まで）。
