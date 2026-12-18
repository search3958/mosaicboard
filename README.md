# mosaicboard

HTML 風の簡潔な UI 記述言語（`.ui`）と軽量組み込みスクリプト言語 **Wren** を組み合わせた、クロスプラットフォーム UI ランタイムです。
UI とロジックを完全に分離し、UI ツリーをネイティブな UI 要素へ描画します。

現在は **Web 向け実装（Phase 1〜3 + Web 拡張 + Material 3 Expressive + 大型拡張）** と
**Android 向け実装（Jetpack Compose ホスト、Wren は WebAssembly のまま実行）** を公開しています。

- UI パーサー / 検証 / UI ツリー生成
- 公式 Wren VM 0.4.0 を WebAssembly にビルドしてブラウザ上で実行（CDN・外部ネットワーク不要）
- 状態管理（Key-Value、文字列・数値・真偽値の型付きデータバインディング、対象要素のみの差分更新）
- イベント管理（一意性、未定義ハンドラ検出、Wren 実行エラー報告、画面切替・埋め込み破棄時の解除）
- Web Renderer（DOM 生成、部分更新、**全画面ウィンドウ**、**Material 3 Expressive**、**アプリ内モーダルダイアログ**）
- **ブランドカラー 1 色から派生する配色**（`#449966` が既定。`manifest.json` / `<window primary>` で変更）
- **スクワークル（連続カーブ角丸）**: Figma の corner smoothing / iOS の連続カーブ（1 コーナー 3 本の 3 次ベジェ）を `renderer/web/squircle.js` に移植し、**塗りを持つ全サーフェス**（カード・ボタン・チップ・バッジ・リスト・アコーディオン・ツールバー・入力欄・プルダウン・メニュー・ダイアログ・シート・サイドバー・トースト・チャットバブル・FAB・画像）を `clip-path: path(...)` で切り抜きます。寸法は `ResizeObserver` で実測して再計算し、影は `filter: drop-shadow()` で**スクワークルの輪郭に沿った柔らかい影**として描きます（Chrome / Safari 対応）。Android も同じ式の `SmoothCornerShape`（`Squircle`）で全サーフェスを描き、影は `Outline.Generic` をそのまま渡して輪郭に沿わせます
- **画面遷移モード 3 種**（`smooth` = 押した要素の中心・長辺スケール＋クロップから全画面へ、背景は `scale(0.94)` ＋暗転、戻りは同じタイムラインで逆再生＆スクロール位置復元、`fullscreen` = 新画面は右端から左 50% クロップ解除、旧画面は左へ 50vw スライド＋暗転、`instant` = 即時。戻るときもモードを維持）
- **リソースベースの多言語対応**（`manifest.json` の `locales` / `defaultLocale`、言語別 JSON、UI の `@string/key`、Wren の `I18n.locale` / `I18n.setLocale` / `I18n.t` / `I18n.has`、ブラウザ言語の自動選択とライブ切替）
- **ボトムシート**、**ボトムナビゲーションバー**、**ツールバー**、**チャットバブル**、**並び替え可能リスト**、**不揃いボタングループ**、**スナックバー / トースト**（アクション付き）、**0f8 アイコン 100 種のローカル同梱**
- **Wren からの永続保存**（`Storage.set/get/remove/clear`、アプリごとの名前空間で `localStorage` に保存）
- **数値テキストの方向付きフェード**（増加は下から上、減少は上から下）、テキストのクロスフェード、show/hide の高さ＋ブラー
- ヘッダー戻るボタン、独自チェックボックス / ラジオ / スイッチ / プルダウン / タブ / アコーディオン / サイドバー / 拡張 FAB
- **全画面ウィンドウ**と **`<embed>` によるウィンドウ埋め込み**
- **画面遷移の履歴管理**（`UI.navigate` / `UI.back` / `UI.canBack`）
- **Android XML の主要コンポーネントに対応する UI 要素群**（下記一覧）
- **Wren からの非同期 HTTP リクエスト**（`HTTP.get`、コールバック連携、エラー通知）
- **Web プラットフォーム API**（`Clipboard` のコピー／ペースト、`Download` のテキスト／URL 保存、`Device` のバッテリー・通信・端末情報・通信変化、`Location` の取得と `assign` / `replace` / `open`、Web 通知の `Notify`）
- **動的 DOM 操作（`DOM.*`）**（要素の生成・XML 断片パース・追加／先頭挿入／指定位置挿入・置換・削除・クリア・`setContent`・属性／テキストの読み書き削除・動的イベントバインド。既存の検証・禁止制約・差分描画を維持）
- **Android（Jetpack Compose）ホスト**（`android/`）: 同じ `.ui` / Wren アプリを、**Web 版と同じ配色・角丸・動き**で描画（`SmoothCornerShape` のスクワークル、Web 互換の画面遷移）。全コンポーネント対応、
  ブランドカラー配色、状態・イベント・i18n・Storage・HTTP・DOM API を Kotlin に移植。Wren VM は Web と同一の wasm を
  JVM/Android 用 WebAssembly ランタイム **Chicory** で実行
- **`AppLauncher`（Android のみ）**: Wren から他のアプリを直接起動 —
  `AppLauncher.openPackage(package)` / `canOpenPackage(package)` / `openIntent(uri, package)` / `packageName()`。
  リンクだけでなくアプリを開ける（Android 11+ の `<queries>` と未インストール時の安全なエラーに対応）
- ファイル名・行・列・要素・原因付きのエラー報告（画面には約 20 文字の即時エラートースト、詳細はコンソールログ）とレベル付きログ

![Kit example](docs/screenshots/kit.png)

## クイックスタート

必要環境: Node.js 20+（テスト・静的サーバー用。npm 依存パッケージはありません）。

```sh
node tools/serve.mjs 8080
# ブラウザで http://127.0.0.1:8080/web/ を開く
```

`web/index.html` は `?app=` で任意のアプリを読み込みます。既定は `../examples/counter/manifest.json` です。
画面右上の **Examples ▾** メニュー（ランチャー）からも各 Example を切り替えられます。

```text
http://127.0.0.1:8080/web/?app=../examples/kit/manifest.json
http://127.0.0.1:8080/web/?app=../examples/expressive/manifest.json
http://127.0.0.1:8080/web/?app=../examples/brand-theme/manifest.json
http://127.0.0.1:8080/web/?app=../examples/counter/manifest.json
http://127.0.0.1:8080/web/?app=../examples/components/manifest.json
http://127.0.0.1:8080/web/?app=../examples/navigation/manifest.json
http://127.0.0.1:8080/web/?app=../examples/dialog/manifest.json
http://127.0.0.1:8080/web/?app=../examples/http-time/manifest.json
http://127.0.0.1:8080/web/?app=../examples/platform-dom/manifest.json
http://127.0.0.1:8080/web/?app=../examples/showcase/manifest.json
http://127.0.0.1:8080/web/?app=../examples/errors/parse-error/manifest.json
http://127.0.0.1:8080/web/?app=../examples/errors/undefined-handler/manifest.json
http://127.0.0.1:8080/web/?app=../examples/errors/runtime-error/manifest.json
```

### Example 一覧

| Example | 内容 |
|---|---|
| `kit` | **大型拡張の総合ショーケース**：ツールバー / アイコン / 不揃いボタングループ（tonal 中心）/ 方向付き数値カウンター / ドラッグ＆キーボードで並び替えるキュー / チャットバブル / ボトムシート / ボトムナビ / トースト（アクション付き）/ `Storage` による永続化 / 遷移モード 3 種（起点ボタンごとに指定）/ アラートの移動＋拡大 / **リソースベースの多言語対応（英語 / 日本語、ブラウザ言語で自動選択しプルダウンで即時切替）** / 光学カーソル（`caret="smooth"`、入力中は点滅停止） |
| `expressive` | **Material 3 Expressive の総合ショーケース**：タブ / リスト / アコーディオン / サイドバー / 拡張 FAB / Material 2 風プルダウン / 写真付きカード / 独自チェック・ラジオ・スイッチ、スムーズ遷移（移動＋長辺スケール＋クロップ）とヘッダー戻る、show/hide・テキストフェード |
| `brand-theme` | `manifest.json` の `theme.primary`（`#B24A00`）だけで全トーンが決まる配色のデモ |
| `counter` | カウンター、入力同期、クリックイベントの最小構成 |
| `components` | 全コンポーネントを実際に触って試せるショーケース（レイアウト・入力・選択・スライダー・進捗・グリッド・フレーム・スクロール・表示切替） |
| `navigation` | 複数画面の遷移、`UI.back()` / `UI.canBack()` の履歴、**`<embed>` によるウィンドウ埋め込み**と共有状態 |
| `dialog` | `UI.alert` の独自モーダルダイアログ（OK ボタン / Enter / Escape、連続アラートのキュー） |
| `http-time` | `HTTP.get` でローカル擬似時間 API と公開時間 API から現在時刻を取得・表示。読み込み中はカードの上に**横長の不確定ループ**（`<progress variant="linear"/>`）を表示 |
| `platform-dom` | **Web プラットフォーム API と動的 DOM の総合デモ**：Clipboard のコピー／ペースト、Download のテキスト／URL 保存、Device のバッテリー／通信／端末情報／通信変化監視、Location の表示と assign / replace / open、Web 通知の許可・要求・表示、`DOM.create` / `createFromXml` / `append` / `prepend` / `insertBefore` / `replace` / `remove` / `clear` / `setContent` / `setAttr` / `getAttr` / `removeAttr` / `setText` / `getText` / `exists` / `children` / `parent` / `on` をすべて操作 |
| `app-launcher` | **Android 専用デモ**: パッケージ名での直接起動（Settings / Chrome）、`canOpenPackage` による存在確認、Maps の `geo:` ディープリンク、`mailto:`、`intent:` URI、アクション名（Wi-Fi 設定）、`Location.open`。Web では起動 API が無いため一覧に出ません |
| `showcase` | 画像・show/hide・alert・log・画面遷移の基本ショーケース |
| `errors/*` | 構文エラー・未定義ハンドラ・実行時エラーの表示確認用 |

## ファイル構成

```text
MyApplication/
├── app/
│   ├── main.ui          # 画面構造（UI 言語）
│   ├── main.wren        # ロジック（Wren）
│   └── assets/          # 画像など静的ファイル
├── locales/             # 任意: 言語別の文字列リソース（ja.json / en.json など）
└── manifest.json        # アプリ名・エントリーポイント・画面一覧・ランタイム設定・テーマ・言語設定のみ
```

