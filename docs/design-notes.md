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
  - 生成物: `wren/dist/mosaicboard-wren.wasm` 約 420 KB（リポジトリに同梱）。
  - wasm の import は `env` の 4 関数（ホスト通信用）と `wasi_snapshot_preview1` の `clock_time_get` / `poll_oneoff` のみ。JS 側で小さく実装しており、CDN や外部ネットワーク接続は不要。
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
| `core/wren-engine.js` | 公式 Wren VM (wasm) との文字列受け渡し、UI/HTTP API ブリッジ、Wren エラーの構造化。 |
| `core/runtime.js` | manifest 読み込み、起動、状態・イベント・Wren・Renderer の接続、画面遷移・履歴・埋め込み・HTTP 完了処理、エラー報告。DOM 非依存。 |
| `renderer/web/web-renderer.js` | UI ツリーを DOM へ変換。ネイティブ要素へのマッピング、入力同期、対象要素のみ更新、独自モーダルダイアログ。 |
| `wren/bridge.c` | C ブリッジ。VM 生成、`UI` / `HTTP` foreign static メソッド、`mb_wren_*` エクスポート。 |
| `web/app.js`, `web/index.html`, `web/style.css` | ブラウザ起動用シェル（Examples ▾ ランチャー、Material 2 風 CSS）。`?app=` で manifest を指定。 |

Renderer は UI ファイルも Wren も解析しない。Runtime は DOM に触れない。他プラットフォーム向け Renderer は
`mount(tree, callbacks)` / `updateElement(node, patch)` / `showAlert(message)` / `showError(error)` / `destroy()` を実装すれば差し替えられる。

## 3. UI 記述言語

### コンポーネントと属性

既存 8 種（`window`, `column`, `row`, `text`, `button`, `input`, `image`, `space`）に加え、Android XML の主要コンポーネントに対応する要素を追加した。CSS 相当の装飾属性は持たず、寸法・間隔・配置・値のみを扱う。

| コンポーネント | 種類 | 許可属性 | 対応元・備考 |
|---|---|---|---|
| `window` | コンテナ（ルート専用） | `title` | Web では標準で全画面 |
| `column` / `row` | コンテナ | `id`, `width`, `height`, `padding`, `spacing` | LinearLayout 縦 / 横 |
| `scroll` | コンテナ | `id`, `width`, `height`, `padding`, `spacing` | ScrollView |
| `frame` | コンテナ | `id`, `width`, `height`, `padding` | FrameLayout（子を重ね配置） |
| `card` | コンテナ | `id`, `width`, `height`, `padding`, `spacing` | CardView |
| `grid` | コンテナ | `id`, `width`, `height`, `padding`, `spacing`, `columns` | GridLayout（`columns` は正の整数） |
| `divider` | リーフ | `id`, `width`, `height` | 区切り線 |
| `embed` | リーフ | `id`, `screen`（必須）, `width`, `height` | 別画面の `<window>` を埋め込む |
| `space` | リーフ | `id`, `width`, `height` | 空白領域 |
| `text` | リーフ（テキスト可） | `id`, `bind`, `size`, `width`, `height` | TextView |
| `badge` | リーフ（テキスト可） | `id`, `bind`, `size`, `width`, `height` | バッジ |
| `image` | リーフ | `id`, `src`（必須）, `width`, `height` | ImageView |
| `button` | リーフ（テキスト可） | `id`, `on-click`, `size`, `width`, `height` | Button |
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
- 初期値: `checkbox`/`switch` は `checked`（既定 false）、`radio-group` は `checked` の `radio` の `value`（無ければ先頭）、`select` は `selected` の `option` の `value`（無ければ先頭）、`slider` は `value`（無ければ `min` か 0）、`progress` は `value`（既定 0）、`textarea` はテキスト内容、`input` は空文字。

### パーサーのエラー（`UI_PARSE_ERROR`）

ファイル名・行番号・列番号（1 始まり）・要素・属性を含む。
例: `Mismatched closing tag </row>: expected </text> (opened at line 3, column 9) | at app/main.ui:3:40 | element </row>`

## 4. Wren 連携・UI API

- モジュール `main` に UI プリレード（`class UI` と `class HTTP`）を先に解釈し、続けて `main.wren` を解釈する（行番号は main.wren と一致）。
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

