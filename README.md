# mosaicboard

HTML 風の簡潔な UI 記述言語（`.ui`）と軽量組み込みスクリプト言語 **Wren** を組み合わせた、クロスプラットフォーム UI ランタイムです。
UI とロジックを完全に分離し、UI ツリーをネイティブな UI 要素へ描画します。

現在は **Web 向け実装（Phase 1〜3 + Web 拡張）** を公開しています。

- UI パーサー / 検証 / UI ツリー生成
- 公式 Wren VM 0.4.0 を WebAssembly にビルドしてブラウザ上で実行（CDN・外部ネットワーク不要）
- 状態管理（Key-Value、文字列・数値・真偽値の型付きデータバインディング、対象要素のみの差分更新）
- イベント管理（一意性、未定義ハンドラ検出、Wren 実行エラー報告、画面切替・埋め込み破棄時の解除）
- Web Renderer（DOM 生成、部分更新、**全画面ウィンドウ**、**Material Design 2 風の質素な見た目**、**アプリ内モーダルダイアログ**）
- **全画面ウィンドウ**と **`<embed>` によるウィンドウ埋め込み**
- **画面遷移の履歴管理**（`UI.navigate` / `UI.back` / `UI.canBack`）
- **Android XML の主要コンポーネントに対応する UI 要素群**（下記一覧）
- **Wren からの非同期 HTTP リクエスト**（`HTTP.get`、コールバック連携、エラー通知）
- ファイル名・行・列・要素・原因付きのエラー報告とレベル付きログ

![Components example](docs/screenshots/components.png)

## クイックスタート

必要環境: Node.js 20+（テスト・静的サーバー用。npm 依存パッケージはありません）。

```sh
node tools/serve.mjs 8080
# ブラウザで http://127.0.0.1:8080/web/ を開く
```

`web/index.html` は `?app=` で任意のアプリを読み込みます。既定は `../examples/counter/manifest.json` です。
画面右上の **Examples ▾** メニュー（ランチャー）からも各 Example を切り替えられます。

```text
http://127.0.0.1:8080/web/?app=../examples/counter/manifest.json
http://127.0.0.1:8080/web/?app=../examples/components/manifest.json
http://127.0.0.1:8080/web/?app=../examples/navigation/manifest.json
http://127.0.0.1:8080/web/?app=../examples/dialog/manifest.json
http://127.0.0.1:8080/web/?app=../examples/http-time/manifest.json
http://127.0.0.1:8080/web/?app=../examples/showcase/manifest.json
http://127.0.0.1:8080/web/?app=../examples/errors/parse-error/manifest.json
http://127.0.0.1:8080/web/?app=../examples/errors/undefined-handler/manifest.json
http://127.0.0.1:8080/web/?app=../examples/errors/runtime-error/manifest.json
```

### Example 一覧

| Example | 内容 |
|---|---|
| `counter` | カウンター、入力同期、クリックイベントの最小構成 |
| `components` | **全コンポーネントを実際に触って試せるショーケース**（レイアウト・入力・選択・スライダー・進捗・グリッド・フレーム・スクロール・表示切替） |
| `navigation` | 複数画面の遷移、`UI.back()` / `UI.canBack()` の履歴、**`<embed>` によるウィンドウ埋め込み**と共有状態 |
| `dialog` | `UI.alert` の独自モーダルダイアログ（OK ボタン / Enter / Escape、連続アラートのキュー） |
| `http-time` | `HTTP.get` でローカル擬似時間 API と公開時間 API から現在時刻を取得・表示 |
| `showcase` | 画像・show/hide・alert・log・画面遷移の基本ショーケース |
| `errors/*` | 構文エラー・未定義ハンドラ・実行時エラーの表示確認用 |

## ファイル構成

```text
MyApplication/
├── app/
│   ├── main.ui          # 画面構造（UI 言語）
│   ├── main.wren        # ロジック（Wren）
│   └── assets/          # 画像など静的ファイル
└── manifest.json        # アプリ名・エントリーポイント・画面一覧・ランタイム設定のみ
```

このリポジトリの構成:

```text
core/                   # プラットフォーム非依存 JS コア（DOM 非依存）
  parser.js             # UI パーサー（AST / UI ツリー生成、行・列付きエラー）
  validator.js          # コンポーネント / 属性 / ツリー規則の検証
  state.js              # Key-Value 状態管理・型検査・購読通知
  events.js             # イベント表（一意性・解除。要素オブジェクト単位で管理）
  http.js               # Wren HTTP.get 用の最小 fetch クライアント
  wren-engine.js        # Wren VM (wasm) とのブリッジ
  runtime.js            # 読み込み・起動・状態・イベント・画面遷移・埋め込み・Renderer 接続
  loader.js / errors.js / logger.js
renderer/web/
  web-renderer.js       # DOM 生成・部分更新・独自ダイアログ・エラー表示
wren/
  bridge.c              # C ブリッジ（UI/HTTP foreign メソッド、mb_wren_* エクスポート）
  build.sh              # wasi-sdk による wasm ビルド
  vendor/wren/          # 公式 Wren 0.4.0 ソース（MIT、無改変）
  dist/mosaicboard-wren.wasm  # ビルド済み wasm（同梱）
web/
  index.html, app.js, style.css  # ブラウザ用シェル（Examples ▾ ランチャー付き）
examples/
  counter/ components/ navigation/ dialog/ http-time/ showcase/
  errors/               # エラー表示確認用（構文・未定義ハンドラ・実行時）
tests/                  # Node 単体テスト、Playwright ブラウザ確認スクリプト
docs/
  design-notes.md       # 設計メモ（調査・判断・未実装・テスト結果）
  screenshots/          # 実動確認スクリーンショット
tools/serve.mjs         # 静的サーバー + ローカル擬似時間 API (/api/time)
```

## UI 言語

```xml
<window title="Counter">
    <column padding="4" spacing="8">
        <text id="count" bind="count" size="20">0</text>
        <row>
            <button id="plus" on-click="increment">+</button>
            <button id="minus" on-click="decrement">-</button>
        </row>
        <input id="username" bind="username" placeholder="Name"/>
        <text id="greeting" bind="greeting">Hello!</text>
        <button id="greet" on-click="greet">Greet</button>
    </column>
</window>
```

### コンポーネント一覧

| コンポーネント | 種類 | 主な属性 | 備考 |
|---|---|---|---|
| `window` | コンテナ（ルート専用） | `title` | Web では標準で全画面（ビューポート全体）に広がる |
| `column` / `row` | コンテナ | `id`, `width`, `height`, `padding`, `spacing` | 縦 / 横配置 |
| `scroll` | コンテナ | `id`, `width`, `height`, `padding`, `spacing` | ScrollView。はみ出しをスクロール |
| `frame` | コンテナ | `id`, `width`, `height`, `padding` | FrameLayout。子要素を重ねて配置 |
| `card` | コンテナ | `id`, `width`, `height`, `padding`, `spacing` | CardView。控えめな影のサーフェス |
| `grid` | コンテナ | `id`, `width`, `height`, `padding`, `spacing`, `columns` | GridLayout。`columns` は正の整数（列数） |
| `divider` | リーフ | `id`, `width`, `height` | 区切り線 |
| `embed` | リーフ | `id`, `screen`（必須）, `width`, `height` | **別画面のウィンドウを埋め込む**（下記） |
| `space` | リーフ | `id`, `width`, `height` | 空白領域 |
| `text` | リーフ（テキスト可） | `id`, `bind`, `size`, `width`, `height` | テキスト表示 |
| `badge` | リーフ（テキスト可） | `id`, `bind`, `size`, `width`, `height` | 小さなバッジ |
| `image` | リーフ | `id`, `src`（必須）, `width`, `height` | 画像 |
| `button` | リーフ（テキスト可） | `id`, `on-click`, `size`, `width`, `height` | ボタン |
| `chip` | リーフ（テキスト可） | `id`, `on-click`, `size`, `width`, `height` | チップ（クリック可能） |
| `input` | リーフ | `id`, `bind`, `placeholder`, `size`, `width`, `height`, `on-change` | 1 行テキスト入力 |
| `textarea` | リーフ（テキスト可） | `id`, `bind`, `placeholder`, `rows`, `size`, `width`, `height`, `on-change` | 複数行入力（テキスト内容は初期値） |
| `checkbox` | リーフ（テキスト可） | `id`, `bind`, `checked`, `size`, `width`, `height`, `on-change` | 真偽値バインディング |
| `switch` | リーフ（テキスト可） | `id`, `bind`, `checked`, `size`, `width`, `height`, `on-change` | 真偽値バインディング |
| `radio-group` | コンテナ | `id`, `bind`, `width`, `height`, `padding`, `spacing`, `on-change` | 子は `radio` のみ |
| `radio` | リーフ（テキスト可） | `value`（必須）, `checked`, `size` | `radio-group` 専用 |
| `slider` | リーフ | `id`, `bind`, `value`, `min`, `max`, `step`, `width`, `height`, `on-change` | SeekBar / Slider（数値バインディング） |
| `select` | コンテナ | `id`, `bind`, `size`, `width`, `height`, `on-change` | Spinner。子は `option` のみ |
| `option` | リーフ（テキスト可） | `value`（必須）, `selected` | `select` 専用 |
| `progress` | リーフ | `id`, `bind`, `value`, `max`, `indeterminate`, `width`, `height` | 数値進捗バー / 不確定スピナー |