このリポジトリの構成:

```text
core/                   # プラットフォーム非依存 JS コア（DOM 非依存）
  parser.js             # UI パーサー（AST / UI ツリー生成、行・列付きエラー）
  validator.js          # コンポーネント / 属性 / ツリー規則の検証
  state.js              # Key-Value 状態管理・型検査・購読通知
  events.js             # イベント表（一意性・解除。要素オブジェクト単位で管理）
  http.js               # Wren HTTP.get 用の最小 fetch クライアント
  storage.js            # Storage API。localStorage（アプリ別名前空間）/ メモリのバックエンド
  i18n.js               # リソースベースの多言語カタログ（@string/key 展開・ロケール検出・フォールバック）
  platform.js           # Web プラットフォーム API の純粋関数・op コード・ファイル名サニタイズ・URL 検証・ヘッドレス実装
  icons.js              # 同梱 0f8 アイコン名の一覧（validator 用、自動生成）
  wren-engine.js        # Wren VM (wasm) とのブリッジ
  runtime.js            # 読み込み・起動・状態・イベント・画面遷移・埋め込み・Renderer 接続
  loader.js / errors.js / logger.js
renderer/web/
  web-renderer.js       # DOM 生成・部分更新・独自ダイアログ・トースト・各ウィジェット
  theme.js              # ブランドカラーから Material 3 のトーンを導出（純粋関数）
  squircle.js           # スクワークル（連続カーブ角丸）のパス生成と、全サーフェスの clip-path 適用
  motion.js             # Web Animations API による遷移・クロップ・展開・フェード
  caret.js              # caret="smooth" の光学カーソル（ミラー計測、入力中は点滅停止、IME 中は無効化）
  web-platform.js       # ブラウザ実装のプラットフォームサービス（Clipboard / Download / Device / Location / Notification、遷移フック付き）
wren/
  bridge.c              # C ブリッジ（UI/Storage/HTTP/I18n/Clipboard/Download/Device/Location/Notify/DOM、MB_ANDROID 時は AppLauncher も）
  build.sh              # wasi-sdk による wasm ビルド（MB_ANDROID=1 で Android 用モジュール）
  vendor/wren/          # 公式 Wren 0.4.0 ソース（MIT、無改変）
  dist/mosaicboard-wren.wasm          # Web 用のビルド済み wasm（同梱、Android ビルドでは変更しない）
  dist/mosaicboard-wren-android.wasm  # Android 用（AppLauncher バインディング付き）
android/
  settings.gradle.kts / gradle/libs.versions.toml
  runtime/              # mosaicboard-runtime（Kotlin + Compose）。parser / validator / i18n / state / storage /
                        # runtime / WrenEngine(Chicory) / Renderer / Widgets / SmoothCornerShape / Motion / Theme / Platform / AndroidPlatform
  app/                  # デモホスト。examples/ をそのまま asset として同梱し、一覧から起動
web/
  index.html, app.js, style.css  # ブラウザ用シェル（Examples ▾ ランチャー付き）
  icons.css             # 0f8 アイコン 100 種（mask 画像、オフライン同梱、自動生成）
examples/
  kit/ expressive/ brand-theme/ counter/ components/ navigation/ dialog/ http-time/ platform-dom/ showcase/
  kit/locales/          # en.json / ja.json（多言語デモ用の文字列リソース）
  platform-dom/app/assets/sample.txt  # Download.saveUrl のデモ用ファイル
  errors/               # エラー表示確認用（構文・未定義ハンドラ・実行時）
tests/                  # Node 単体テスト（platform.test.mjs / dom.test.mjs を含む）、Playwright ブラウザ確認スクリプト
docs/
  design-notes.md       # 設計メモ（調査・判断・未実装・テスト結果）
  screenshots/          # 実動確認スクリーンショット
tools/serve.mjs         # 静的サーバー + ローカル擬似時間 API (/api/time)
tools/sync-icons.mjs    # 0f8 icons.css から core/icons.js と web/icons.css を生成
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
| `window` | コンテナ（ルート専用） | `title`, `primary`, `back`, `transition` | Web では標準で全画面。`primary` はこの画面だけのブランドカラー、`back` は `auto`（既定）/ `true` / `false`、`transition` はこの画面の既定遷移モード |
| `column` / `row` | コンテナ | `id`, `width`, `height`, `padding`, `spacing` | 縦 / 横配置 |
| `scroll` | コンテナ | `id`, `width`, `height`, `padding`, `spacing` | ScrollView。はみ出しをスクロール。画面直下に置いた場合は `.mb-window-content` の余白を共有し、二重の padding にしない |
| `frame` | コンテナ | `id`, `width`, `height`, `padding` | FrameLayout。子要素を重ねて配置 |
| `card` | コンテナ | `id`, `width`, `height`, `padding`, `spacing` | CardView。直下に `image` を置くと**写真付きカード**（画像が端まで広がる） |
| `grid` | コンテナ | `id`, `width`, `height`, `padding`, `spacing`, `columns` | GridLayout。`columns` は正の整数（列数） |
| `divider` | リーフ | `id`, `width`, `height` | 区切り線 |
| `embed` | リーフ | `id`, `screen`（必須）, `width`, `height` | **別画面のウィンドウを埋め込む** |
| `space` | リーフ | `id`, `width`, `height` | 空白領域 |
| `text` | リーフ（テキスト可） | `id`, `bind`, `size`, `width`, `height` | テキスト表示。値が変わると短くフェードする |
| `badge` | リーフ（テキスト可） | `id`, `bind`, `size`, `width`, `height` | 小さなバッジ |
| `image` | リーフ | `id`, `src`（必須）, `width`, `height` | 画像 |
| `button` | リーフ（テキスト可） | `id`, `on-click`, `to`, `toggle`, `variant`, `size`, `icon`, `icon-end`, `disabled`, `selected`, `transition`, `width`, `height` | `variant` は `filled`（既定）/ `tonal` / `outlined` / `text` / `elevated`、`size` は `xs` / `s` / `m`（既定）/ `l` / `xl`、`icon` は 0f8 アイコン名。`to="screen"` で遷移、`toggle="id"` で開閉、`transition` でこの遷移だけモードを上書き。**角丸（radius）属性は存在しません**（各 OS のネイティブ感を優先するため） |
| `button-group` | コンテナ | `id`, `width`, `height`, `padding`, `spacing` | 子は `button` のみ。サイズ・種類・選択状態の異なるボタンを 1 行に並べる |
| `chip` | リーフ（テキスト可） | `id`, `on-click`, `size`, `icon`, `selected`, `width`, `height` | チップ（クリック可能）。`selected="true"` で選択表示 |
| `icon` | リーフ | `name`（必須）, `size`, `width`, `height` | 同梱の 0f8 アイコン 100 種。`currentColor` で描画され、`size` は px |
| `input` | リーフ | `id`, `bind`, `placeholder`, `size`, `width`, `height`, `on-change`, `caret` | 1 行テキスト入力（Material 2 風の塗り＋下線）。`caret="smooth"` は光学カーソル（任意・実験的） |
| `textarea` | リーフ（テキスト可） | `id`, `bind`, `placeholder`, `rows`, `size`, `width`, `height`, `on-change`, `caret` | 複数行入力（テキスト内容は初期値） |
| `checkbox` | リーフ（テキスト可） | `id`, `bind`, `checked`, `size`, `width`, `height`, `on-change` | 真偽値バインディング。独自描画＋チェックマーク描画アニメーション |
| `switch` | リーフ（テキスト可） | `id`, `bind`, `checked`, `size`, `width`, `height`, `on-change` | 真偽値バインディング。独自描画 |
| `radio-group` | コンテナ | `id`, `bind`, `width`, `height`, `padding`, `spacing`, `on-change` | 子は `radio` のみ |
| `radio` | リーフ（テキスト可） | `value`（必須）, `checked`, `size` | `radio-group` 専用。独自描画（内ドットのスプリング） |
| `slider` | リーフ | `id`, `bind`, `value`, `min`, `max`, `step`, `width`, `height`, `on-change` | SeekBar / Slider（数値バインディング） |
| `select` | コンテナ | `id`, `bind`, `size`, `width`, `height`, `on-change` | **独自 DOM のプルダウン**（M3 メニュー・キーボード操作）。子は `option` のみ |
| `option` | リーフ（テキスト可） | `value`（必須）, `selected` | `select` 専用 |
| `progress` | リーフ | `id`, `bind`, `value`, `max`, `indeterminate`, `variant`, `width`, `height` | 数値進捗バー / 不確定表示。`indeterminate="true"` で回転スピナー、`variant="linear"` で横長バー（`indeterminate="true"` または `value` 未指定で不確定ループ）。スピナーは SVG の `stroke-dasharray` が伸縮するスネーク／バーは左右にループする |
| `list` | コンテナ | `id`, `bind`, `sortable`, `on-change`, `width`, `height`, `padding` | 連結リスト。子は `list-item` のみ。`sortable="true"` で**並び替え**（ドラッグ / Alt+↑↓）。順序は `bind` の文字列（カンマ区切りの行キー）に反映され、`on-change` も呼ばれる |
| `list-item` | コンテナ（テキスト可） | `id`, `bind`, `value`, `icon`, `on-click`, `to`, `toggle`, `transition`, `size`, `width`, `height` | 行そのものがボタン・遷移起点・トグルになる。`value` は並び替えの行キー。子要素は右端の trailing に並ぶ |
| `accordion` | コンテナ | `id`, `width`, `height`, `padding` | 子は `accordion-item` のみ |
| `accordion-item` | コンテナ | `id`, `bind`, `title`（必須）, `open`, `on-change` | 見出しクリックで高さが伸縮し中身がフェード。`open="true"` で初期展開 |
| `sidebar` | コンテナ | `id`, `bind`, `open`, `width`, `padding`, `spacing`, `on-change` | 画面横からスライドインするドロワー（スクリム付き）。`window` 直下に置く |
| `fab` | コンテナ（テキスト可） | `id`, `on-click`, `to`, `icon`, `transition`, `size`, `width`, `height` | 浮遊ボタン。`fab-action` を持つと**拡張 FAB**（クリックで展開） |
| `fab-action` | リーフ | `id`, `label`（必須）, `icon`, `on-click`, `to`, `transition` | 拡張 FAB のアクション項目 |
| `tabs` | コンテナ | `id`, `bind`, `size`, `width`, `on-change` | 子は `tab` のみ。アクティブインジケータがスライドする |
| `tab` | リーフ（テキスト可） | `value`（必須）, `panel`, `icon` | `panel="id"` を書くと選択に応じてパネルを自動で開閉 |
| `toolbar` | コンテナ（テキスト可） | `id`, `title`, `width`, `padding`, `spacing` | M3 Expressive 風ツールバー。アイコン / ボタン / テキストを並べる |
| `bottom-sheet` | コンテナ | `id`, `bind`, `open`, `title`, `width`, `padding`, `spacing`, `on-change` | 下からスライドするシート。`window` 直下に置くと画面全体のオーバーレイになる。外側タップ / Escape / `UI.hide` で閉じる |
| `bottom-nav` | コンテナ | `id`, `bind`, `width`, `on-change` | 子は `bottom-nav-item` のみ。`window` 直下に置くと下部に固定される。選択値は文字列で `bind` に反映 |
| `bottom-nav-item` | リーフ（テキスト可） | `id`, `value`（必須）, `label`（必須）, `icon`, `to`, `on-click`, `transition` | 下部ナビの項目。`to` で画面遷移、`icon="..."` でアイコン |
| `chat-bubble` | コンテナ（テキスト可） | `id`, `bind`, `side`, `time`, `author`, `width` | 送受信の吹き出し。`side="sent|received"`（既定 received）。受信は Primary Container、送信は Primary（文字は on-primary）、影なし。`time` / `author` は補助情報、子要素は添付（画像など） |

- 寸法（`width`/`height`/`padding`/`spacing`/`size`）は非負の数値（px 相当）。CSS 相当の装飾属性は持ちません（**角丸・色・影を指定する属性は意図的に用意していません**）。
- `button` の `size` だけは px ではなく M3 Expressive のサイズトークン（`xs`…`xl`）です。`text`/`badge`/`icon` の `size` は従来どおり px（`icon` は 1em 基準のアイコンサイズ）。
- `bind` の型はコンポーネントごとに決まっています: `text`/`badge`/`input`/`textarea`/`radio-group`/`select`/`list-item`/`tabs`/`bottom-nav`/`list`/`chat-bubble` は文字列、`checkbox`/`switch`/`accordion-item`/`sidebar`/`bottom-sheet` は真偽値、`slider`/`progress` は数値。同じ状態キーを異なる型で束縛するとエラーです。
- `checked` / `selected` / `indeterminate` / `open` / `sortable` / `disabled` は `"true"` / `"false"`、`columns` / `rows` は正の整数、`min`/`max`/`value`/`step` は数値（`min < max`、`step > 0`、`progress` の `max > 0`）。
- `transition`（`window` / ボタン・行・FAB アクション・下部ナビ項目）と `caret`（入力欄）、`side`（チャット）は列挙値で、未知の値はエラーです。
- アイコン名（`<icon name>` / `icon=` / `icon-end=`）は同梱の 100 種から選ぶ必要があります（綴り間違いは検証エラーで、空の箱にはなりません）。
- イベント属性は `on-click`（`button` / `chip` / `list-item` / `fab` / `fab-action` / `bottom-nav-item`）と `on-change`（入力系・タブ・アコーディオン・サイドバー・ボトムシート・ボトムナビ・並び替えリスト）。ハンドラは `App` クラスのメソッド名を指定します。
- ルートは `<window>` 1 つ。`id` の重複、未定義コンポーネント、未定義属性、リーフへの子要素、コンテナへの直接テキストはすべてエラーです（黙って無視しません）。
- コメント `<!-- … -->`、基本エンティティ（`&amp;` 等）、シングル/ダブルクォート属性に対応。
- テキストや文字列属性には `@string/key` を書くと、`manifest.json` の言語リソースから現在ロケールの文字列に展開されます（例: `<text>@string/hello</text>`、`placeholder="@string/name"`、`title="@string/title"`）。文中に埋め込むこともできます（`Hi @string/name!`）。詳細は「多言語対応（i18n）」節。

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
- **Primary は主役にだけ使います**：塗りのボタン、選択中のタブ、チェック済みのコントロール、FAB、フォーカスリング。補助的な操作は `variant="tonal"` を中心に使い（Example 全体で tonal を多用し、`outlined` は使っていません）、補助テキスト・アイコンは無彩色（`#5F5F5F` / `#6E6E6E`）のままにします。
- 角丸は M3 と M2 の中間（カード 20px、リスト / アコーディオン / ツールバー 16px、**メニュー 20px**、ダイアログ / シート 24px、ボタン・チップはピル）。入力欄とプルダウンは **Material 2 風**の塗り＋下線（角丸 4px・下端 1px、フォーカスで下線が Primary に）。**ピル角丸は「長辺 / 2」を上限**にし（`radiusCap()`）、`999px` のような過大な計算値がモーフィングの補間に使われないようにしています。**この角丸は丸い 1/4 円ではなく、下記「スクワークル」の連続カーブで描かれます。**
- 枠線は最小限です。カード・リスト・アコーディオン・メニュー・ツールバーは**外枠を持たず**、サーフェス色の差・影・余白で整理します（行間のヘアラインだけ残します）。カードの影は `--mb-drop-card`（広くて薄い 2 層、α 0.04 / 0.025）に抑えます。チャットバブルは影なし。グラデーションやガラス風の装飾、リップルは使いません。

