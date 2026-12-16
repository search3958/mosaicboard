# mosaicboard

HTML 風の簡潔な UI 記述言語（`.ui`）と軽量組み込みスクリプト言語 **Wren** を組み合わせた、クロスプラットフォーム UI ランタイムです。
UI とロジックを完全に分離し、UI ツリーをネイティブな UI 要素へ描画します。

現在は **Web 向け実装（Phase 1〜3 + Web 拡張 + Material 3 Expressive）** を公開しています。

- UI パーサー / 検証 / UI ツリー生成
- 公式 Wren VM 0.4.0 を WebAssembly にビルドしてブラウザ上で実行（CDN・外部ネットワーク不要）
- 状態管理（Key-Value、文字列・数値・真偽値の型付きデータバインディング、対象要素のみの差分更新）
- イベント管理（一意性、未定義ハンドラ検出、Wren 実行エラー報告、画面切替・埋め込み破棄時の解除）
- Web Renderer（DOM 生成、部分更新、**全画面ウィンドウ**、**Material 3 Expressive**、**アプリ内モーダルダイアログ**）
- **ブランドカラー 1 色から派生する配色**（`#449966` が既定。`manifest.json` / `<window primary>` で変更）
- **コンテナ拡大遷移**（ボタン・リスト項目の矩形から画面が開き、戻るで逆再生）、ヘッダー戻るボタン、テキストフェード、show/hide の高さアニメーション、独自チェックボックス / ラジオ / スイッチ / プルダウン / タブ / アコーディオン / サイドバー / 拡張 FAB
- **全画面ウィンドウ**と **`<embed>` によるウィンドウ埋め込み**
- **画面遷移の履歴管理**（`UI.navigate` / `UI.back` / `UI.canBack`）
- **Android XML の主要コンポーネントに対応する UI 要素群**（下記一覧）
- **Wren からの非同期 HTTP リクエスト**（`HTTP.get`、コールバック連携、エラー通知）
- ファイル名・行・列・要素・原因付きのエラー報告とレベル付きログ

![Expressive example](docs/screenshots/expressive.png)

## クイックスタート

必要環境: Node.js 20+（テスト・静的サーバー用。npm 依存パッケージはありません）。

```sh
node tools/serve.mjs 8080
# ブラウザで http://127.0.0.1:8080/web/ を開く
```

`web/index.html` は `?app=` で任意のアプリを読み込みます。既定は `../examples/counter/manifest.json` です。
画面右上の **Examples ▾** メニュー（ランチャー）からも各 Example を切り替えられます。

```text
http://127.0.0.1:8080/web/?app=../examples/expressive/manifest.json
http://127.0.0.1:8080/web/?app=../examples/brand-theme/manifest.json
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
| `expressive` | **Material 3 Expressive の総合ショーケース**：タブ / リスト / アコーディオン / サイドバー / 拡張 FAB / 独自プルダウン / 写真付きカード / 独自チェック・ラジオ・スイッチ、コンテナ拡大遷移とヘッダー戻る、show/hide・テキストフェード |
| `brand-theme` | `manifest.json` の `theme.primary`（`#B24A00`）だけで全トーンが決まる配色のデモ |
| `counter` | カウンター、入力同期、クリックイベントの最小構成 |
| `components` | 全コンポーネントを実際に触って試せるショーケース（レイアウト・入力・選択・スライダー・進捗・グリッド・フレーム・スクロール・表示切替） |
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
└── manifest.json        # アプリ名・エントリーポイント・画面一覧・ランタイム設定・テーマのみ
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
  web-renderer.js       # DOM 生成・部分更新・独自ダイアログ・エラー表示・各ウィジェット
  theme.js              # ブランドカラーから Material 3 のトーンを導出（純粋関数）
  motion.js             # Web Animations API による遷移・展開・フェード・リップル