- 寸法（`width`/`height`/`padding`/`spacing`/`size`）は非負の数値（px 相当）。CSS 相当の装飾属性は持ちません。
- `bind` の型はコンポーネントごとに決まっています: `text`/`badge`/`input`/`textarea`/`radio-group`/`select` は文字列、`checkbox`/`switch` は真偽値、`slider`/`progress` は数値。同じ状態キーを異なる型で束縛するとエラーです。
- `checked` / `selected` / `indeterminate` は `"true"` / `"false"`、`columns` / `rows` は正の整数、`min`/`max`/`value`/`step` は数値（`min < max`、`step > 0`、`progress` の `max > 0`）。
- イベント属性は `on-click`（`button` / `chip`）と `on-change`（入力系）。ハンドラは `App` クラスのメソッド名を指定します。
- ルートは `<window>` 1 つ。`id` の重複、未定義コンポーネント、未定義属性、リーフへの子要素、コンテナへの直接テキストはすべてエラーです（黙って無視しません）。
- コメント `<!-- … -->`、基本エンティティ（`&amp;` 等）、シングル/ダブルクォート属性に対応。

## Wren プログラム

```wren
class App {
  construct new() {
    _count = 0
  }

  increment() {
    _count = _count + 1
    UI.set("count", _count.toString)
  }

  decrement() {
    _count = _count - 1
    UI.set("count", _count.toString)
  }
}
```

`on-click="increment"` / `on-change="agreeChanged"` は `App` クラスの 0 引数メソッドを呼び出します。

### UI API

| API | 説明 |
|---|---|
| `UI.set(id, value)` | 要素（または状態キー）の値を変更。束縛された全要素へ差分反映 |
| `UI.get(id)` | 要素 / 状態の現在値を文字列で取得（数値は `"42"`、真偽値は `"true"` 等） |
| `UI.show(id)` / `UI.hide(id)` | 要素の表示 / 非表示 |
| `UI.navigate(screen)` | `manifest.json` の `screens` にある画面へ遷移（履歴に積む） |
| `UI.back()` | 履歴の前の画面へ戻る。履歴が空なら `UI_HISTORY_EMPTY` エラー |
| `UI.canBack()` | 戻れる画面があるか（真偽値） |
| `UI.alert(message)` | **アプリ内モーダルダイアログ**を表示（ブラウザの `window.alert()` は使わない） |
| `UI.log(message)` | info ログ出力 |

- 束縛要素への `UI.set` は状態キーの型に従います（文字列・数値・真偽値）。未束縛要素でも型が決まっている要素（`checkbox`/`switch` は真偽値、`slider`/`progress` は数値、それ以外は文字列）は対応する型の値を渡してください。
- エラーは握りつぶさず、Wren の行番号・要素・原因付きでログとエラーパネルに表示されます。

### HTTP API（Wren）

```wren
HTTP.get(url, onSuccess)
HTTP.get(url, onSuccess, onError)
```

- 非同期 GET。成功時は `App` クラスの 1 引数メソッド `onSuccess(body)` をレスポンス本文（文字列）で呼び出します。
- 失敗時（HTTP 4xx/5xx・ネットワークエラー・タイムアウト 15 秒）は `onError(message)` を理由文字列で呼び出します。`onError` を省略した場合はランタイムのエラーパネルに `HTTP_ERROR` として報告されます。
- コールバック名は `App` のメソッドとして存在する必要があり、無い場合は `HTTP.get` 呼び出し時点で Wren エラーになります。
- `http://` / `https://` の絶対 URL のほか、`manifest.json` からの相対 URL も解決されます（例: `../../api/time?timeZone=Asia/Tokyo`）。
- レスポンス完了前に画面遷移や `dispose` が起きても安全に処理されます（破棄後のコールバックは無視）。
- 公開時間 API の例: `https://clockoftheworld.com/api/time/Asia/Tokyo`（キー不要・CORS `*` をブラウザで確認済み）。ローカルテスト用に `tools/serve.mjs` が `GET /api/time?timeZone=Asia/Tokyo` を提供します。

```wren
class App {
  construct new() {
    UI.set("status", "Ready")
  }
  fetchTime() {
    HTTP.get("https://clockoftheworld.com/api/time/Asia/Tokyo", "onTime", "onError")
  }
  onTime(body) {
    UI.set("status", "OK: " + body)
  }
  onError(message) {
    UI.set("status", "Error: " + message)
  }
}
```