## スクワークル（連続カーブの角丸）

角丸は単純な 1/4 円ではありません。**Figma の corner smoothing / iOS の連続カーブ**で、1 コーナーは 3 本の 3 次ベジェでできており、辺から角へ曲率が連続的に立ち上がるため、直線と円弧のつなぎ目にできる「折れ」が消えます。実装は `renderer/web/squircle.js` の純粋関数で、要素の実寸 `w`, `h` と基本半径 `cornerRadius` からパスを組み立てます。

```text
r   = min(cornerRadius, w / 2, h / 2)
lx  = min(w / 2, 1.528665 * r)        ly  = min(h / 2, 1.528665 * r)
cx3 = 0.63148 * r   cx4 = 0.37282 * r   cx5 = 0.16905 * r   cx6 = 0.07491 * r   (cy3..cy6 も同じ)
d1x = 0.04 * r + 0.75697 * (lx - r)   d2x = 0.18 * r + 0.90847 * (lx - r)
d1y = 0.04 * r + 0.75697 * (ly - r)   d2y = 0.18 * r + 0.90847 * (ly - r)
```

1 コーナーは、水平の辺から垂直の辺へ向かって次の 3 本です（時計回りに 4 辺＋4 コーナーを `M` / `L` / `C` / `Z` で結ぶ）:

```text
M (lx, 0)
C (lx - d1x, 0)  (lx - d2x, 0)  (cx6, cy3)
C (cx5, cy4)     (cx4, cy5)     (cx3, cy6)
C (0, ly - d2y)  (0, ly - d1y)  (0, ly)
```

### 適用範囲と半径

半径は新しい値を決めず、**その要素の computed `border-radius`** をそのまま使います（デザイントークンが唯一の出所）。上端だけ 4px の入力欄、下辺が直角のシート、送信側だけ 4px のチャットバブルも、CSS の指定どおりに切り抜かれます。

| 対象 | 半径 | 影 |
|---|---|---|
| カード / 埋め込みウィンドウ | 20px | drop-shadow（カード専用の薄い 2 層） |
| リスト / アコーディオン / ツールバー / トースト / エラートースト | 16px | drop-shadow |
| メニュー | 20px | drop-shadow（elevation 4） |
| ダイアログ / ボトムシート（上端） | 24px | drop-shadow（elevation 4） |
| サイドバー（右側） | 20px | 開いたときだけ drop-shadow |
| ボタン / チップ / バッジ / FAB / FAB アクション | ピル（長辺 / 2 上限） | 塗りボタン・elevated・FAB のみ drop-shadow |
| 入力欄 / プルダウン | 上端 4px | —（下線は box-shadow のまま） |
| チャットバブル | 16px（送信側は下端だけ 4px） | なし |
| 画像 | 16px（カード内はカードの形に沿う） | — |
| チェックボックス枠 / スイッチのトラック / タブ・下部ナビのインジケータ | 6px / ピル | — |

透明な容器（`column` / `row` / `scroll` / `tab` / `bottom-nav-item` / テキストボタンなど）は**あえて切り抜きません**。塗りがないので見た目は変わらず、フォーカスリングや子要素の影を切るだけになるためです。

### 仕組み

- `WebRenderer` はマウント直後に `SquircleClipper` を接続し、1 フレーム目から正しい形で描きます。寸法は共有の `ResizeObserver`（border-box）で測り、**読み取りを全部済ませてから書き込む**のでレイアウトは 1 回で済みます。
- メニュー・ダイアログ・トーストは `<body>` にポータルされ、DOM API は実行時に要素を増やすため、`MutationObserver`（`childList` + `subtree`）が後から現れたサブツリーにも同じ処理をします。形は実寸から作るので、テキスト変更・ウィンドウリサイズ・show/hide の高さアニメーション中も追従します。
- **影**: `clip-path` は `box-shadow` も一緒に切り落とすため、影を持つサーフェスは同じ 2 層の影を `filter: drop-shadow()` で描きます。フィルタはクリップ後の形にかかるので、影もスクワークルの輪郭に沿います（`--mb-drop-1` 〜 `--mb-drop-4` / `--mb-drop-card`）。**内側の影（outlined ボタン・チップの 1px リング、入力欄の下線、フォーカス下線）は box-shadow のまま**で、クリップの内側なので欠けません。
- **フォーカスリング**: `clip-path` は要素の外側に描かれる `outline` を消してしまうため、切り抜くコントロールのフォーカスリングだけ `outline-offset: -3px`（形状のすぐ内側）に移しています。色・太さはそのままです。
- **遷移との共存**: 画面遷移は `.mb-window` の `clip-path`（`inset(...)`）と `transform` で動くので、子サーフェスの `path()` とは競合しません。ダイアログの開閉は自身の `clip-path` を一時的にアニメーションで上書きしますが、終了時にそのアニメーションを `cancel()` するため、次のフレームからはスクワークルに戻ります。遷移元の角丸は computed `border-radius` から取るので、モーフィングの開始半径も従来どおりです。
- **対応ブラウザ**: `clip-path: path()` は Chrome / Edge / Firefox / Safari 13.1+ で使えます（必要なら `-webkit-clip-path` にも同じ値を入れます）。非対応環境では `border-radius` だけが残り、従来の角丸として表示されます。