wren/
  bridge.c              # C ブリッジ（UI/HTTP foreign メソッド、mb_wren_* エクスポート）
  build.sh              # wasi-sdk による wasm ビルド
  vendor/wren/          # 公式 Wren 0.4.0 ソース（MIT、無改変）
  dist/mosaicboard-wren.wasm  # ビルド済み wasm（同梱）
web/
  index.html, app.js, style.css  # ブラウザ用シェル（Examples ▾ ランチャー付き）
examples/
  expressive/ brand-theme/ counter/ components/ navigation/ dialog/ http-time/ showcase/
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
| `window` | コンテナ（ルート専用） | `title`, `primary`, `back` | Web では標準で全画面。`primary` はこの画面だけのブランドカラー、`back` は `auto`（既定）/ `true` / `false` |
| `column` / `row` | コンテナ | `id`, `width`, `height`, `padding`, `spacing` | 縦 / 横配置 |
| `scroll` | コンテナ | `id`, `width`, `height`, `padding`, `spacing` | ScrollView。はみ出しをスクロール |
| `frame` | コンテナ | `id`, `width`, `height`, `padding` | FrameLayout。子要素を重ねて配置 |
| `card` | コンテナ | `id`, `width`, `height`, `padding`, `spacing` | CardView。直下に `image` を置くと**写真付きカード**（画像が端まで広がる） |
| `grid` | コンテナ | `id`, `width`, `height`, `padding`, `spacing`, `columns` | GridLayout。`columns` は正の整数（列数） |
| `divider` | リーフ | `id`, `width`, `height` | 区切り線 |
| `embed` | リーフ | `id`, `screen`（必須）, `width`, `height` | **別画面のウィンドウを埋め込む** |
| `space` | リーフ | `id`, `width`, `height` | 空白領域 |
| `text` | リーフ（テキスト可） | `id`, `bind`, `size`, `width`, `height` | テキスト表示。値が変わると短くフェードする |
| `badge` | リーフ（テキスト可） | `id`, `bind`, `size`, `width`, `height` | 小さなバッジ |
| `image` | リーフ | `id`, `src`（必須）, `width`, `height` | 画像 |
| `button` | リーフ（テキスト可） | `id`, `on-click`, `to`, `toggle`, `variant`, `size`, `width`, `height` | `variant` は `filled`（既定）/ `tonal` / `outlined` / `text`。`to="screen"` で遷移、`toggle="id"` で開閉 |
| `chip` | リーフ（テキスト可） | `id`, `on-click`, `size`, `width`, `height` | チップ（クリック可能） |
| `input` | リーフ | `id`, `bind`, `placeholder`, `size`, `width`, `height`, `on-change` | 1 行テキスト入力 |
| `textarea` | リーフ（テキスト可） | `id`, `bind`, `placeholder`, `rows`, `size`, `width`, `height`, `on-change` | 複数行入力（テキスト内容は初期値） |
| `checkbox` | リーフ（テキスト可） | `id`, `bind`, `checked`, `size`, `width`, `height`, `on-change` | 真偽値バインディング。独自描画＋チェックマーク描画アニメーション |
| `switch` | リーフ（テキスト可） | `id`, `bind`, `checked`, `size`, `width`, `height`, `on-change` | 真偽値バインディング。独自描画 |
| `radio-group` | コンテナ | `id`, `bind`, `width`, `height`, `padding`, `spacing`, `on-change` | 子は `radio` のみ |
| `radio` | リーフ（テキスト可） | `value`（必須）, `checked`, `size` | `radio-group` 専用。独自描画（内ドットのスプリング） |
| `slider` | リーフ | `id`, `bind`, `value`, `min`, `max`, `step`, `width`, `height`, `on-change` | SeekBar / Slider（数値バインディング） |
| `select` | コンテナ | `id`, `bind`, `size`, `width`, `height`, `on-change` | **独自 DOM のプルダウン**（M3 メニュー・キーボード操作）。子は `option` のみ |
| `option` | リーフ（テキスト可） | `value`（必須）, `selected` | `select` 専用 |
| `progress` | リーフ | `id`, `bind`, `value`, `max`, `indeterminate`, `width`, `height` | 数値進捗バー / 不確定スピナー |
| `list` | コンテナ | `id`, `width`, `height`, `padding` | 連結リスト。子は `list-item` のみ（角丸の連続グループ） |
| `list-item` | コンテナ（テキスト可） | `id`, `bind`, `on-click`, `to`, `toggle`, `size`, `width`, `height` | 行そのものがボタン・遷移起点・トグルになる。子要素は右端の trailing に並ぶ |
| `accordion` | コンテナ | `id`, `width`, `height`, `padding` | 子は `accordion-item` のみ |
| `accordion-item` | コンテナ | `id`, `bind`, `title`（必須）, `open`, `on-change` | 見出しクリックで高さが伸縮し中身がフェード。`open="true"` で初期展開 |
| `sidebar` | コンテナ | `id`, `bind`, `open`, `width`, `padding`, `spacing`, `on-change` | 画面横からスライドインするドロワー（スクリム付き）。`window` 直下に置く |
| `fab` | コンテナ（テキスト可） | `id`, `on-click`, `to`, `size`, `width`, `height` | 浮遊ボタン。`fab-action` を持つと**拡張 FAB**（クリックで展開） |
| `fab-action` | リーフ | `id`, `label`（必須）, `on-click`, `to` | 拡張 FAB のアクション項目 |
| `tabs` | コンテナ | `id`, `bind`, `size`, `width`, `on-change` | 子は `tab` のみ。アクティブインジケータがスライドする |
| `tab` | リーフ（テキスト可） | `value`（必須）, `panel` | `panel="id"` を書くと選択に応じてパネルを自動で開閉 |

