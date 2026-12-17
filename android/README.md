# mosaicboard for Android（Jetpack Compose ホスト）

同じ `.ui` / Wren アプリを **Android 上でネイティブに描画する**ホスト実装です。
Web 版と同じ UI パーサー・検証規則・状態管理・イベント・i18n・Storage・HTTP・DOM API を Kotlin に移植し、
描画だけを Jetpack Compose + Material 3 に置き換えています。Wren VM は Web 版と同じ公式実装
（`wren/vendor/wren` を無改変で wasm 化したもの）を、JVM/Android 上で動く WebAssembly ランタイム
**Chicory** で実行します。

## 構成

```text
android/
├── settings.gradle.kts            # :runtime と :app
├── gradle/libs.versions.toml      # AGP 9.5.3 / Kotlin 2.3.21 / Compose BOM / Chicory 1.7.5
├── runtime/                       # mosaicboard-runtime（Android ライブラリ）
│   ├── src/main/kotlin/dev/mosaicboard/runtime/
│   │   ├── UiParser.kt            # .ui パーサー（行・列付きエラー）
│   │   ├── Components.kt          # コンポーネント / 属性スキーマ
│   │   ├── Validator.kt           # ツリー・属性・親子・DOM 変更の検証
│   │   ├── I18n.kt                # @string/key、ロケール検出、フォールバック
│   │   ├── StateStore.kt          # 型付き Key-Value 状態と購読
│   │   ├── Storage.kt             # SharedPreferences / メモリのバックエンド
│   │   ├── Manifest.kt            # manifest.json の検証
│   │   ├── WrenEngine.kt          # Wren wasm × Chicory ブリッジ（mb_host_* 実装）
│   │   ├── WrenPrelude.kt         # UI/Storage/HTTP/I18n/DOM/AppLauncher の Wren 宣言
│   │   ├── MosaicRuntime.kt       # 起動・状態・イベント・画面遷移・UI/DOM/プラットフォーム API
│   │   ├── Renderer.kt            # Compose レンダラー（全コンポーネント）
│   │   ├── Theme.kt               # ブランドカラー #449966 から Material 3 配色を導出
│   │   ├── Platform.kt            # プラットフォーム抽象・AppLauncher のポリシー（純粋関数）
│   │   └── AndroidPlatform.kt     # PackageManager / HTTP / Clipboard / 通知 / 保存 / 画像
│   └── src/test/kotlin/...        # JVM 単体テスト（46 件）
└── app/                           # デモホスト（アプリ一覧 + 実行）
    └── src/main/
        ├── kotlin/dev/mosaicboard/app/MainActivity.kt
        ├── AndroidManifest.xml     # <queries> / INTERNET / POST_NOTIFICATIONS
        └── res/values/themes.xml
```

`app` は `../examples/` をそのまま asset として同梱します（`sourceSets["main"].assets.srcDirs(...)`）。
ビルド時にコピーしないので、リポジトリの Example を直せばそのまま Android でも動きます。

## ビルドとテスト

必要環境: JDK 17+ と Android SDK（compileSdk 36）。`minSdk = 26`（Chicory が
`MethodHandle.invokeExact` を使うため。Android 8.0 以降）。

```sh
cd android
./gradlew testDebugUnitTest      # JVM 単体テスト
./gradlew :app:assembleDebug     # app/build/outputs/apk/debug/app-debug.apk
```

Wren モジュールは `wren/dist/mosaicboard-wren-android.wasm` をビルド時にリソースへステージします。
無い場合は先に生成してください。

```sh
MB_ANDROID=1 WASI_SDK_PATH=/path/to/wasi-sdk sh wren/build.sh
```

Web 版の wasm（`mosaicboard-wren.wasm`）は **変更しません**。Android 版だけが `-DMB_ANDROID=1` で
`AppLauncher` の foreign メソッドを追加でリンクします（Wren 本体はどちらも無改変）。

## 起動

`app-debug.apk` をインストールすると、Example の一覧が出ます。選ぶとそのアプリが起動します。
Example ごとに Wren VM・状態・Storage の名前空間が独立しています。

## レンダラー対応コンポーネント

`window` / `column` / `row` / `scroll` / `frame` / `card` / `grid` / `divider` / `space` / `embed` /
`text` / `badge` / `image` / `button`（filled・tonal・outlined・text・elevated・size xs〜xl・icon・icon-end・disabled）/ `button-group` /
`chip` / `input` / `textarea` / `checkbox` / `switch` / `radio-group` / `radio` / `slider` / `select` / `option` /
`progress`（円形・横長、不確定ループ含む）/ `list` / `list-item` / `accordion` / `accordion-item` /
`sidebar` / `fab` / `fab-action` / `tabs` / `tab` / `bottom-sheet` / `bottom-nav` / `bottom-nav-item` /
`toolbar` / `chat-bubble` / `icon`。

- **`radius` 属性は存在しません。** 角丸・色・影はすべて Material 3 のコンポーネント側が決めます
  （未知の属性はビルド時エラー。`radius="12"` も `raduis="12"` も `UI_UNKNOWN_ATTRIBUTE`）。