![スクワークルのカードとボタン](docs/screenshots/components.png)

## モーション

すべて Web Animations API（`element.animate`）と CSS transition で実装し、`prefers-reduced-motion: reduce` の環境では即時反映に切り替わります。
**画面遷移（`smooth` / `fullscreen`）は開く時も閉じる時も `cubic-bezier(.65, .29, .01, 1)`** で統一し、位置・スケール・クロップ・背景の縮小／復帰・スクリムを同じ曲線で動かします。ボトムシート・プルダウン・アコーディオン・show/hide などウィジェット内側の閉じは、きつい ease-in で止まらない **`cubic-bezier(1, 0, .52, .94)`** です。

### 画面遷移モード（`transition="smooth|fullscreen|instant"`）

`manifest.json` → `<window transition>` → 起点要素の `transition` の順に上書きでき、起点要素の指定が最優先です。

| モード | 画面遷移 | アラート |
|---|---|---|
| `smooth`（既定） | **旧画面と新画面を同時に表示**。新画面は押されたボタン / 行の**中心へ移動**し、**長辺に合わせた等倍率スケール**（`scale = 長辺(要素) / 長辺(画面)`、アスペクト比維持）＋その矩形へのクロップ（`clip-path: inset(...)`）から、スケール・位置・クロップを同時に解いて全画面へ。**旧画面は `scale(0.94)` に縮小＋暗転**（ブラーなし）。新画面の内容は**変形と同一フレームで**ブラー＋フェードイン（delay 0・fill both）。戻ると全レイヤーが同じタイムライン・イージングで逆再生し、背景は 0.94＋暗転から復帰。画面ごとのスクロール位置は履歴に保存し、戻り時に復元 | ダイアログ自身がトリガー要素の**中心へ移動＋長辺スケール＋クロップ**から拡大（画面上の位置移動と拡大がはっきり見える）。ダイアログの内容は delay 0 でブラー＋フェード。背後画面は縮小しない（暗転のみ、ブラーなし）。閉じると押した要素へ縮小して戻る |
| `fullscreen` | 新画面の**左右中央が画面の右端**に来る位置から、**左半分をクロップした状態**でスタートし、中央へ移動しながらクロップを 0% に解く（HarmonyOS 風）。**旧画面は左へ 50vw スライド**しつつ暗転（`translateX(-50%)` + `brightness(0.72)`）。戻ると旧画面（子）が右へ抜け、親画面が -50vw から戻る逆再生 | 従来どおり**下からの小さなスライドイン**（`translateY(28px)` + フェード） |
| `instant` | アニメーションなしで即時切替 | アニメーションなし |

- 遷移中は旧画面の DOM を残したままリスナーだけ外す（`prepareSwap`）ため、両方の画面が本当に描画されます。終了後に旧画面とスクリムを破棄します。
- 遷移の起点は押された要素の矩形です。Wren のハンドラから `UI.navigate` を呼んだ場合も、そのクリック時の矩形が使われます。
- **戻るときも遷移モードを維持**します。履歴エントリに前進時に使ったモード（`smooth` / `fullscreen` / `instant`）とスクロール位置を記録し、`UI.back()` / ヘッダー戻るはそのモードの逆再生（`instant` なら即時）で戻ります。
- 遷移用の WAAPI アニメーションは終了時に必ず `cancel()` して `fill: both` を解放するため、完了済みアニメーションが次の遷移の観測や描画に残りません。
- アラートは**外側（スクリム）タップ**でも閉じます（OK / Enter / Escape も従来どおり）。

### そのほかの動き

| 動き | 内容 |
|---|---|
| **ヘッダー戻るボタン** | `<window back="auto">`（既定）は戻れるときだけ表示、`true` で常時、`false` で非表示 |
| **数値テキストの方向付きフェード** | `text` の値が数値として**増えたら下から上へ**、**減ったら上から下へ**スライド＋フェード。数値でない文字列は短いクロスフェード。旧文字は重ねたゴースト要素（`aria-hidden`）で消えるので、要素の `textContent` は常に新値だけ |
| **show / hide** | 高さをアニメーションしながら中身をフェード＋ブラー（`UI.show` / `UI.hide`、アコーディオンの開閉）。閉じは `cubic-bezier(1, 0, .52, .94)` |
| **ボトムシート** | 下からスライド（開く: emphasized、閉じる: 柔らかい close イージング）＋スクリム。外側タップ / Escape / `UI.hide` で閉じる。閉じている間は `inert` |
| **ボトムナビ** | 選択項目のアイコン背後にピル型インジケータがフェード＋スケールで現れる |
| **トースト / スナックバー** | 拡大（`scale(0.9)`）とブラー（`blur(8px)`）から浮かび上がり、`scale(0.94)` ＋ブラーで消える。アクション付きは Wren メソッドを呼ぶ。ボトムナビがあるときはその上に表示 |
| **チェックボックス** | 枠の塗り＋SVG パスの描画。**CSS transition と WAAPI の二重再生を解消**し、1 回だけ描画（原因と対策は設計メモ参照） |
| **スイッチ** | ノブの移動とサイズ変化を CSS transition で滑らかに（WAAPI の transform を併用しない） |
| **タブ** | アクティブインジケータがスライド。**ホバーでは色を変えない**（アクティブ時のみ Primary） |
| **プルダウン** | Material 2 風のプルダウン：メニュー外枠は角丸 20px・elevation（`--mb-shadow-4`）・**余白 0**、項目は**角丸 0**で左右パディング 20px を持ち、**メニュー幅いっぱい**の矩形ホバー／フォーカス。選択中は背景色を変えず、**右端のチェックアイコンだけ**で示す。メニューは拡大しながら開き、キーボード（↑↓ / Home / End / Enter / Escape / Tab）で選択可能 |
| **進捗表示** | 円形の不確定スピナーは**スネーク**（SVG 円の `stroke-dasharray` が伸縮しながら回転）。`variant="linear"` は横長バーの不確定ループ（`value` 未指定または `indeterminate="true"`）／確定バー |
| **エラー表示** | 起動時・実行時エラーは**エラー色のトースト**（左ボーダーなし・アニメーションなし・即時表示）で先頭約 20 文字の概要だけを表示。詳細（コード・ファイル:行・要素）はコンソールログに出力 |
| **拡張 FAB** | アクション項目がステガー付きで展開し、メインアイコンが 45° 回転 |
| **並び替えリスト** | 行をドラッグ（6px 超で開始、ドラッグ中はテキスト選択を解除）または `Alt+↑↓` で移動。順序は `bind` と `on-change` に反映 |

**リップル（波紋）エフェクトは全廃**しました。押下の手応えはボタン自身の色・スケールとバネで出します。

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
| `UI.show(id)` / `UI.hide(id)` | 要素の表示 / 非表示。`accordion-item` / `sidebar` / `bottom-sheet` では開閉（高さ / スライド） |
| `UI.navigate(screen)` | `manifest.json` の `screens` にある画面へ遷移（履歴に積む） |
| `UI.back()` | 履歴の前の画面へ戻る。履歴が空なら `UI_HISTORY_EMPTY` エラー |
| `UI.canBack()` | 戻れる画面があるか（真偽値） |
| `UI.alert(message)` | **アプリ内モーダルダイアログ**を表示（ブラウザの `window.alert()` は使わない） |
| `UI.toast(message)` / `UI.toast(message, action)` | **スナックバー / トースト**を表示。`action` は `App` のメソッド名で、ボタンのラベルは自動生成（`markRead` → "Mark read"）。`UI.snackbar(...)` は同じ API の別名 |
| `Storage.set(key, value)` | 永続保存（文字列 / 数値 / 真偽値）。アプリごとの名前空間に保存 |
| `Storage.get(key)` | 保存値を文字列で取得（無ければ `""`） |
| `Storage.remove(key)` / `Storage.clear()` | 1 キー削除 / このアプリの全キー削除 |
| `UI.log(message)` | info ログ出力 |
| `I18n.locale` | 現在のロケールタグ（例: `"ja"`） |
| `I18n.setLocale(locale)` | 言語を切り替え、マウント中の画面の `@string/key` を即時に再展開する。未対応ロケールは `UI_API_ERROR` |
| `I18n.t(key)` | 現在ロケールの文字列を取得（無ければ既定ロケール、それでも無ければキー自身） |
| `I18n.has(key)` | 現在または既定ロケールにキーが存在するか（真偽値） |

- 束縛要素への `UI.set` は状態キーの型に従います（文字列・数値・真偽値）。未束縛要素でも型が決まっている要素（`checkbox`/`switch`/`accordion-item`/`sidebar` は真偽値、`slider`/`progress` は数値、それ以外は文字列）は対応する型の値を渡してください。
- `<button to="...">` / `<list-item to="...">` は Wren を介さず画面遷移します（`UI.navigate` と同じ履歴・遷移アニメーション）。`toggle="id"` は対象の `sidebar` / `accordion-item` を開閉し、その `on-change` も呼び出します。
- エラーは握りつぶさず、Wren の行番号・要素・原因付きで詳細をコンソールログに出力し、画面には**エラー色のトーストで先頭約 20 文字の概要のみ**をアニメーションなしで即時表示します（`.mb-error-panel` は左ボーダーを持ちません）。

### 多言語対応（i18n）

Android の文字列リソースに似た、**リソースファイル + `@string/key` 参照**の多言語対応です。

```json
// manifest.json
{
  "defaultLocale": "en",
  "locales": {
    "en": "locales/en.json",
    "ja": "locales/ja.json"
  }
}
```

```json
// locales/ja.json（フラットな key -> string の JSON）
{
  "app.title": "キット",
  "greet": "こんにちは、@string/name さん",
  "name": "太郎"
}
```

```xml
<window title="@string/app.title">
  <column>
    <text>@string/greet</text>                 <!-- 文中の @string/key も展開される -->
    <input placeholder="@string/placeholder"/>
    <button on-click="toJapanese">@string/switchJa</button>
  </column>
</window>
```