- 寸法（`width`/`height`/`padding`/`spacing`/`size`）は非負の数値（px 相当）。CSS 相当の装飾属性は持ちません。
- `bind` の型はコンポーネントごとに決まっています: `text`/`badge`/`input`/`textarea`/`radio-group`/`select`/`list-item`/`tabs` は文字列、`checkbox`/`switch`/`accordion-item`/`sidebar` は真偽値、`slider`/`progress` は数値。同じ状態キーを異なる型で束縛するとエラーです。
- `checked` / `selected` / `indeterminate` / `open` は `"true"` / `"false"`、`columns` / `rows` は正の整数、`min`/`max`/`value`/`step` は数値（`min < max`、`step > 0`、`progress` の `max > 0`）。
- イベント属性は `on-click`（`button` / `chip` / `list-item` / `fab` / `fab-action`）と `on-change`（入力系・タブ・アコーディオン・サイドバー）。ハンドラは `App` クラスのメソッド名を指定します。
- ルートは `<window>` 1 つ。`id` の重複、未定義コンポーネント、未定義属性、リーフへの子要素、コンテナへの直接テキストはすべてエラーです（黙って無視しません）。
- コメント `<!-- … -->`、基本エンティティ（`&amp;` 等）、シングル/ダブルクォート属性に対応。

## テーマ（ブランドカラー）

配色は **ブランドカラー 1 色**から `renderer/web/theme.js` が Material 3 のトーンとして導出します。既定は **`#449966`** です。

```json
{
  "name": "Brand theme",
  "entry": { "ui": "app/main.ui", "wren": "app/main.wren" },
  "theme": { "primary": "#B24A00" }
}
```