### 画面遷移と履歴

- `manifest.json` の `"screens": { "settings": "app/settings.ui", ... }` に画面名 → UI ファイルを定義します（`main` はエントリー画面）。
- `UI.navigate(screen)` で遷移すると、現在の画面を履歴に積んで切り替えます（同じ画面へは積みません）。
- `UI.back()` は履歴から 1 つ戻ります（積みません）。`UI.canBack()` で戻れるかを判定できます。
- 遷移時は「取得 → パース → 検証 → ハンドラ検証 → 埋め込み読み込み → 実行時検証」がすべて成功してから、旧画面の DOM リスナー・イベント表・状態購読を破棄して新画面を再マウントします。失敗時は旧画面と履歴を維持します。
- `App` インスタンスと状態キーの値は画面間で保持されます。同じ状態キーを束縛する要素は既存の値を引き継ぎます。

### ウィンドウ埋め込み（`<embed>`）

`<embed id="widgetEmbed" screen="widget"/>` と書くと、`manifest.json` の `screens` で定義した別画面の `<window>` を現在の画面内に埋め込んで描画します。

- 埋め込まれた画面の要素も `id` 索引・状態バインディング・イベント登録の対象になります（`UI.show`/`UI.hide`/`UI.get`/`UI.set` も通常どおり動作）。
- 埋め込み先のイベントハンドラは同じ `App` クラスのメソッドです。状態は共有されます。
- 画面遷移や `dispose` で埋め込み先の DOM リスナー・イベント登録・状態購読もまとめて解除されます。
- ループ（`UI_EMBED_CYCLE`）、深すぎる入れ子（最大 5 段、`UI_EMBED_DEPTH`）、存在しない画面 / ファイル、`id` の重複、バインド型の衝突はすべてエラーになります。

### 独自ダイアログ（`UI.alert`）

`UI.alert(message)` はブラウザの `window.alert()` を使わず、Web Renderer 内のモーダルダイアログ（`role="alertdialog"`、タイトルはアプリ名）を表示します。OK ボタン、Enter、Escape で閉じられ、連続して呼ばれた場合は順にキュー表示されます。

### スタイル（Material Design 2 風）

過度な装飾はせず、質素でクリーンな Material Design 2 風の見た目に整えています: 落ち着いたプライマリーカラー（`#1976d2`）、白いサーフェス、控えめな elevation シャドウ、4px の角丸、適切な余白、Material 風のボタン・入力欄・スイッチ・チェックボックス・ラジオ・スライダー・セレクト・進捗バー・チップ・バッジ・ダイアログ。UI 言語に色や影の属性はありません。

## manifest.json

```json
{
  "name": "Showcase",
  "version": "1.0.0",
  "description": "…（任意）",
  "entry": { "ui": "app/main.ui", "wren": "app/main.wren" },
  "screens": {
    "settings": "app/settings.ui",
    "widget": "app/widget.ui"
  },
  "runtime": {
    "logLevel": "info",
    "appClass": "App"
  }
}
```

`name` と `entry.ui` / `entry.wren` は必須。未知のフィールドは `MANIFEST_INVALID` で拒否（画面構造やロジックは書けません）。パスは manifest.json からの相対パスです。

## 品質・テスト

```sh
node --test tests/*.test.mjs      # 単体テスト（85 件）
python3 tests/e2e/browser_check.py  # ブラウザ E2E（要 Playwright + Chromium、任意）
```

`tests/e2e/browser_check.py` は Node サーバーを自分で起動し、全 Example を Chromium headless で確認して `docs/screenshots/` にスクリーンショットを保存します。環境変数 `NODE_BIN`、`CHROME_EXECUTABLE`、`LD_LIBRARY_PATH` で実行環境を指定できます（`SKIP_PUBLIC_HTTP=1` で公開 API 通信を省略）。