- 値の型: Wren の String / Num / Bool を kind タグ付きで渡す。`text`/`input` 等の文字列バインド状態に数値をそのまま `UI.set` すると `UI_STATE_TYPE_MISMATCH`。数値バインド（`slider`/`progress`）には Num、真偽値バインド（`checkbox`/`switch`）には Bool を渡す。
- `UI.*` / `HTTP.get` の失敗は C ブリッジが `wrenAbortFiber` で Wren ランタイムエラーにし、Runtime 側で「コード・Wren の行・要素・属性・原因・スタック」を付けて報告する。エラーを握りつぶさない。
- 実行エラー後もアプリは動作を続け、Renderer のエラーパネルに原因を表示する。
- Wren のスタックフレームのうち、プリレードの Wren ラッパー（`HTTP.get` の `get(_,_,_)` 等）の行はエラー行の決定から除き、呼び出し元の App メソッドの行（main.wren 基準）を報告する。

### 画面遷移と履歴

- `manifest.json` に任意で `"screens": { "settings": "app/settings.ui" }` を書くと `UI.navigate("settings")` で切り替えられる。`"main"` はエントリー画面。
- Runtime は `history` 配列を持つ。`navigate(screen)` は画面の読み込み・検証に成功した後、現在の画面と異なる場合に `history.push(currentScreen)` してから切り替える。`back()` は履歴末尾の画面を読み込み・検証してから `pop` して切り替える（失敗時は履歴を減らさない）。
- 遷移時は「取得 → パース → 検証 → 埋め込み読み込み → 実行時検証（id 一意性・バインド型） → ハンドラ検証」がすべて成功してから、旧画面の DOM リスナー・イベント表・状態購読を破棄し、新しい UI ツリーを生成して再マウントする（画面遷移は全画面の差し替えであり、通常の状態更新では絶対に全再構築しない）。
- App インスタンスと状態キーの値は画面間で保持される。同じ状態キーを束縛する要素は既存の値を引き継ぐ（型が合わない場合は遷移エラー）。
- 未定義画面は `UI_SCREEN_NOT_FOUND`。遷移先の UI ファイル欠落・パースエラー等は `UI.navigate` / `UI.back` 呼び出し元のイベントエラーとして報告され、旧画面・履歴は維持される。
- アニメーションとパラメータ渡しは未実装。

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
- 完了時は `mb_wren_call_string` で `onSuccess(body)` または `onError(reason)` を呼ぶ。コールバック内の Wren エラーは `UI_ELEMENT_NOT_FOUND` 等の原因・ファイル・行・スタック付きでエラーパネルへ報告される。コールバックが `UI.navigate` / `UI.back` を呼んだ場合は完了後に画面反映する。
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
  - ファイル: `MANIFEST_NOT_FOUND`, `MANIFEST_INVALID`, `UI_FILE_NOT_FOUND`, `WREN_FILE_NOT_FOUND`
  - UI: `UI_PARSE_ERROR`, `UI_UNKNOWN_COMPONENT`, `UI_UNKNOWN_ATTRIBUTE`, `UI_INVALID_ATTRIBUTE_VALUE`, `UI_MISSING_ATTRIBUTE`, `UI_DUPLICATE_ID`, `UI_INVALID_ROOT`, `UI_INVALID_CHILD`
  - 接続: `UI_EVENT_HANDLER_NOT_FOUND`, `UI_EVENT_DUPLICATE`, `WREN_COMPILE_ERROR`, `WREN_RUNTIME_ERROR`, `WREN_APP_NOT_FOUND`, `WREN_APP_INSTANTIATION_ERROR`
  - API/状態: `UI_ELEMENT_NOT_FOUND`, `UI_STATE_NOT_FOUND`, `UI_STATE_TYPE_MISMATCH`, `UI_ELEMENT_NOT_VALUE_BEARING`, `UI_SCREEN_NOT_FOUND`, `UI_NAVIGATE_FAILED`, `UI_HISTORY_EMPTY`, `UI_EMBED_CYCLE`, `UI_EMBED_DEPTH`, `UI_API_ERROR`
  - HTTP: `HTTP_ERROR`
  - 描画/基盤: `RENDER_ERROR`, `WREN_LOAD_ERROR`, `RUNTIME_NOT_STARTED`