- アプリ全体の色は `manifest.json` の `theme.primary` で指定します（未指定なら `#449966`）。
- 画面単位で変えたいときは `<window primary="#3A6DF0">` を書きます。この画面のトーンだけが切り替わり、他の画面は `theme.primary` のままです。
- 導出されるトークン: `primary` / `on-primary` / `primary-hover` / `primary-container` / `on-primary-container` / `surface` / `surface-container-*` / `background` / `on-surface` / `on-surface-variant` / `outline` / `outline-variant` / `error` など。CSS 変数（`--mb-*`）として要素に適用されます。
- **Primary は主役にだけ使います**：塗りのボタン、選択中のタブ、チェック済みのコントロール、FAB、フォーカスリング。補助的な操作は `variant="tonal"` / `outlined` / `text` や `chip` を使い、補助テキスト・アイコンは無彩色（`#5F5F5F` / `#6E6E6E`）のままにします。
- 角丸は大きめ（カード 28px、リスト / アコーディオン 24px、入力欄 16px、ボタン・チップはピル形状）、余白と階層で読みやすさを作ります。グラデーションやガラス風の装飾は使いません。

## モーション

すべて Web Animations API（`element.animate`）で実装し、`prefers-reduced-motion: reduce` の環境では即時反映に切り替わります。

| 動き | 内容 |
|---|---|
| **コンテナ拡大遷移（開く）** | 押されたボタン / リスト項目の矩形を起点に、左・上・幅・高さを補間して全画面ウィンドウへ拡大。背後はスクリムで暗転し、内容は遅れてフェードイン |
| **コンテナ拡大遷移（戻る）** | `UI.back()` とヘッダー戻るボタンで、現在の画面が元のボタン / リスト項目の矩形へ縮んでから切り替わる（逆再生） |
| **ヘッダー戻るボタン** | `<window back="auto">`（既定）は戻れるときだけ表示、`true` で常時、`false` で非表示 |
| **テキストフェード** | `text` / `button` / `chip` / `badge` / `list-item` の値が変わると短いフェード＋わずかな上方向の移動で差し替え |
| **show / hide** | `UI.show` / `UI.hide` で高さをアニメーションし、中身をフェード（アコーディオンの開閉、サイドバーの開閉も同じ仕組み） |
| **独自コントロール** | チェックボックスは枠の塗り＋SVG チェックマークのパス描画＋リップル、ラジオは内ドットのスプリング、スイッチはトラック色とノブ移動 |
| **プルダウン** | メニューが拡大しながら開き、項目はキーボード（↑↓ / Home / End / Enter / Escape / Tab）で選択可能 |
| **タブ** | アクティブインジケータが幅と位置を補間してスライド。`panel` 指定でパネルも自動開閉 |
| **拡張 FAB** | アクション項目がステガー付きで展開し、メインアイコンが 45° 回転。再度押すか Escape で閉じる |