```wren
class App {
  construct new() {
    System.print(I18n.locale)          // 現在のロケール（例: "ja"）
    System.print(I18n.t("greet"))      // 取得（無ければ defaultLocale、それでも無ければキー）
  }

  toJapanese() {
    I18n.setLocale("ja")              // 画面全体の @string/key を即時再展開（リロードなし）
    UI.set("message", I18n.t("greet"))
  }
}
```

- **自動選択**: 起動時に `navigator.languages`（設定していれば `preferredLanguages`）を順に見て、完全一致（`ja-JP`）→ 基本言語一致（`ja`）→ `defaultLocale` → 最初のロケールの順で選びます。
- **参照できる場所**: 全コンポーネントのテキスト内容と文字列属性（`title` / `placeholder` / `label` / `author` / `time` など）。`@string/key` は 1 つの値全体でも、文中に埋め込んでも構いません。未知のキーは `@string/key` のまま残ります。
- **ライブ切替**: `I18n.setLocale(locale)` はカタログを切り替え、現在のツリーの元の `@string/key` を保ったまま再展開し、`window` / `toolbar` / `select` の選択肢 / `tabs` / `bottom-nav` / `radio-group` / `chat-bubble` / `input` の placeholder などをその場で更新します（画面再構築・再読み込みなし）。
- **エラー**: 未対応ロケールは `I18n.setLocale: unknown locale 'fr' (available: en, ja)` の `UI_API_ERROR`。リソースファイル欠落は `LOCALE_NOT_FOUND`、JSON 不正や非文字列値は `LOCALE_INVALID`。
- **kit デモ**: `examples/kit` の「言語 / Language」カードでプルダウンを切り替えると、タイトル・ボタン・チャット・プレースホルダー・ボトムナビ・`I18n.t` の結果が即座に英語⇔日本語へ変わります（ブラウザ言語が `ja` なら最初から日本語で起動）。

### 永続保存（`Storage`）

```wren
class App {
  construct new() {
    // 起動時に復元（保存が無ければ空文字）
    UI.set("note", Storage.get("note"))
  }

  saveNote() {
    Storage.set("note", UI.get("note"))
    UI.toast("Note saved")
  }

  forgetAll() {
    Storage.clear()
    UI.set("note", "")
  }
}
```

- Web Renderer はブラウザの `localStorage` に `mosaicboard:<アプリ名のスラッグ>:<key>` の形で保存します（例: `mosaicboard:kit:note`）。同じオリジン上の別アプリとは名前空間が分かれ、`Storage.clear()` も自分の名前空間だけを消します。
- 値は `{kind: "string" | "number" | "bool", value}` として保存され、`Storage.get` は文字列（真偽値は `"true"`/`"false"`、数値はその表記）を返します。
- Node（テスト・CLI）では同じ意味論のメモリ実装にフォールバックします（プロセスを跨ぐと消えます）。
- キーは 1〜128 文字・制御文字不可。容量超過（`QuotaExceededError`）などは `UI_API_ERROR` として要素・行付きで報告されます。
- ブラウザのプライベートモードなどで `localStorage` が使えない場合も、メモリ実装に落ちて動作は続きます。

### HTTP API（Wren）

```wren
HTTP.get(url, onSuccess)
HTTP.get(url, onSuccess, onError)
```

- 非同期 GET。成功時は `App` クラスの 1 引数メソッド `onSuccess(body)` をレスポンス本文（文字列）で呼び出します。
- 失敗時（HTTP 4xx/5xx・ネットワークエラー・タイムアウト 15 秒）は `onError(message)` を理由文字列で呼び出します。`onError` を省略した場合はランタイムのエラートーストとコンソールログに `HTTP_ERROR` として報告されます。
- コールバック名は `App` のメソッドとして存在する必要があり、無い場合は `HTTP.get` 呼び出し時点で Wren エラーになります。
- `http://` / `https://` の絶対 URL のほか、`manifest.json` からの相対 URL も解決されます（例: `../../api/time?timeZone=Asia/Tokyo`）。
- レスポンス完了前に画面遷移や `dispose` が起きても安全に処理されます（破棄後のコールバックは無視）。
- 公開時間 API の例: `https://clockoftheworld.com/api/time/Asia/Tokyo`（キー不要・CORS `*` をブラウザで確認済み）。ローカルテスト用に `tools/serve.mjs` が `GET /api/time?timeZone=Asia/Tokyo` を提供します。

### Web プラットフォーム API（Clipboard / Download / Device / Location / Notify）

ブラウザが持つ日常的な機能を Wren から使える API です。Web 用の実装は `renderer/web/web-platform.js`、テスト・Node 用の安全な代替実装は `core/platform.js` にあります。
コールバック（`onDone` / `onError` / `onSuccess` / `onResult` / `callback`）は `App` のメソッド名で指定し、0 引数メソッドと 1 引数メソッド（文字列ペイロードを受け取る）のどちらにも対応します。存在しないメソッド名を指定した場合は呼び出し時点で `UI_EVENT_HANDLER_NOT_FOUND` になります。

#### Clipboard（クリップボード）

| API | 説明 |
|---|---|
| `Clipboard.writeText(text)` / `writeText(text, onDone)` / `writeText(text, onDone, onError)` | テキストをコピー。成功で `onDone`、失敗で `onError(reason)`（省略時は `UI_API_ERROR` を報告） |
| `Clipboard.readText(onSuccess)` / `readText(onSuccess, onError)` | クリップボードのテキストを読み、`onSuccess(text)` を呼ぶ。失敗時は `onError(reason)` またはエラー報告 |

- ブラウザの `navigator.clipboard` を使用します。権限拒否や非 HTTPS 環境で `writeText` が失敗した場合は、選択ベースのレガシーコピー（`document.execCommand('copy')`）にフォールバックします。それも失敗した場合や `readText` が使えない場合は、理由付きで `onError` またはエラー報告になります。

#### Download（ファイルダウンロード）

| API | 説明 |
|---|---|
| `Download.saveText(filename, content)` / `saveText(filename, content, mimeType)` | `Blob` と `<a download>` でテキストを保存。`mimeType` 省略時は拡張子から推定（既定 `text/plain;charset=utf-8`） |
| `Download.saveUrl(url)` / `saveUrl(url, filename)` | URL の内容を保存。`filename` 省略時は URL のパス末尾を使用。`url` は `http:` / `https:` または `manifest.json` からの相対 URL のみ許可 |

- ファイル名は `sanitizeFilename()` でサニタイズします（ディレクトリ部分の除去、`<>:"/\|?*`・制御文字・末尾のドットの除去、Windows 予約名の回避、長さ上限 120 文字、空になった場合のフォールバック）。
- `javascript:` / `data:` / `file:` などの危険なスキームは `UI_API_ERROR` で拒否します。

#### Device（デバイス・バッテリー・通信）

| API | 説明 |
|---|---|
| `Device.battery(onResult)` | `navigator.getBattery()` の結果を JSON 文字列で `onResult(json)` に渡す。フィールド: `supported` (Bool), `level`, `charging`, `chargingTime`, `dischargingTime`（非対応環境では `supported: false` で他の値は `null`、落ちない） |
| `Device.network()` | 現在の通信状態を JSON 文字列で返す。フィールド: `online`, `effectiveType`, `downlink`, `rtt`, `saveData`, `type` |
| `Device.onNetworkChange(callback)` | `online` / `offline` / `connection.change` で `callback(json)` を呼ぶ。JSON には `event`（`"online"` / `"offline"` / `"connectionchange"`）と `Device.network()` と同じフィールドが入る。`dispose()` で購読解除 |
| `Device.info()` | 端末情報を JSON 文字列で返す。フィールド: `userAgent`, `platform`, `language`, `screenWidth`, `screenHeight`, `viewportWidth`, `viewportHeight`, `devicePixelRatio`, `timezone` |

#### Location（URL レベルのページ切り替え）

| API | 説明 |
|---|---|
| `Location.href()` / `pathname()` / `search()` / `hash()` | 現在の URL の各要素を文字列で返す |
| `Location.assign(url)` | 現在のタブで遷移（履歴に積む） |
| `Location.replace(url)` | 現在のタブで遷移（履歴を置き換える） |
| `Location.open(url)` / `open(url, newTab)` | `newTab` が `true` なら新しいタブ、それ以外は現在のタブで開く |

- URL は `http:` / `https:` / 相対パスのみ許可します。`javascript:` / `data:` / `file:` などは `UI_API_ERROR` で拒否します。相対 URL は現在の `location.href` を基準に解決されます。
- テスト・サンドボックス用に、Web プラットフォームは遷移フック（`platform.setNavigateHook(fn)`、`fn(request)` が `true` を返したときだけ実際に遷移）を持ちます。E2E ではフックで `{action, url, newTab}` を記録して検証し、実際のページ遷移は行いません。

#### Web 通知（`Notify`）

Wren のクラス名は `Notify` です（既存クラスと衝突しないよう `WebNotification` 等にはしていません）。

| API | 説明 |
|---|---|
| `Notify.permission()` | `"default"` / `"granted"` / `"denied"` / `"unsupported"` を返す（Notification API が無い環境は `"unsupported"`） |
| `Notify.requestPermission(onResult)` | 許可を要求し、結果の文字列（`granted` / `denied` / `default` / `unsupported`）を `onResult(value)` に渡す |
| `Notify.show(title)` / `show(title, body)` / `show(title, body, icon)` / `show(title, body, icon, onDone)` / `show(title, body, icon, onDone, onError)` | Web 通知を表示。成功で `onDone`、失敗で `onError(reason)`（省略時は `UI_API_ERROR` を報告） |

- `Notify.show` は許可が無い場合（`denied` / `default`）や Notification API 非対応の環境では理由付きでエラーになります（`onError` があればそちらへ）。`title` は非空文字列が必要です。
- ヘッドレスブラウザでは `Notification.requestPermission()` が `granted` を返しても `Notification.permission` の反映が遅れることがあるため、プラットフォームは要求結果の許可を記憶して整合させます。

### 動的 DOM 操作（DOM API）

Wren から実行中の UI ツリー（＝実 DOM）を追加・削除・変更できます。すべての操作は `core/parser.js` と `core/validator.js` の既存ルール（コンポーネント・属性・属性値・親子規則・必須属性・重複 id・`radius` などの禁止属性）を通ります。