- ログレベル: `debug` < `info` < `warn` < `error`。既定は `info`、`manifest.runtime.logLevel` で変更可能。起動時に「アプリ名・要素数・イベント数・状態キー数」を 1 行出力し、通常の UI 操作では大量ログを出さない。`UI.log` と `System.print` は info、エラーは error。
- ブラウザではエラーをエラーパネル（`role="alert"`、画面下部に固定表示、`z-index` でウィンドウ上に重なる）に表示し、コンソールにも出力する。起動時エラーはアプリをマウントせずパネルのみ表示。イベント実行時エラーはパネルに追記しつつアプリは操作可能なまま。

## 8. manifest.json

```json
{
  "name": "Counter",
  "version": "1.0.0",
  "description": "…（任意）",
  "entry": { "ui": "app/main.ui", "wren": "app/main.wren" },
  "screens": { "settings": "app/settings.ui", "widget": "app/widget.ui" },
  "runtime": { "logLevel": "info", "appClass": "App" }
}
```

- `name` と `entry.ui` / `entry.wren` は必須。未知のフィールドは `MANIFEST_INVALID` で拒否（画面構造やロジックは書けない）。
- パスは manifest.json からの相対パス。`assets/` 内の画像参照（`src`）は UI ファイルの場所から、`HTTP.get` の相対 URL は manifest.json の場所から解決。

## 9. Web Renderer の対応

| UI | DOM | 備考 |
|---|---|---|
| `window` | `div.mb-window[role=application]` + `.mb-window-title` + `.mb-window-content` | ルートの `window` は `.app-root`（`position: fixed; inset: 0`）いっぱいに広がる。`title` は 56px のアプリバー |
| `column` / `row` | `div.mb-column` / `div.mb-row` | flex 縦/横、`spacing` → `gap`、`padding` → `padding` |
| `scroll` | `div.mb-scroll` | flex 縦、`overflow: auto` |
| `frame` | `div.mb-frame` | CSS grid で全子を同じセル（`grid-area: 1 / 1`）に重ねる |
| `card` | `div.mb-card` | 白サーフェス + elevation 影 + 角丸 4px |
| `grid` | `div.mb-grid` | `columns` → `grid-template-columns: repeat(N, minmax(0, 1fr))` |
| `divider` | `div.mb-divider[role=separator]` | 1px の区切り線 |
| `embed` | `div.mb-embed` 内に埋め込み先の `div.mb-window` | 埋め込みウィンドウは枠・影付きのサブウィンドウ表示 |
| `text` | `span.mb-text` | `textContent` |
| `badge` | `span.mb-badge` | プライマリー色の小さなバッジ |
| `button` | `button[type=button].mb-button` | `click` リスナー 1 個 |
| `chip` | `button[type=button].mb-chip` | `click` リスナー 1 個 |
| `input` | `input[type=text].mb-input` | `input` / `change` リスナー。`placeholder` |
| `textarea` | `textarea.mb-textarea` | `rows`、`input` / `change` リスナー |
| `checkbox` | `label.mb-checkbox` + `input[type=checkbox]` + ラベル | `change` リスナー |
| `switch` | `label.mb-switch` + `input[type=checkbox].mb-switch-input` | CSS で Material 風スイッチに装飾 |
| `radio-group` / `radio` | `div.mb-radio-group` + `label.mb-radio` + `input[type=radio]` | グループの uid から name を生成 |
| `select` / `option` | `select.mb-select` + `option` | `change` リスナー。`option` に `data-mb-component="option"` |
| `slider` | `input[type=range].mb-slider` | `min`/`max`/`step`、`input` / `change` リスナー |
| `progress` | `div.mb-progress[role=progressbar]` + `.mb-progress-track > .mb-progress-bar` または `.mb-progress-spinner` | 不確定は CSS スピナー（回転アニメーション） |
| `image` | `img.mb-image` | `src` を解決、`alt=""`、`draggable=false` |
| `space` | `div.mb-space[aria-hidden=true]` | width/height |