```xml
<button to="details">Open details</button>
<list>
  <list-item id="row" to="details">この行から開く</list-item>
</list>

<window title="Details" back="auto">
  <column><text>戻るボタンで逆再生されます。</text></column>
</window>
```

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
}
```

`on-click="increment"` / `on-change="agreeChanged"` は `App` クラスの 0 引数メソッドを呼び出します。

### UI API

| API | 説明 |
|---|---|
| `UI.set(id, value)` | 要素（または状態キー）の値を変更。束縛された全要素へ差分反映 |
| `UI.get(id)` | 要素 / 状態の現在値を文字列で取得（数値は `"42"`、真偽値は `"true"` 等） |
| `UI.show(id)` / `UI.hide(id)` | 要素の表示 / 非表示。`accordion-item` / `sidebar` では開閉（高さ / スライド） |
| `UI.navigate(screen)` | `manifest.json` の `screens` にある画面へ遷移（履歴に積む） |
| `UI.back()` | 履歴の前の画面へ戻る。履歴が空なら `UI_HISTORY_EMPTY` エラー |
| `UI.canBack()` | 戻れる画面があるか（真偽値） |
| `UI.alert(message)` | **アプリ内モーダルダイアログ**を表示（ブラウザの `window.alert()` は使わない） |
| `UI.log(message)` | info ログ出力 |

- 束縛要素への `UI.set` は状態キーの型に従います（文字列・数値・真偽値）。未束縛要素でも型が決まっている要素（`checkbox`/`switch`/`accordion-item`/`sidebar` は真偽値、`slider`/`progress` は数値、それ以外は文字列）は対応する型の値を渡してください。
- `<button to="...">` / `<list-item to="...">` は Wren を介さず画面遷移します（`UI.navigate` と同じ履歴・遷移アニメーション）。`toggle="id"` は対象の `sidebar` / `accordion-item` を開閉し、その `on-change` も呼び出します。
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

### 画面遷移と履歴

- `manifest.json` の `"screens": { "settings": "app/settings.ui", ... }` に画面名 → UI ファイルを定義します（`main` はエントリー画面）。
- `UI.navigate(screen)` で遷移すると、現在の画面を履歴に積んで切り替えます（同じ画面へは積みません）。
- `UI.back()` は履歴から 1 つ戻ります（積みません）。`UI.canBack()` で戻れるかを判定できます。
- 遷移時は「取得 → パース → 検証 → ハンドラ検証 → 埋め込み読み込み → 実行時検証」がすべて成功してから、旧画面の DOM リスナー・イベント表・状態購読を破棄して新画面を再マウントします。失敗時は旧画面と履歴を維持します。
- `App` インスタンスと状態キーの値は画面間で保持されます。同じ状態キーを束縛する要素は既存の値を引き継ぎます。
- 遷移アニメーションの起点は、遷移を起こした要素（ボタン / リスト項目 / FAB アクション）の矩形です。Wren のハンドラから `UI.navigate` を呼んだ場合も、そのクリック時の矩形が使われます。

### ウィンドウ埋め込み（`<embed>`）

`<embed id="widgetEmbed" screen="widget"/>` と書くと、`manifest.json` の `screens` で定義した別画面の `<window>` を現在の画面内に埋め込んで描画します。

- 埋め込まれた画面の要素も `id` 索引・状態バインディング・イベント登録の対象になります（`UI.show`/`UI.hide`/`UI.get`/`UI.set` も通常どおり動作）。
- 埋め込み先のイベントハンドラは同じ `App` クラスのメソッドです。状態は共有されます。
- 画面遷移や `dispose` で埋め込み先の DOM リスナー・イベント登録・状態購読もまとめて解除されます。
- ループ（`UI_EMBED_CYCLE`）、深すぎる入れ子（最大 5 段、`UI_EMBED_DEPTH`）、存在しない画面 / ファイル、`id` の重複、バインド型の衝突はすべてエラーになります。

### 独自ダイアログ（`UI.alert`）

`UI.alert(message)` はブラウザの `window.alert()` を使わず、Web Renderer 内のモーダルダイアログ（`role="alertdialog"`、タイトルはアプリ名）を表示します。OK ボタン、Enter、Escape で閉じられ、連続して呼ばれた場合は順にキュー表示されます。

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
  "theme": { "primary": "#449966" },
  "runtime": {
    "logLevel": "info",
    "appClass": "App"
  }
}
```

`name` と `entry.ui` / `entry.wren` は必須。`theme.primary` は `#RGB` / `#RRGGBB` のみ。未知のフィールドは `MANIFEST_INVALID` で拒否（画面構造やロジックは書けません）。パスは manifest.json からの相対パスです。

## 品質・テスト

```sh
node --test tests/*.test.mjs      # 単体テスト（103 件）
python3 tests/e2e/browser_check.py  # ブラウザ E2E（要 Playwright + Chromium、任意）
```

`tests/e2e/browser_check.py` は Node サーバーを自分で起動し、全 Example を Chromium headless で確認して `docs/screenshots/` にスクリーンショットを保存します。環境変数 `NODE_BIN`、`CHROME_EXECUTABLE`、`LD_LIBRARY_PATH` で実行環境を指定できます（`SKIP_PUBLIC_HTTP=1` で公開 API 通信を省略）。