| API | 説明 |
|---|---|
| `DOM.create(tag, id)` | 指定タグ・id の空の要素を **未挿入（detached）** で作成し、id を返す。`image` の `src` など必須属性が必要な要素は `createFromXml` を使う。`id` を持てない要素（`tab` / `option` / `radio`）や `<window>` は不可 |
| `DOM.createFromXml(xml)` | 1 つの要素からなる XML 断片を検証して detached ノードを作成し、id を返す。ルート要素に `id` 属性が必要 |
| `DOM.append(parentId, idOrXml)` | 末尾に追加。`idOrXml` は既存の detached ノードの id、既存要素の id（移動）、または XML 断片（複数兄弟可） |
| `DOM.prepend(parentId, idOrXml)` | 先頭に挿入 |
| `DOM.insertBefore(parentId, refId, idOrXml)` | `parentId` の直下の子 `refId` の前に挿入 |
| `DOM.replace(targetId, idOrXml)` | 対象要素を新しいノード／XML 断片で置換（同じ id の再利用可） |
| `DOM.remove(id)` | 対象要素とサブツリーを削除 |
| `DOM.clear(parentId)` | 子をすべて削除（子を 1 つ以上要求する `select` / `tabs` / `radio-group` / `bottom-nav` / `list` 等では検証エラー） |
| `DOM.setContent(parentId, xml)` | `innerHTML` 相当。`parentId` の子をすべて XML 断片（またはテキスト）に置き換える |
| `DOM.setAttr(id, key, value)` | 属性を設定（String / Num / Bool を受け付ける）。`radius` など未知の属性や不正値は検証エラー |
| `DOM.getAttr(id, key)` | 属性値を返す（未設定なら `""`） |
| `DOM.removeAttr(id, key)` | 属性を削除。必須属性の削除や規則違反はエラー |
| `DOM.setText(id, text)` | テキスト内容を設定（`allowsText` の要素のみ。`String` / `Num` / `Bool` を文字列化）。`bind` されたテキスト要素は状態とも同期 |
| `DOM.getText(id)` | ノードと子孫のテキストを連結して返す |
| `DOM.exists(id)` | 要素が存在するか（detached を含む Bool） |
| `DOM.children(parentId)` | 直下の要素の id を JSON 配列文字列で返す（例: `["a","b"]`） |
| `DOM.parent(id)` | 親要素の id（無ければ `""`） |
| `DOM.on(id, eventName, callback)` | `App` の 0 引数メソッドを DOM イベント（`click` / `change` / `input` など）に後付けバインド。既存バインドは置き換え |

- **検証の維持**: フラグメントは `parseUiFragment` → `validateUiFragment` / `validateInsertion` → `validateParentChildren` を通り、未知のタグ・属性、属性値の範囲、リテラル子規則（`list-item` は `list` 内のみ等）、子の値重複（`select` の `option` 等）、id 重複、`bind` の型衝突、存在しない `on-click` / `on-change` ハンドラをすべて拒否します。`<embed>` は動的に追加できません（`UI_API_ERROR`）。
- **属性の動的変更**: `setAttr` / `removeAttr` は対象要素の DOM を `renderer.refreshElement()` で作り直して反映します。`refreshElement` は `_createElement()` を通るため、**Material 3 のピル角丸キャップ**（長辺 / 2 上限）や各ウィジェットの配線が自動適用されます。`variant` / `size` / `disabled` / `icon` / `placeholder` / `width` / `height` / `checked` / `open` / `bind` / `on-click` / `on-change` などに対応。子要素を持つ複合ウィジェット（`select` / `tabs` / `radio-group` / `bottom-nav` / `fab` / `card` / `window`）への変更はホストウィジェットを再構築します。
- **差分描画**: 単純コンテナ（`column` / `row` / `scroll` / `frame` / `grid` / `list` / `accordion` / `button-group`）への `append` / `prepend` / `insertBefore` / `remove` は対象ノードの DOM だけを挿入・削除し、複合ウィジェットや `replace` / `clear` / `setContent` は影響する親だけを再構築します。画面全体の再マウントや状態の消失は起きません。
- **イベントと状態の後始末**: 削除・置換・クリアされたサブツリーの状態購読・イベント登録・renderer の DOM リスナー・カーソル・並び替えハンドルは解除されます。`DOM.on` で付けたイベントは `click` 等の既存配線と重複しないようにし、動的に追加した要素や `setAttr` で再構築された要素にも再適用されます。
- **注意点**: `DOM.append` でテキストだけを渡すことはできません（XML 要素または id を渡す。テキストは `setText` / `setContent` を使う）。detached ノードは `DOM.create` / `createFromXml` 直後から `setAttr` / `setText` / `DOM.on` で設定できますが、状態購読・イベントの有効化はアタッチ時に始まります。画面遷移すると detached ノードと動的イベントの追跡は破棄されます。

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
  "transition": "smooth",
  "defaultLocale": "en",
  "locales": {
    "en": "locales/en.json",
    "ja": "locales/ja.json"
  },
  "runtime": {
    "logLevel": "info",
    "appClass": "App"
  }
}
```

`name` と `entry.ui` / `entry.wren` は必須。`theme.primary` は `#RGB` / `#RRGGBB` のみ。`transition` は `smooth` / `fullscreen` / `instant`（省略時 `smooth`）。`defaultLocale` はロケールタグ（`en`, `ja-JP` など）、`locales` はロケールタグ→ JSON パスの対応で、`defaultLocale` は `locales` のキーのいずれかでなければなりません。未知のフィールドは `MANIFEST_INVALID` で拒否（画面構造やロジックは書けません）。パスは manifest.json からの相対パスです。

## Android（Jetpack Compose）版