- 配色は `manifest.json` の `theme.primary` か `<window primary="#RRGGBB">` から導出（既定 `#449966`）。
- アイコン名は 0f8 の 100 種を検証したうえで、近い Material Icons に割り当てます。

## Wren API

Web 版と同じ API に加えて、Android 固有の **`AppLauncher`** があります。

### `AppLauncher`（Android のみ）

```wren
// インストール済みか（Android 11+ のパッケージ可視性の範囲で判定）
if (AppLauncher.canOpenPackage("com.android.settings")) {
  AppLauncher.openPackage("com.android.settings")   // アプリを直接起動
}

// URI を開く。第 2 引数で特定アプリに固定できる
AppLauncher.openIntent("geo:35.6812,139.7671?q=Tokyo+Station", "com.google.android.apps.maps")
AppLauncher.openIntent("mailto:hello@example.com")
AppLauncher.openIntent("intent:#Intent;action=android.settings.APPLICATION_DETAILS_SETTINGS;end")
AppLauncher.openIntent("android.settings.WIFI_SETTINGS")   // アクション名

AppLauncher.packageName()   // 自分自身のパッケージ名
```

| メソッド | 戻り値 | 動作 |
|---|---|---|
| `canOpenPackage(package)` | Bool | 起動可能な Intent があるか。未インストール・不可視なら `false` |
| `openPackage(package)` | – | `getLaunchIntentForPackage` で起動。無ければ `UI_API_ERROR` |
| `openIntent(uri)` / `openIntent(uri, package)` | – | `intent:` URI / スキーム付き URI / アクション名を解釈して起動 |
| `packageName()` | String | ホストアプリのパッケージ名 |

- パッケージ名は `com.example.app` 形式のみ受け付けます（不正なら `UI_API_ERROR`）。
- 起動できない場合（未インストール・非公開・ハンドラ無し）は Wren の例外として
  `UI_API_ERROR` が返り、アプリは落ちません。`canOpenPackage` で先に確認するのが定石です。
- **Android 11+ の可視性**: ホストアプリの `AndroidManifest.xml` の `<queries>` に、
  起動したいパッケージ／Intent を宣言してください（デモは
  `android/app/src/main/AndroidManifest.xml` に Settings・Chrome・Gmail・Maps・Dialer・Camera・Clock・Play を宣言済み）。

`Location.open("app://com.android.settings")` も同じ経路でアプリを起動します
（`http(s)` は従来どおりブラウザ）。

### その他の API

`UI.set/get/show/hide/navigate/back/canBack/alert/toast/log`、`State`（バインディング）、
`Storage.set/get/remove/clear`（SharedPreferences）、`HTTP.get`（`HttpURLConnection`、コールバック）、
`I18n.locale/setLocale/t`、`Clipboard`、`Download`、`Device`、`Location`、`Notify`、
`DOM.create/createFromXml/append/prepend/insertBefore/replace/remove/clear/setContent/setAttr/getAttr/removeAttr/setText/getText/exists/children/parent/on`
（`UI.setText` / `UI.setAttr` 相当は Web 版と同じく `DOM.setText` / `DOM.setAttr`）。

## テスト

`./gradlew testDebugUnitTest` で 46 件。主な内容:

- `ParserTest` — 要素・属性・エンティティ・断片・エラー位置
- `ValidatorTest` — 属性型、`radius` 禁止、親子規則、重複 id / value、slider/progress の相関、DOM 属性変更
- `I18nTest` — ロケール検出、フォールバック、`@string/key` 展開、切替エラー
- `WrenEngineTest` — **実際の Wren wasm を Chicory で実行**し、UI API・数値/真偽値・Storage・I18n・
  `AppLauncher` の foreign バインディング・ホスト例外の伝播・コンパイルエラーの行番号を確認
- `RuntimeTest` — counter の起動・クリック・入力バインディング、画面遷移と戻る、i18n のライブ切替、
  DOM の追加/編集/削除/動的イベント、Storage の永続化、HTTP コールバック、エラー報告、
  リポジトリの Example（counter / kit / http-time / navigation / expressive / showcase / brand-theme /
  dialog / components / app-launcher）が Android ランタイムで起動すること
- `AppLaunchPolicyTest` — パッケージ名検証、`IntentSpec`（MAIN / VIEW / ACTION / URI）の組み立てとエラー

## 既知の制約

- `minSdk 26`（Chicory の要件）。
- `Notify.requestPermission` はホスト Activity の権限フローを代行しないため、現在の許可状態を返します。
- `Download` は API 29+ で MediaStore の Downloads、それ以前はアプリ専用外部領域に保存します。
- 画面遷移アニメーションは Compose 標準の切り替えで、Web 版のクロップ＋長辺スケール表現とは異なります
  （`transition` 属性は受理・検証しますが、Android では簡略化）。
- `image` の `src` はアプリ相対パス（asset）に対応。ネットワーク画像は未対応です。
