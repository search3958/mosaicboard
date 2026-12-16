# mosaicboard

HTML 風の簡潔な UI 記述言語（`.ui`）と軽量組み込みスクリプト言語 **Wren** を組み合わせた、クロスプラットフォーム UI ランタイムです。
UI とロジックを完全に分離し、UI ツリーをネイティブな UI 要素へ描画します。

現在は **Phase 1〜3（Web 向け）** を実装しています。

- UI パーサー / 検証 / UI ツリー生成
- 公式 Wren VM 0.4.0 を WebAssembly にビルドしてブラウザ上で実行（CDN・外部ネットワーク不要）
- 状態管理（Key-Value、データバインディング、対象要素のみの差分更新）
- イベント管理（一意性、未定義ハンドラ検出、Wren 実行エラー報告、画面切替時の解除）
- Web Renderer（DOM 生成、ネイティブ要素マッピング、入力同期、部分更新）
- ファイル名・行・列・要素・原因付きのエラー報告とレベル付きログ

![Counter example](docs/screenshots/counter.png)

## クイックスタート

必要環境: Node.js 20+（テスト・静的サーバー用。npm 依存パッケージはありません）。

```sh
node tools/serve.mjs 8080
# ブラウザで http://127.0.0.1:8080/web/ を開く
```

`web/index.html` は `?app=` で任意のアプリを読み込みます。既定は `../examples/counter/manifest.json` です。

```text
http://127.0.0.1:8080/web/?app=../examples/counter/manifest.json
http://127.0.0.1:8080/web/?app=../examples/showcase/manifest.json
http://127.0.0.1:8080/web/?app=../examples/errors/parse-error/manifest.json
http://127.0.0.1:8080/web/?app=../examples/errors/undefined-handler/manifest.json
http://127.0.0.1:8080/web/?app=../examples/errors/runtime-error/manifest.json
```

## ファイル構成

```text
MyApplication/
├── app/
│   ├── main.ui          # 画面構造（UI 言語）
│   ├── main.wren        # ロジック（Wren）
│   └── assets/          # 画像など静的ファイル
└── manifest.json        # アプリ名・エントリーポイント・ランタイム設定のみ
```

このリポジトリの構成:

```text
core/                   # プラットフォーム非依存 JS コア（DOM 非依存）
  parser.js             # UI パーサー（AST / UI ツリー生成、行・列付きエラー）
  validator.js          # コンポーネント / 属性 / ツリー規則の検証
  state.js              # Key-Value 状態管理・型検査・購読通知
  events.js             # イベント表（一意性・解除）
  wren-engine.js        # Wren VM (wasm) とのブリッジ
  runtime.js            # 読み込み・起動・状態・イベント・Renderer 接続
  loader.js / errors.js / logger.js
renderer/web/
  web-renderer.js       # DOM 生成・部分更新・エラー表示
wren/
  bridge.c              # C ブリッジ（UI API の foreign メソッド、mb_wren_* エクスポート）
  build.sh              # wasi-sdk による wasm ビルド
  vendor/wren/          # 公式 Wren 0.4.0 ソース（MIT、無改変）
  dist/mosaicboard-wren.wasm  # ビルド済み wasm（同梱）
web/
  index.html, app.js, style.css  # ブラウザ用シェル
examples/
  counter/              # 仕様書の Counter + 入力同期デモ
  showcase/             # image / space / show / hide / alert / log / navigate
  errors/               # エラー表示確認用（構文・未定義ハンドラ・実行時）
tests/                  # Node 単体テスト、Playwright ブラウザ確認スクリプト
docs/
  design-notes.md       # 設計メモ（調査・判断・未実装・テスト結果）
  screenshots/          # 実動確認スクリーンショット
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

| コンポーネント | 用途 | 属性 |
|---|---|---|
| `window` | ルート画面 | `title` |
| `column` / `row` | 縦 / 横配置 | `id`, `width`, `height`, `padding`, `spacing` |
| `text` | テキスト表示 | `id`, `bind`, `size`, `width`, `height` |
| `button` | ボタン | `id`, `on-click`, `size`, `width`, `height` |
| `input` | テキスト入力 | `id`, `bind`, `placeholder`, `size`, `width`, `height` |
| `image` | 画像 | `id`, `src`（必須）, `width`, `height` |
| `space` | 空白領域 | `id`, `width`, `height` |

- 寸法は非負の数値（px 相当）。CSS 相当の装飾（色・影・角丸・フォント等）は持ちません。
- ルートは `<window>` 1 つ。`id` の重複、未定義コンポーネント、未定義属性、リーフへの子要素、コンテナへの直接テキストはすべてエラーです。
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

`on-click="increment"` は `App` クラスの 0 引数メソッド `increment()` を呼び出します。

### UI API

| API | 説明 |
|---|---|
| `UI.set(id, value)` | 要素（または状態キー）の値を変更。束縛された全要素へ差分反映 |
| `UI.get(id)` | 要素 / 状態の現在値を取得 |
| `UI.show(id)` | 要素を表示 |
| `UI.hide(id)` | 要素を非表示 |
| `UI.navigate(screen)` | `manifest.json` の `screens` にある画面へ切替 |
| `UI.alert(message)` | 標準ダイアログ表示（Web は `window.alert`） |
| `UI.log(message)` | info ログ出力 |

`text` / `input` の `bind` 状態は文字列型です。数値は `.toString` して渡してください（数値をそのまま渡すと型不一致エラーになります）。
エラーは握りつぶさず、Wren の行番号・要素・原因付きでログとエラーパネルに表示されます。

### manifest.json

```json
{
  "name": "Showcase",
  "version": "1.0.0",
  "entry": {
    "ui": "app/main.ui",
    "wren": "app/main.wren"
  },
  "screens": {
    "settings": "app/settings.ui"
  },
  "runtime": {
    "logLevel": "info"
  }
}
```

## 品質・テスト

```sh
node --test tests/*.test.mjs     # 単体テスト（63 件）
python3 tests/e2e/browser_check.py  # ブラウザ E2E（要 Playwright + Chromium、任意）
```

`tests/e2e/browser_check.py` は Node サーバーを自分で起動し、Counter / Showcase / エラー画面を Chromium headless で確認して
`docs/screenshots/` にスクリーンショットを保存します。環境変数 `NODE_BIN`、`CHROME_EXECUTABLE`、`LD_LIBRARY_PATH` で実行環境を指定できます。

- 単体テスト: 63/63 パス（Node 22.14.0）
- ブラウザ実動確認: Chromium headless（Playwright）で全項目パス
  - `+`/`-` で Wren 関数が呼ばれ `UI.set` / `bind` でカウント表示が更新される
  - DOM ノードが差し替わらない（対象要素のみの差分更新）
  - 入力欄の値が状態へ同期され、`UI.get` / `UI.set` で画面に反映される
  - `UI.show` / `UI.hide` / `UI.alert` / `UI.log` / `UI.navigate`
  - 構文エラー・未定義ハンドラ・実行時エラーが原因付きで画面表示される

![Showcase](docs/screenshots/showcase.png)

![Runtime error panel](docs/screenshots/error-runtime.png)

## Wren (WebAssembly) のビルド

同梱の `wren/dist/mosaicboard-wren.wasm` は公式 Wren 0.4.0 を wasi-sdk でビルドしたものです。
再ビルドする場合:

```sh
WASI_SDK_PATH=/path/to/wasi-sdk sh wren/build.sh
```

詳細（Wren のライセンス・依存・移植性、ビルドフラグ、wasm の import/export、NativeLayout の調査結果）は
[wren/README.md](wren/README.md) と [docs/design-notes.md](docs/design-notes.md) を参照してください。

## 実装範囲と未実装（Phase 4 以降）

- **未実装**: Android Renderer（Kotlin/Compose + JNI）、iOS Renderer（SwiftUI + C ブリッジ）、no_std 環境、リスト、スクロール、永続化、非同期処理、`Platform.*` API、画面遷移の履歴・パラメータ・アニメーション。
- 画面遷移は `manifest.screens` による単純な画面差し替えのみ（全画面の再構築はこのときだけ。通常の状態更新では行いません）。
- Wren からの動的要素生成・削除、属性の動的変更、画像アセットの存在確認は未対応です。

詳細は [docs/design-notes.md](docs/design-notes.md) を参照してください。

## ライセンス

MIT（[LICENSE](LICENSE)）。`wren/vendor/wren` は公式 Wren（MIT）を同梱しています。