`android/` に **Kotlin + Jetpack Compose** のホスト実装があります。UI 言語・検証規則・状態・イベント・
i18n・Storage・HTTP・DOM API は Web 版と同じ仕様です。**描画は Material 3 の既定見た目ではなく、Web 版の
`style.css` / `theme.js` / `motion.js` を Compose で再現**しています（同じ配色、同じスクワークル角丸、
Material 2 風の入力欄とプルダウン、スネークスピナー、トースト／エラートースト、Web 互換の画面遷移、
`UI.alert` の押した要素からの拡大とブラー、`caret="smooth"` の光学カーソル、`list sortable` の並び替え）。
寸法は `web/style.css` から実測し、`DesignParityTest` が CSS を読んで一致を検証します。
画面遷移は押した要素の矩形を実測し、`clip-path` 相当のクロップを解きながら拡大します（戻りは逆再生）。
Wren VM は Web と同じ公式実装の wasm を、JVM/Android で動く WebAssembly ランタイム
[Chicory](https://github.com/dylibso/chicory) で実行します（C の再ビルドも JNI も不要）。

```sh
cd android
./gradlew testDebugUnitTest      # JVM 単体テスト（100 件）
./gradlew :app:assembleDebug     # app/build/outputs/apk/debug/app-debug.apk
```

`app` は `examples/` をそのまま asset に同梱するので、APK を入れると Example の一覧から
counter / kit / http-time / navigation / expressive / components / brand-theme / dialog / showcase /
platform-dom / **app-launcher** を起動できます。

### リンクだけでなく「アプリを開く」

Web の `Location.open(url)` に相当する URL 起動に加えて、Android では Wren から他のアプリを直接起動できます。

```wren
class App {
  construct new() {}

  openSettings() {
    if (!AppLauncher.canOpenPackage("com.android.settings")) {
      UI.toast("Settings is not available")
      return
    }
    AppLauncher.openPackage("com.android.settings")
  }

  openMaps() {
    AppLauncher.openIntent("geo:35.6812,139.7671?q=Tokyo+Station", "com.google.android.apps.maps")
  }

  openWifi() {
    AppLauncher.openIntent("android.settings.WIFI_SETTINGS")
  }
}
```

| メソッド | 用途 |
|---|---|
| `AppLauncher.canOpenPackage(package)` | インストール済み／起動可能かを Bool で返す |
| `AppLauncher.openPackage(package)` | パッケージ名でアプリを直接起動 |
| `AppLauncher.openIntent(uri)` / `openIntent(uri, package)` | `intent:` URI・スキーム付き URI・アクション名を解釈して起動（アプリ固定可） |
| `AppLauncher.packageName()` | 自分自身のパッケージ名 |

- パッケージ名は `com.example.app` 形式で検証し、不正・未インストール・不可視・ハンドラ無しは
  Wren の `UI_API_ERROR` として返ります（アプリは落ちません）。
- **Android 11+ のパッケージ可視性**のため、ホストアプリの `AndroidManifest.xml` の `<queries>` に
  起動したいパッケージ／Intent を宣言してください（デモは宣言済み）。
- `Location.open("app://com.android.settings")` でも同じ経路でアプリを起動します。

`minSdk` は 26（Chicory の要件）。コンポーネント対応・テスト内容・既知の制約は
[android/README.md](android/README.md) にまとめています。

## 品質・テスト

```sh
node --test tests/*.test.mjs      # Web: 単体テスト（194 件）
cd android && ./gradlew testDebugUnitTest   # Android: JVM 単体テスト（100 件）
cd android && ./gradlew :app:assembleDebug  # Android: デバッグ APK
python3 tests/e2e/browser_check.py  # ブラウザ E2E（要 Playwright + Chromium、任意）
```

`tests/e2e/browser_check.py` は Node サーバーを自分で起動し、全 Example を Chromium headless で確認して `docs/screenshots/` にスクリーンショットを保存します。環境変数 `NODE_BIN`、`CHROME_EXECUTABLE`、`LD_LIBRARY_PATH` で実行環境を指定できます（`SKIP_PUBLIC_HTTP=1` で公開 API 通信を省略）。

- 単体テスト: **194/194 パス**（Node 22.20.0）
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
  - `squircle.test.mjs` — **スクワークル**（14 件）: 仕様の定数一致、`r` / `lx` / `ly` / `d1` / `d2` の計算と半分の辺でのクランプ、公開されている制御点表との一致、4 辺＋4 コーナー×3 本の 3 次ベジェ・時計回り・`Z` 終端、全座標が要素の矩形内、x / y 両方向の対称性、`r = 短辺/2` で 3 次ベジェ近似の円弧（45° の点が `r(1 - 1/√2)`）に一致すること、角ごとの半径（上端だけ・1 コーナーだけ 4px）、ピル、`w = 0` / `h = 0` / `NaN` / `r = 0` の退化、出力精度
  - `kit.test.mjs` — **大型拡張の検証**（24 件）: 同梱 0f8 アイコンの名前検査、`<icon>` / `icon=` の未知名エラー、**`radius` 属性の拒否**、`button size` トークン、`transition` 属性と manifest の検証、`bottom-nav` の重複 value と親子規則、`chat-bubble` の `side`、`caret` の列挙値、並び替えの行キー、`bottom-sheet` の真偽値強制と `on-change`、並び替えリストの `bind`/`on-change`、ボトムナビの選択、`UI.toast` のアクションラベルと実行・未知ハンドラの報告、`UI.alert`、`Storage`（キー正規化・名前空間分離・壊れた値・容量超過・Wren からの永続化と再起動後の復元・エラーの構造化）
  - `i18n.test.mjs` — **多言語対応**（10 件）: manifest の `defaultLocale` / `locales` 検証、ロケールタグ正規化・`@string/key` 展開、`detectLocale`（完全一致→基本言語→既定→先頭）、`I18nCatalog` のフォールバックと未知ロケール拒否、リソース検証、実行時の自動選択・文言/属性の展開、Wren `I18n.locale` / `I18n.t` / `I18n.has` / `I18n.setLocale`、セレクト連動、欠落/不正リソースのエラーコード、kit の英語/日本語リソースとライブ切替
  - `transitions.test.mjs` — **履歴とモード維持**（3 件）: 前進時に使った遷移モードとスクロール位置を履歴エントリに記録し、戻り時に同じモード（`fullscreen` / `instant`）とスクロール位置で復元すること、失敗した戻りでは履歴とスクロールスナップショットを失わないこと
  - `platform.test.mjs`（15 件） — **Web プラットフォーム API**: ファイル名サニタイズ（パス除去・予約文字・制御文字・予約名・長さ上限）、MIME 推定、URL スキーム検証と相対 URL 解決、JSON 正規化、ヘッドレス実装。Clipboard の成功／失敗／エラーコールバック／未処理エラー、Download のサニタイズ済みファイル名・相対 URL・`javascript:` 拒否、Device の battery（`supported: false` 含む）・network・info・onNetworkChange と `dispose` での解除、Location の取得と assign / replace / open（`newTab`）の遷移フック、`Notify` の permission / requestPermission / show の成功・失敗、0 引数・1 引数コールバックと未定義コールバックのエラー
  - `dom.test.mjs`（15 件） — **動的 DOM API**: `DOM.create` / `createFromXml` の検証（未知タグ・必須属性・rootOnly・id 不可要素・重複 id・`radius` 拒否）。append / prepend / insertBefore の順序と `on-click` の配線、親子規則違反・重複 id・値重複の拒否、replace（同一 id 再利用）と remove、clear / setContent（XML・テキスト・childrenOnly 制約）、ハンドラ不在・bind 型衝突の事前検証、setAttr / getAttr / removeAttr（`variant` / `disabled` / `placeholder` / id 変更 / on-click 変更 / bind の張り替え / `radius` 拒否 / 必須属性）、setText / getText（bind 同期・リスト項目）、DOM.on の click / input バインドと差し替え、サブツリー削除時のイベント・購読解除
- ブラウザ実動確認（Chromium headless + Playwright、全項目パス）
  - 全画面ウィンドウ: `.app-root > .mb-window` がビューポート全体（960×720, x=0, y=0）を覆う
  - Examples ▾ ランチャー: 13 本の Example へのリンクと現在ページのハイライト
  - Counter: 部分更新で DOM ノードが差し替わらない、入力同期、テキスト変更時のフェード
  - Showcase: show/hide（高さアニメーション）、独自ダイアログ（`window.alert` は一度も呼ばれない、OK / Enter / Escape）、画面遷移と状態保持、ロゴ読み込み
  - Components: 全コンポーネントの存在と操作（入力・on-change、チップ/バッジ、独自チェックボックス、スイッチ、ラジオ、**独自プルダウン**（ネイティブ `<select>` が存在しないこと・メニュー項目・マウス/キーボード選択）、スライダー、進捗バー/不確定スピナー、show/hide、グリッド 3 列、フレーム重ね、スクロール、区切り線）
  - **スクワークル**: カード・ボタン・チップ・バッジが `path("M …")` でクリップされ、先頭の制御点が「1.528665 × 実効半径」（半分の辺を上限）に一致し、全座標が実寸の矩形に収まること。ピルの実効半径が 24px で保たれること、入力欄が 4px のままであること、**影は `filter: drop-shadow()` になり `box-shadow` は none**（チップの内側リングは box-shadow のまま）であること、開いたメニュー・ダイアログ（インラインの `path()` と drop-shadow）・ボトムシート・チャットバブル（送信側と受信側で 4px のコーナーが逆側）・**DOM API で実行時に作ったボタン**にも付いていること
  - Dialog: 独自モーダルのタイトル/本文、連続アラートのキュー（Enter / Escape）
  - Navigation & embed: 埋め込みウィンドウ、共有状態の双方向同期、履歴（main→details→settings→details→main）、戻った後の再構築と状態保持、破棄した旧埋め込みボタンのリスナー解除
  - HTTP time: ローカル `/api/time` と公開 API `clockoftheworld.com` から取得して表示。**読み込み中はカードの上に横長の不確定ループ（`variant="linear"`）が表示され、完了で非表示**になること（fetch を遅延させて中間状態を実測）
  - エラー表示: 構文エラー、未定義ハンドラ、実行時エラー、manifest 欠落。いずれも**アニメーション 0 件・左ボーダーなし・エラー色背景・20 文字＋省略の概要**のトーストになり、詳細がコンソールログに残ること
  - **Expressive**: ブランドカラー `#449966` と補助グレー `#5F5F5F` の適用、新コンポーネント 16 種の描画、写真付きカード（画像がカード幅いっぱい・`object-fit: cover`・角丸 20px）、タブ（インジケータが移動・aria-selected・**ホバーで背景が変わらない**・`panel` の自動開閉）、リスト（行クリック・連結 0px ギャップ・角丸 16px・外枠なし）、アコーディオン（高さの途中値→開き切る・再折りたたみ）、**smooth 遷移**（ボタン起点 / リスト項目起点 / ヘッダー戻るの逆再生を、実行中の WAAPI キーフレームのクロップ値で検証）と**開閉とも `cubic-bezier(.65, .29, .01, 1)`** であること、**`<window primary>` による配色上書き**（`#3A6DF0`）と戻った後の `#449966` 復帰、サイドバー（スライド・スクリム・Escape・`aria-hidden`・状態同期）、拡張 FAB（3 アクション・ステガー・実行後に閉じる）、独自プルダウン（4 項目・アニメーション・キーボード / マウス / Escape）、**プルダウンの外枠余白 0・項目角丸 0・メニュー幅＝項目幅・全幅ホバー・選択行は背景なしでチェックのみ**であること、**button / chip の角丸が 999px にならず長辺 / 2 以下**であること、**チェックボックスのアニメーションが 1 回だけ**であること（`getAnimations()` が 1 件・`transition: none`）、**スイッチのノブが途中位置を経て移動しサイズも変わる**こと、リップルが存在しないこと、入力欄が角丸 4px＋下線でフォーカス時に Primary の下線になること、show/hide の高さアニメーション
  - **Brand theme**: `manifest.json` の `theme.primary`（`#B24A00`）がボタン・タブ・チェック・FAB に反映され、トーンが既定と異なること
  - **Kit（大型拡張）**: ツールバー / ボタングループ / アイコン / ボトムナビ / ボトムシート / チャットバブル / 並び替えリストの描画、**アイコンがローカル CSS の mask で描かれ CDN を参照しない**こと、ボタンサイズの高さ階段（32/40/48/56/64px）・`aria-pressed`・`disabled`・アイコンのみボタンの `aria-label`、ボトムナビがコンテンツ下部に固定されウィンドウ下端に一致すること、**チャットバブルの色（送信 = Primary `#449966` / 白文字、受信 = Primary Container `#DAEBE0` / `#1A3A27`）と影なし・カードの薄い影（α ≤ 0.045）**、**tonal ボタンが最多（12 個）で outlined が 0** のこと、**数値カウンタの上下方向フェード**（`data-mb-text-anim` の up/down とゴースト除去）、**ドラッグと Alt+↑↓ の並び替え**と `bind`/`on-change` 反映、**ボトムシート**のスライド・スクリム・Escape・外側タップ・`inert`・開閉イージング、**トースト**の拡大＋ブラー表示・アクション実行・自動消滅、**`Storage` の保存 → リロード後の復元**とキーの名前空間、**smooth アラート**の押されたボタン中心への移動＋長辺スケール＋クロップ・内容の開始タイミング一致（delay 0・startTime 一致）・背後画面が縮小しないこと・**OK / Escape / スクリムで閉じた後にトリガーの文字が `opacity 1` で残ること**、**`caret="smooth"`** のカーソル位置追従・入力中は点滅停止（`animation: none`）で 1000ms 後に再開すること・IME 中はネイティブに戻り composition 後に復帰すること
  - **遷移（smooth / fullscreen / instant）**: smooth 前進で**背後のブラーなし**（`backdrop-filter: none`）・**背後が `scale(1)→scale(0.94)`**・スクリムが暗転のみ、新画面の最初のキーフレームが**押下要素の中心への `translate` ＋長辺比の `scale` ＋ローカル座標クロップ**（幾何から計算した期待値と一致）で最後に `translate(0,0) scale(1)` / `inset(0)` になること、内容のブラー＋フェードが**変形と同一 startTime・delay 0** で始まること。**戻り（ヘッダー戻る）**は子画面の縮小と背景の `scale(0.94)→1` 復帰・スクリム 1→0・内容ブラーが**同じ duration / easing / startTime** で同期し、その後のスクロール位置復元まで実測。**fullscreen** は旧画面が `translateX(-50%)` ＋ `brightness(0.72)` へ左にスライドし、**戻りでも fullscreen が維持**され（子は右 50% へ、親は -50vw から復帰）、**instant は前進・戻りとも無アニメーションで 1 画面**になること。**ヘッダー戻る / `UI.back()` のスクロール復元**も確認
  - **Expressive**: 上記に加え、**スネークスピナー**（SVG 2 円・`stroke-dasharray`/`stroke-dashoffset` アニメーション・`border 0px`・`mb-spinner-snake`）、**Material 2 風プルダウン**（メニュー角丸 20px・shadow・外枠余白 0・項目高さ 48px・項目角丸 0・メニュー幅＝項目幅の全幅ホバー・選択項目は背景色なしで右端チェック表示/非表示）、**画面直下 `<scroll padding="20">` の二重余白解消**（`.mb-window-content` padding 20px のまま `.mb-scroll` padding 0px、カード位置が他の画面と一致し、カード内の `<scroll>` の padding 8px は維持）
  - **多言語（kit / ja-JP コンテキスト）**: ブラウザ言語 `ja-JP` で自動的に日本語起動（見出し・タイトル・placeholder・ボトムナビ・チャット）、`select` の選択肢とタイトルがロケールに追従、画面遷移後も日本語が維持され、プルダウンで英語へ切り替えると `I18n.setLocale` 経由でタイトル・placeholder・ボタン・`I18n.t` の結果がリロードなしで変わり、日本語へ戻せること
  - **Platform & DOM**: 実ブラウザのクリップボード（`navigator.clipboard` でコピー／ペースト）、Download の `expect_download`（`../../evil:name?.txt` → `evil_name_.txt` にサニタイズ、内容一致、相対 URL の `sample.txt` ダウンロード）、Device の battery / network / info JSON と offline / connectionchange イベント、Location の取得と遷移フック（assign / replace / open、相対 URL 解決、`newTab`、実ページ遷移なし）、Web 通知の permission → requestPermission（granted）→ show（`Notification shown`）、動的 DOM の各操作（create+append・prepend・insertBefore・replace・remove・clear・setContent・inspect、追加ボタンの Material 3 ピル角丸キャップ、setAttr の再構築と disabled / removeAttr、再構築後のクリックイベント維持、setText / getText と DOM ノード同一性、DOM.on の click / input）
  - **Reduced motion**: `prefers-reduced-motion: reduce` のコンテキストではアニメーションが 0 件になり、遷移・show/hide が即時反映されること
- スクリーンショット（`docs/screenshots/`）:
  `kit.png`, `kit-i18n-ja.png`, `kit-sortable.png`, `kit-sheet.png`, `kit-toast.png`, `kit-alert.png`, `kit-transition-fullscreen.png`, `kit-settings.png`, `expressive.png`, `expressive-motion.png`, `expressive-controls.png`, `expressive-details.png`, `expressive-transition.png`, `expressive-accordion.png`, `expressive-sidebar.png`, `expressive-fab.png`, `expressive-select.png`, `brand-theme.png`, `counter.png`, `showcase.png`, `showcase-dialog.png`, `showcase-settings.png`, `components.png`, `components-controls.png`, `dialog.png`, `navigation.png`, `navigation-details.png`, `http-time-loading.png`, `http-time-local.png`, `http-time.png`, `platform-dom.png`, `platform-dom-dom.png`, `error-parse.png`, `error-handler.png`, `error-runtime.png`

![Kit components](docs/screenshots/kit-sortable.png)

![Bottom sheet](docs/screenshots/kit-sheet.png)

![Snackbar](docs/screenshots/kit-toast.png)

![Expressive controls](docs/screenshots/expressive-controls.png)

![Container transform target](docs/screenshots/expressive-details.png)

![Brand theme](docs/screenshots/brand-theme.png)

![Navigation & embed](docs/screenshots/navigation.png)

![Custom alert dialog](docs/screenshots/dialog.png)

## Wren (WebAssembly) のビルド

同梱の `wren/dist/mosaicboard-wren.wasm` は公式 Wren 0.4.0 を wasi-sdk でビルドしたものです。
`UI.back` / `UI.canBack` / `HTTP.get` に対応するため、ブリッジは `mb_host_http` import、`mb_wren_call_string` / `mb_wren_has_app_method` export を持ちます。
さらに `Clipboard` / `Download` / `Device` / `Location` / `Notify` / `DOM` の foreign static メソッドを `mb_host_web(op, a..e, out, outCap)` import 経由でホストへ転送します（op 0..17 = プラットフォーム API、20..37 = DOM API）。wasm は wasi-sdk 35 で再ビルド済みです。
再ビルドする場合:

```sh
WASI_SDK_PATH=/path/to/wasi-sdk sh wren/build.sh
```

Android 用モジュール（`AppLauncher` の foreign メソッド入り）は次のとおりです。Wren 本体はどちらも無改変です。

```sh
MB_ANDROID=1 WASI_SDK_PATH=/path/to/wasi-sdk sh wren/build.sh
# -> wren/dist/mosaicboard-wren-android.wasm
```

Web 用 `mosaicboard-wren.wasm` は同一ツールチェーンで**バイト単位で再現**でき、Android 版の追加分は
`-DMB_ANDROID=1` のときだけリンクされます。

詳細（Wren のライセンス・依存・移植性、ビルドフラグ、wasm の import/export、NativeLayout の調査結果）は
[wren/README.md](wren/README.md) と [docs/design-notes.md](docs/design-notes.md) を参照してください。

## 実装範囲と未実装

- **実装済み**: Web Renderer（DOM）、**Android Renderer（Kotlin + Jetpack Compose、`android/`）**。
  Android では `Clipboard` / `Download` / `Device` / `Location` / `Notify` / `DOM.*` も動作し、
  Android 専用の `AppLauncher`（アプリ起動）が加わります。詳細は [android/README.md](android/README.md)。
- **未実装**: iOS Renderer（SwiftUI + C ブリッジ）、デスクトップ Renderer、no_std 環境、`Platform.*` の汎用 API、
  画面遷移パラメータ渡し、埋め込み画面専用の Wren ロジック（埋め込み先はエントリーと同じ `App` クラスを共有）。
  Node ではヘッドレス実装（クリップボード・通知は未対応、battery は `supported:false`、Device.info 等は安全な既定値）が動きます。
- 通常の状態更新では全再構築しません（全画面の再構築は画面遷移時のみ）。動的 DOM 操作では対象のサブツリー／親ウィジェットだけを挿入・削除・再構築し、画面全体の再マウントは行いません。遷移アニメーション中だけは旧画面の DOM が残ります（リスナーは解除済み）。
- 動的 DOM の制限: `<embed>` は実行時に追加できません。`DOM.create` / `DOM.createFromXml` のルートは `id` 属性を持てる要素に限られます（`tab` / `option` / `radio` 自体は親コンポーネントの XML 経由で追加）。`DOM.append` にテキストのみは渡せません（`setText` / `setContent`）。`DOM.clear` / `DOM.remove` / `DOM.setContent` は `select` / `tabs` / `radio-group` / `bottom-nav` / `list` など子を 1 つ以上必要とするコンポーネントを空にすると検証エラーになります。リッチテキスト、画像アセットの存在確認は未対応です。
- 角丸・色・影を UI ファイルから指定する属性はありません（`button radius` などは検証エラー）。デザインシステム側の値（CSS 変数とサイズトークン）で統一する方針です。
- アニメーションは Web Renderer と Android Renderer の両方で実装しています（画面遷移・ダイアログ・シート・ノブ・チェックパス・show/hide・数値フェード）。`prefers-reduced-motion: reduce` では Web が即時反映になります。
- 遷移アニメーションの戻り先は新規にマウントされますが、**履歴に記録した `.mb-window-content` と各 `.mb-scroll` のスクロール位置を復元**します（`smooth` / `fullscreen` / `instant` 共通）。
- 遷移のジオメトリはビューポートではなく **アプリのコンテナ（`#app-root`）の矩形**を基準に測ります。コンテナを画面の一部に置いたホスト（52px の固定ヘッダーの下だけにアプリを出す等）でも、拡大・クロップの中心とスケールがずれません。遷移中のウィンドウはコンテナ基準の `position: absolute` です。
- JS → Wren の戻り値（`UI.get` / `DOM.getText` など）の上限は **1 MiB**（`wren/bridge.c` の `MB_OUT_CAP`）。テキスト編集ツールが入力全体を Wren で処理できます。ウィンドウ内の各スクロール要素は DOM 順で対応付けています。
- 多言語の文字列リソースはフラットな JSON（key → string）のみで、複数形・補間・RTL・数値/日付フォーマットは未対応です。`@string/key` の展開は UI ツリーのテキストと文字列属性が対象です。
- `<tab panel="...">` のパネル開閉は Renderer が行うため、同じパネルを Wren の `UI.show` / `UI.hide` と併用しないでください。
- `sidebar` / `bottom-sheet` / `bottom-nav` / `fab` は `<window>` 直下に置く前提です（`sidebar` と `bottom-sheet` は画面全体のオーバーレイ、`bottom-nav` は下部固定、`fab` は右下固定）。`bottom-sheet` のドラッグで閉じる操作は未実装です（スクリム / Escape / `UI.hide` のみ）。
- 並び替えリストはポインタードラッグと `Alt+↑↓` に対応します。タッチデバイスでの長押しドラッグ、複数行をまたぐ自動スクロール、ドラッグ中の行の高さ変化アニメーションは未対応です。
- **光学カーソル（`caret="smooth"`）は任意機能です**: 既定はネイティブのキャレット。有効にするとミラー要素で位置を測って代理カーソルを描くため、(1) 選択範囲のハイライトはネイティブのままで滑らかには動かない、(2) IME 変換中はネイティブカーソルに戻る（変換候補ウィンドウがカーソル位置に紐づくため）、(3) Web フォントの読み込みや祖先の transform で一時的にずれる可能性がある、という制限があります。入力中と移動直後（700ms）は点滅を止めて常時点灯し、Word のように手が止まると点滅を再開します。日本語 IME の安定性を優先し、**既定では有効化していません**（詳細は設計メモ 16 節）。
- HTTP は GET のみ（ヘッダー指定・POST・リクエストキャンセル API は未実装）。ブラウザの CORS ポリシーに従います。
- ブラウザ検証は Linux 上の Chromium headless のみ。Safari / Firefox / モバイル実機は未検証です（`inert` 属性・`clip-path` のアニメーション・SVG の `stroke-dasharray` アニメーション・WAAPI の挙動差は未確認）。

詳細は [docs/design-notes.md](docs/design-notes.md) を参照してください。

## ライセンス

MIT（[LICENSE](LICENSE)）。`wren/vendor/wren` は公式 Wren（MIT）を同梱しています。