- 単体テスト: **103/103 パス**（Node 22.14.0）
  - `parser.test.mjs` — 正常解析、終了タグ不一致、未閉鎖、属性構文、エンティティ、コメント、構造エラー
  - `validator.test.mjs` — 未定義コンポーネント/属性、属性値、id 重複、ルート/子規則、全新コンポーネントの検証
  - `state.test.mjs` — 定義/取得/更新、通知の抑制、購読解除、未定義・型不一致エラー
  - `events.test.mjs` — 登録/取得/重複防止/解除/クリア
  - `wren-engine.test.mjs` — 公式 Wren 0.4.0 wasm、解釈、メソッド確認、呼び出し、UI API 転送、エラー処理
  - `runtime.test.mjs` — counter / showcase / エラー例、部分更新、入力同期、show/hide、alert、log、画面遷移、エラー報告
  - `components.test.mjs` — 既存コンポーネントの検証・型付きバインディング・両方向更新・`on-change`・未対応属性/子規則
  - `navigation.test.mjs` — 履歴、`UI.back`/`UI.canBack`、埋め込み共有状態・イベント解除、失敗時の旧画面維持、埋め込みエラー
  - `http.test.mjs` — `HTTP.get` の非同期成功/エラーコールバック、エラー報告、ハンドラ/URL 検証、破棄後の無視
  - `expressive.test.mjs` — **新コンポーネントの検証**（親子規則・必須属性・`to`/`toggle`/`panel`/`primary`/`back`/`variant`/`open`）、`theme` の manifest 検証、初期状態、サイドバーのトグルと bound state、アコーディオンの開閉と `on-change`、`list-item`/`button` からの遷移と `UI.back`、タブの値と `on-change`、存在しない toggle 先・遷移先のエラー報告、expressive / brand-theme Example の起動と操作
  - `theme.test.mjs` — **ブランドカラー**のパース・トーン導出・別 primary での配色差・コントラスト・CSS 変数の網羅
- ブラウザ実動確認（Chromium headless + Playwright、全項目パス）
  - 全画面ウィンドウ: `.app-root > .mb-window` がビューポート全体（960×720, x=0, y=0）を覆う
  - Examples ▾ ランチャー: 11 本の Example へのリンクと現在ページのハイライト
  - Counter: 部分更新で DOM ノードが差し替わらない、入力同期、テキスト変更時のフェード
  - Showcase: show/hide（高さアニメーション）、独自ダイアログ（`window.alert` は一度も呼ばれない、OK / Enter / Escape）、画面遷移と状態保持、ロゴ読み込み
  - Components: 全コンポーネントの存在と操作（入力・on-change、チップ/バッジ、独自チェックボックス、スイッチ、ラジオ、**独自プルダウン**（ネイティブ `<select>` が存在しないこと・メニュー項目・マウス/キーボード選択）、スライダー、進捗バー/不確定スピナー、show/hide、グリッド 3 列、フレーム重ね、スクロール、区切り線）
  - Dialog: 独自モーダルのタイトル/本文、連続アラートのキュー（Enter / Escape）
  - Navigation & embed: 埋め込みウィンドウ、共有状態の双方向同期、履歴（main→details→settings→details→main）、戻った後の再構築と状態保持、破棄した旧埋め込みボタンのリスナー解除
  - HTTP time: ローカル `/api/time` と公開 API `clockoftheworld.com` から取得して表示
  - エラー表示: 構文エラー、未定義ハンドラ、実行時エラー、manifest 欠落
  - **Expressive**: ブランドカラー `#449966` と補助グレー `#5F5F5F` の適用、新コンポーネント 16 種の描画、写真付きカード（画像がカード幅いっぱい・`object-fit: cover`・角丸 28px）、タブ（インジケータが移動・aria-selected・`panel` の自動開閉）、リスト（行クリック・連結 0px ギャップ・角丸 24px）、アコーディオン（高さの途中値→開き切る・再折りたたみ）、**コンテナ拡大遷移**（ボタン起点 / リスト項目起点 / ヘッダー戻るの逆再生を、実行中の WAAPI キーフレームの始点・終点と途中のバウンディングで検証）、**`<window primary>` による配色上書き**（`#3A6DF0`）と戻った後の `#449966` 復帰、サイドバー（スライド・スクリム・Escape・`aria-hidden`・状態同期）、拡張 FAB（3 アクション・ステガー・実行後に閉じる）、独自プルダウン（4 項目・アニメーション・キーボード / マウス / Escape）、独自チェックボックス（`mb-checkbox-on`・パス描画・リップル）、ラジオ、スイッチ、show/hide の高さアニメーション
  - **Brand theme**: `manifest.json` の `theme.primary`（`#B24A00`）がボタン・タブ・チェック・FAB に反映され、トーンが既定と異なること
  - **Reduced motion**: `prefers-reduced-motion: reduce` のコンテキストではアニメーションが 0 件になり、遷移・show/hide が即時反映されること