- 単体テスト: **85/85 パス**（Node 22.14.0）
  - `parser.test.mjs` — 正常解析、終了タグ不一致、未閉鎖、属性構文、エンティティ、コメント、構造エラー
  - `validator.test.mjs` — 未定義コンポーネント/属性、属性値、id 重複、ルート/子規則、全新コンポーネントの検証
  - `state.test.mjs` — 定義/取得/更新、通知の抑制、購読解除、未定義・型不一致エラー
  - `events.test.mjs` — 登録/取得/重複防止/解除/クリア
  - `wren-engine.test.mjs` — 公式 Wren 0.4.0 wasm、解釈、メソッド確認、呼び出し、UI API 転送、エラー処理
  - `runtime.test.mjs` — counter / showcase / エラー例、部分更新、入力同期、show/hide、alert、log、画面遷移、エラー報告
  - `components.test.mjs` — 新コンポーネントの検証・型付きバインディング・両方向更新・`on-change`・未対応属性/子規則・components Example
  - `navigation.test.mjs` — 履歴、`UI.back`/`UI.canBack`、埋め込み共有状態・イベント解除、失敗時の旧画面維持、埋め込みエラー（画面不明・ファイル欠落・ハンドラ欠落・id 重複・型衝突・循環・深さ制限）
  - `http.test.mjs` — `HTTP.get` の非同期成功/エラーコールバック、エラー報告、コールバック内エラーと遷移、ハンドラ/URL 検証、相対 URL、破棄後の無視、http-time Example のパース
- ブラウザ実動確認（Chromium headless + Playwright、全項目パス）
  - 全画面ウィンドウ: `.mb-window` がビューポート全体（960×720, x=0, y=0）を覆う
  - Examples ▾ ランチャーから各 Example へ切り替えられる
  - Counter: 部分更新で DOM ノードが差し替わらない、入力同期
  - Showcase: show/hide、独自ダイアログ（`window.alert` は一度も呼ばれない、OK ボタン / Enter / Escape で閉じる）、画面遷移と状態保持、ロゴ読み込み
  - Components: 全コンポーネントの存在と操作（入力・on-change、チップ/バッジ、チェックボックス、スイッチ、ラジオ、セレクト、スライダー、進捗バー/不確定スピナー、show/hide、グリッド 3 列、フレーム重ね、スクロール、区切り線）
  - Dialog: 独自モーダルのタイトル/本文、連続アラートのキュー（Enter / Escape）
  - Navigation & embed: 埋め込みウィンドウ（`.mb-window` 2 つ）、共有状態の双方向同期、履歴（main→details→settings→details→main）、戻った後の再構築と状態保持、破棄した旧埋め込みボタンのリスナー解除
  - HTTP time: ローカル `/api/time` 取得・表示、公開 API `clockoftheworld.com` から取得した現在時刻の表示（ブラウザから実取得に成功）
  - エラー表示: 構文エラー、未定義ハンドラ、実行時エラー、manifest 欠落
- スクリーンショット（`docs/screenshots/`）:
  `counter.png`, `showcase.png`, `showcase-dialog.png`, `showcase-settings.png`, `components.png`, `components-controls.png`, `dialog.png`, `navigation.png`, `navigation-details.png`, `http-time-local.png`, `http-time.png`, `error-parse.png`, `error-handler.png`, `error-runtime.png`

![Navigation & embed](docs/screenshots/navigation.png)

![Custom alert dialog](docs/screenshots/dialog.png)

![HTTP time](docs/screenshots/http-time.png)

## Wren (WebAssembly) のビルド

同梱の `wren/dist/mosaicboard-wren.wasm` は公式 Wren 0.4.0 を wasi-sdk でビルドしたものです。
`UI.back` / `UI.canBack` / `HTTP.get` に対応するため、ブリッジは `mb_host_http` import、`mb_wren_call_string` / `mb_wren_has_app_method` export を持ちます。
再ビルドする場合:

```sh
WASI_SDK_PATH=/path/to/wasi-sdk sh wren/build.sh
```

詳細（Wren のライセンス・依存・移植性、ビルドフラグ、wasm の import/export、NativeLayout の調査結果）は
[wren/README.md](wren/README.md) と [docs/design-notes.md](docs/design-notes.md) を参照してください。

## 実装範囲と未実装

- **未実装**: Android Renderer（Kotlin/Compose + JNI）、iOS Renderer（SwiftUI + C ブリッジ）、no_std 環境、永続化、`Platform.*` API、動的リスト生成、画面遷移アニメーション・パラメータ渡し、埋め込み画面専用の Wren ロジック（埋め込み先はエントリーと同じ `App` クラスを共有）。
- 通常の状態更新では全再構築しません（全画面の再構築は画面遷移時のみ）。
- Wren からの動的要素生成・削除、属性の動的変更、リッチテキスト、画像アセットの存在確認は未対応です。
- HTTP は GET のみ（ヘッダー指定・POST・リクエストキャンセル API は未実装）。ブラウザの CORS ポリシーに従います。
- ブラウザ検証は Linux 上の Chromium headless のみ。Safari / Firefox / モバイル実機は未検証です。

詳細は [docs/design-notes.md](docs/design-notes.md) を参照してください。

## ライセンス

MIT（[LICENSE](LICENSE)）。`wren/vendor/wren` は公式 Wren（MIT）を同梱しています。