- 各要素に `data-mb-component`, `data-mb-uid`, `data-mb-id` を付与（テスト・デバッグ用）。`radio` / `option` は `data-mb-component` と `data-mb-value` を持つ。
- 幅・高さ・余白・間隔・文字サイズ・グリッド列数のみインラインスタイルで反映。色・影・角丸などの装飾属性は持たない（見た目は `web/style.css` の Material Design 2 風テーマで統一）。
- 非表示は `hidden` 属性で切り替え（CSS で `display:none !important`）。
- `updateElement(node, patch)` は `value` と `visible` だけを対象要素に反映する。`value` は要素種別に応じて `.value` / `.checked` / `.textContent` / プログレスバー幅 / ラジオ選択 / セレクト選択へ反映。
- `mount` した DOM のルートは状態更新で差し替えない（部分更新のため要素の同一性が保たれる）。
- `UI.alert` は `document.body` に `.mb-dialog-backdrop` + `div.mb-dialog[role=alertdialog][aria-modal=true]`（タイトル・本文・OK ボタン）を追加する独自モーダル。OK ボタン、Enter、Escape で閉じ、フォーカスを OK に移す。連続呼び出しはキュー表示。`window.alert()` は使用しない。`destroy()` で開いているダイアログとキューを破棄する。
- `web/style.css` は Material Design 2 風の落ち着いたテーマ（プライマリー `#1976d2`、白サーフェス、4px 角丸、elevation 1/2/4/24 の控えめな影、Material 風ボタン・入力欄・スイッチ・チェックボックス・ラジオ・スライダー・セレクト・進捗・チップ・バッジ・ダイアログ）。
- `web/index.html` の右上に **Examples ▾** フローティングランチャーがあり、全 Example へ切り替えられる（現在の Example をハイライト）。

## 10. 未実装・未検証（Phase 4 以降 / 残課題）

- **Phase 4 Android Renderer**（Kotlin + Jetpack Compose、JNI での Wren VM 組み込み、実機テスト）: 未実装。
- **Phase 5 iOS Renderer**（SwiftUI、C ブリッジ、実機テスト）: 未実装。
- **no_std 環境**: 未実装（上記 1 節に調査メモのみ）。
- **Phase 6 拡張の残り**: 動的リスト生成、永続化、`Platform.*` API、画面遷移アニメーション・パラメータ渡し、画像以外のアセット管理は未実装。
- 埋め込み画面は UI ファイルのみを持ち、エントリーの `App` クラスのロジックと状態を共有する（埋め込み専用 Wren・独立状態は未対応）。
- Wren からの動的要素生成・削除は無し（固定ツリーに対する値変更・表示切替・画面遷移・埋め込みのみ）。
- 属性の動的変更（例: placeholder を後から変える）は未対応（Renderer は `attrs` パッチを拒否）。
- テキストのリッチ表現（子要素混在・インライン書式）は無し。
- HTTP は GET のみ。リクエストヘッダー指定、POST 等、キャンセル API は未実装。ブラウザの CORS ポリシーに従う。公開 API は外部サービスのため可用性は保証されない（timeapi.io のように断続的に 502 を返すサービスもあった）。
- 画像 `src` の存在確認は起動時に行わない（ブラウザの読み込み成否に委ねる）。
- wasm メモリ上限 16 MiB、初期 1 MiB。`UI.get` の戻り値は 32 KiB まで（超過はエラー）。
- ブラウザ検証は Linux 上の Chromium headless（Playwright）のみ。Safari / Firefox / モバイル実機は未検証。
- Wren ランタイムエラーの行番号は Wren が報告する失敗行（プリレードのラッパーを除くトップスタックフレーム）に基づく。

## 11. テストと検証結果