- スクリーンショット（`docs/screenshots/`）:
  `expressive.png`, `expressive-motion.png`, `expressive-controls.png`, `expressive-details.png`, `expressive-accordion.png`, `expressive-sidebar.png`, `expressive-fab.png`, `expressive-select.png`, `brand-theme.png`, `counter.png`, `showcase.png`, `showcase-dialog.png`, `showcase-settings.png`, `components.png`, `components-controls.png`, `dialog.png`, `navigation.png`, `navigation-details.png`, `http-time-local.png`, `http-time.png`, `error-parse.png`, `error-handler.png`, `error-runtime.png`

![Expressive controls](docs/screenshots/expressive-controls.png)

![Container transform target](docs/screenshots/expressive-details.png)

![Brand theme](docs/screenshots/brand-theme.png)

![Navigation & embed](docs/screenshots/navigation.png)

![Custom alert dialog](docs/screenshots/dialog.png)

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

- **未実装**: Android Renderer（Kotlin/Compose + JNI）、iOS Renderer（SwiftUI + C ブリッジ）、no_std 環境、永続化、`Platform.*` API、動的リスト生成、画面遷移パラメータ渡し、埋め込み画面専用の Wren ロジック（埋め込み先はエントリーと同じ `App` クラスを共有）。
- 通常の状態更新では全再構築しません（全画面の再構築は画面遷移時のみ）。
- Wren からの動的要素生成・削除、属性の動的変更、リッチテキスト、画像アセットの存在確認は未対応です。
- アニメーションは Web Renderer のみの実装です（他プラットフォームの Renderer は未実装）。`prefers-reduced-motion: reduce` では即時反映になります。
- 遷移アニメーションの戻り先は、遷移元画面の再マウント後のスクロール位置を復元しません（記録した矩形へ縮みます）。画面ごとのスクロール位置保持は未実装です。
- `<tab panel="...">` のパネル開閉は Renderer が行うため、同じパネルを Wren の `UI.show` / `UI.hide` と併用しないでください。
- `sidebar` / `fab` は `<window>` 直下に置く前提です（`sidebar` は window 全体に重なり、`fab` は右下に固定されます）。
- HTTP は GET のみ（ヘッダー指定・POST・リクエストキャンセル API は未実装）。ブラウザの CORS ポリシーに従います。
- ブラウザ検証は Linux 上の Chromium headless のみ。Safari / Firefox / モバイル実機は未検証です（`inert` 属性・WAAPI の挙動差は未確認）。

詳細は [docs/design-notes.md](docs/design-notes.md) を参照してください。

## ライセンス

MIT（[LICENSE](LICENSE)）。`wren/vendor/wren` は公式 Wren（MIT）を同梱しています。