- 単体テスト: Node 22 の `node --test tests/*.test.mjs`、**85 件すべてパス**。
  - `parser.test.mjs` — 正常解析、終了タグ不一致、未閉鎖、属性構文、エンティティ、コメント、構造エラー
  - `validator.test.mjs` — 未定義コンポーネント/属性、属性値、id 重複、ルート/子規則
  - `state.test.mjs` — 定義/取得/更新、通知の抑制、購読解除、未定義・型不一致エラー
  - `events.test.mjs` — 登録/取得/重複防止/解除/クリア
  - `wren-engine.test.mjs` — 公式 Wren 0.4.0 wasm の読み込み、解釈、メソッド確認、呼び出し、UI API 転送、コンパイル/実行エラー、引数型エラー
  - `runtime.test.mjs` — counter / showcase / エラー例アプリの起動、部分更新、入力同期、show/hide、alert、log、画面遷移と状態保持、遷移失敗時の旧画面維持、未定義ハンドラ・構文エラー・実行時エラーの表示、manifest/ファイル欠落、Renderer 例外
  - `components.test.mjs` — 全新コンポーネントの検証・不正属性/子規則、型付き初期状態、文字列入力/textarea、checkbox/switch（真偽値）、radio-group/select、slider/progress（数値）、バッジ、未束縛要素の型検査、非値要素の拒否、show/hide、`on-change` ハンドラ検証、components Example の操作
  - `navigation.test.mjs` — navigation Example の埋め込み共有状態・イベント解除・履歴（main→details→settings→details→main）・再構築、`UI.back`/`UI.canBack` と空履歴エラー、遷移/戻り失敗時の旧画面・履歴維持、埋め込みの画面不明・ファイル欠落・ハンドラ欠落・id 重複・バインド型衝突・循環・深さ制限
  - `http.test.mjs` — `UI.back`/`UI.canBack`/`HTTP.get` の Wren 転送、1 引数コールバック、非同期成功（ローカル HTTP サーバー）、404/ネットワークエラーの `onError`、`onError` なしの `HTTP_ERROR` 報告、コールバック内エラーと `UI.navigate`、ハンドラ/スキーム検証、相対 URL 解決、`dispose` 後の無視、http-time Example の本番形式（整形 JSON）・ローカル形式パース
- ブラウザ E2E（Chromium headless + Playwright、`tests/e2e/browser_check.py`、全項目パス）:
  - 全画面ウィンドウ: `.app-root > .mb-window` がビューポート全体（例: 960×720、x=0、y=0）を覆うこと
  - ランチャー: **Examples ▾** を開閉でき、各 Example へのリンクと現在ページのハイライトがあること
  - Counter: `+`/`-` で Wren の `increment`/`decrement` が呼ばれ表示が更新されること、DOM ノードが差し替わらない（部分更新）こと、入力欄→`UI.get`→`UI.set` で挨拶が変わること
  - Showcase: `UI.show`/`UI.hide`、`UI.alert` が独自モーダル（`role="alertdialog"`・アプリ名タイトル・本文）として表示され、OK ボタン / Enter / Escape で閉じられること、`window.alert` が一度も使われないこと、`UI.navigate` での画面切替、状態保持、`UI.log`
  - Components: components Example の 23 種のコンポーネントが描画されること、入力と blur による `on-change`、チップ/バッジ、チェックボックス、スイッチ、ラジオ、セレクト、スライダー（input/change）、進捗バー幅 25% と不確定スピナー、show/hide、グリッド 3 列、フレーム 2 子の重ね、スクロール可能、区切り線
  - Dialog: 独自ダイアログの表示、連続アラート 2 件のキュー（Enter → 次、Escape → 閉じる）
  - Navigation & embed: 埋め込みウィンドウ（`.mb-window` 2 個、タイトル `Embedded widget`）、共有状態の双方向同期（widget→main / main→widget）、履歴（main→details→settings→details→main）、各遷移後の再構築と状態保持、破棄済み旧埋め込みボタンのクリックでハンドラが呼ばれないこと
  - HTTP time: ローカル `/api/time?timeZone=Asia/Tokyo` から取得して表示、公開 API `https://clockoftheworld.com/api/time/Asia/Tokyo` から実際に取得して現在時刻を表示（この環境の Chromium から成功を確認）
  - エラー表示: 構文エラー（`app/main.ui:3:40`）、未定義ハンドラ（`app/main.ui:3:17`）、実行時エラー（`app/main.wren:5` + 要素 + 原因 + スタック）、manifest 欠落
  - スクリーンショット: `docs/screenshots/`（`counter.png`, `showcase.png`, `showcase-dialog.png`, `showcase-settings.png`, `components.png`, `components-controls.png`, `dialog.png`, `navigation.png`, `navigation-details.png`, `http-time-local.png`, `http-time.png`, `error-parse.png`, `error-handler.png`, `error-runtime.png`）
- スクリーンショット取得環境: Chromium headless はシステムライブラリ不足のため、Debian trixie の必要ライブラリをワークスペース側に展開して `LD_LIBRARY_PATH` で読み込ませた。リポジトリ本体の動作には関係しない。
- 公開時間 API の検証メモ: `timeapi.io` は断続的に 502（CORS ヘッダー無し）を返してブラウザで失敗することを確認、`worldtimeapi.org` / `worldclockapi.com` はこの環境から到達不可。`clockoftheworld.com` は Chromium から繰り返し取得成功できたため採用した。
