# mosaicboard for Android（Jetpack Compose ホスト）

同じ `.ui` / Wren アプリを **Android 上でネイティブに描画する**ホスト実装です。
Web 版と同じ UI パーサー・検証規則・状態管理・イベント・i18n・Storage・HTTP・DOM API を Kotlin に移植し、
描画だけを Jetpack Compose に置き換えています。**見た目と動きは Web 版（`renderer/web/`）に合わせてあり、
Material 3 の既定の見た目には寄せていません**（配色・角丸・入力欄・メニュー・トースト・画面遷移）。
Wren VM は Web 版と同じ公式実装（`wren/vendor/wren` を無改変で wasm 化したもの）を、JVM/Android 上で動く
WebAssembly ランタイム **Chicory** で実行します。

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
│   │   ├── Renderer.kt            # Compose レンダラー（ウィンドウ・画面遷移・ツリー対応）
│   │   ├── Widgets.kt             # Web に合わせた各部品（カード・ピル・M2 入力欄・メニュー・トースト…）
│   │   ├── SmoothCornerShape.kt   # Figma 風スクワークル（連続カーブ角丸）とその純粋な幾何
│   │   ├── Motion.kt              # Web と同じ時間・イージング・画面遷移の幾何
│   │   ├── Theme.kt               # ブランドカラー #449966 から Web と同じ配合で配色を導出
│   │   ├── Platform.kt            # プラットフォーム抽象・AppLauncher のポリシー（純粋関数）
│   │   └── AndroidPlatform.kt     # PackageManager / HTTP / Clipboard / 通知 / 保存 / 画像
│   └── src/test/kotlin/...        # JVM 単体テスト（100 件）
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

- **`radius` 属性は存在しません。** 角丸・色・影はすべてレンダラー側が決めます
  （未知の属性はビルド時エラー。`radius="12"` も `raduis="12"` も `UI_UNKNOWN_ATTRIBUTE`）。
- 配色は `manifest.json` の `theme.primary` か `<window primary="#RRGGBB">` から導出（既定 `#449966`）。
- アイコン名は 0f8 の 100 種を検証したうえで、近い Material Icons に割り当てます。

## Web 版と同じ見た目

各部品は Material 3 のウィジェットではなく `Widgets.kt` の自前描画で、`web/style.css` の値をそのまま持っています。

| 対象 | Android |
|---|---|
| 配色 | `Theme.kt` の `MosaicTheme.derive()` が `theme.js` と同じ配合で primary から 24 色を導出（`#449966` 既定） |
| 角丸 | `SmoothCornerShape`（Figma 風の連続カーブ）。カード 20dp、グループ・リスト・ツールバー・トースト 16dp、ダイアログ 24dp、メニュー 20dp、ボタン・チップ・バッジ・FAB アクションはピル（長辺/2 上限）、入力欄は**上端のみ 4dp** |
| 影 | `--mb-shadow-1..4` を dp に読み替え、`Modifier.shadow(…, shape = SmoothCornerShape)` で**スクワークルの輪郭に沿った影**。カードはごく薄い 2 層 |
| ボタン | `filled`（Primary）/`tonal`（Primary Container 中心）/`outlined`（1dp の内側リング）/`text`/`elevated`、size xs〜xl、押下で `scale(0.985)` |
| テキスト入力 | Material 2 風の塗り（`surfaceContainerHigh`）＋下端 1dp の線、フォーカスで `surfaceContainer`＋Primary の下線、キャレットは Primary |
| プルダウン | 同じ M2 風フィールド＋シェブロン回転。メニューは角丸 20dp・**外枠の余白なし**・行の角丸 0・選択中は背景を変えず**右端のチェックだけ** |
| 進捗 | 横長は 6dp トラック＋Primary バー（幅 260ms）、`variant="linear"` は 40% のバーが左から右へループ、不確定は**スネークスピナー**（回転＋円弧の伸縮） |
| トースト | 画面下中央・`inverseSurface`・角丸 16dp・拡大しながらフェード、3.6 秒で自動的に閉じる。**エラートーストは Error 色・アニメなし**・1 行省略 |
| チャット | 受信は Primary Container / 送信は Primary（`onPrimary`）、影なし、送信側だけ右下 4dp |
| コントロール | チェックボックスは 24dp・6dp 角丸＋**パス描画アニメ**、スイッチは 52×32 のトラック＋ノブが 22→24dp で 18dp 移動、ラジオはドットの拡大 |
| リップル | **なし**（`indication = null`）。押下の手応えはスケールのみ |
| レイアウト | ウィンドウ幅 880dp・バー 920dp、カード内 20dp、リスト行 60dp、タブ 48dp、FAB 60dp（右 20 / 下 24）、ボトムナビは本文の兄弟 |

## Web 版と同じ動き

`Motion.kt` が `renderer/web/motion.js` の数値を持ち、`Renderer.kt` が Compose で再生します。

| 対象 | 動き |
|---|---|
| `transition="smooth"` | 押した要素の矩形を実測し、その位置・サイズから**クロップを解きながら**中心へ拡大（`cubic-bezier(0.65, 0.29, 0.01, 1)` / 420ms）。背後は `scale(0.94)` と暗幕（ブラーなし） |
| `transition="fullscreen"` | 新画面は右端から**左 50% クロップ**を解きながら中央へ、旧画面は `-50%` スライド＋暗転 |
| `transition="instant"` | 即時切替 |
| `back()` | smooth / fullscreen とも**逆再生**で元の矩形・元の位置へ戻る（開いたときの矩形を記憶） |
| ダイアログ | 背景 36% の暗幕＋0.92→1 のスケールとフェード（外側タップで閉じる） |
| ボトムシート / サイドバー | 下 / 左からスライド（340 / 320ms、閉じは `cubic-bezier(1, 0, .52, .94)`）＋暗幕 |
| `UI.show/hide` | 高さ＋フェード（240ms）。子は自然な高さで測ってから畳む |
| 数値・テキスト | 数値は増減方向へ上下フェード、それ以外はクロスフェード（180ms） |
| スイッチ / チェック / タブ / ナビ | ノブ移動・パス描画・インジケータのスライド・選択ピルの拡大 |

`transition` の優先順位は **押した要素 → 遷移元の `<window>` → manifest → `smooth`**（Web と同じ）。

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

`./gradlew testDebugUnitTest` で 100 件。主な内容:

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
- `SmoothCornerShapeTest` — 提示された定数と式、公開制御点表、4 辺＋12 本の 3 次ベジェと時計回り、
  矩形内収容、x / y 対称、`r = 短辺/2` の円弧近似、角ごとの半径（上端のみ・1 角のみ 4dp）、ピル、
  退化入力（`w=0` / `h=0` / `NaN` / `r=0` / 半径 > 短辺/2）で NaN が出ないこと
- `MosaicMotionTest` — `transition` の解釈、`radiusCap`、`smoothGeometry`（スケール・中心移動・クロップ・
  ローカル半径・可視矩形）、`cropInsets`、補間、数値の増減方向、時間とイージングの定数
- `RendererTransitionTest` — 前進は押した要素の矩形から始まること、戻りは記憶した矩形への逆再生、
  `instant` はアニメなし、要素の `transition` がウィンドウより優先されること、履歴の深さ
- `MosaicMotionTest` の追加分 — smooth アラートの幾何（長辺スケール・中心移動・クロップ・スケール後の角丸）、
  トリガーより大きいダイアログのクランプ、退化入力
- `SortableListTest` — 行キー（`value` → ラベル → 連番）、bound 値による並び替え（`_applyListOrder` 相当）、
  行を失う/重複する値の無視、`movedKeys`、ドラッグの着地位置（行ごとの高さ・上下端のクランプ）
- `DesignParityTest` — **`web/style.css` / `caret.js` をリポジトリから読んで**、`MosaicDesign` /
  `MosaicShapes` / `MosaicMotion` の数値（本文とタイトルの文字サイズ・行間・字間、角丸スケール、
  ウィンドウバー・カード・リスト行・メニュー・ボタン・チップ・入力欄・ダイアログ・トースト・シート・
  サイドバー・スピナー・FAB の寸法、フォーカスリング、カーソルの移動時間と点滅周期・再開時間）が
  CSS と一致することを検証
- `DesignScreenshotTest` — **Robolectric 上で実際に描画**して PNG を書き出し（`reports/mosaicboard-android-design/`。
  リポジトリ外では `android/runtime/build/screenshots/`）。エミュレータの無い環境でも見た目を確認できる

## 既知の制約

- `minSdk 26`（Chicory の要件）。
- `Notify.requestPermission` はホスト Activity の権限フローを代行しないため、現在の許可状態を返します。
- `Download` は API 29+ で MediaStore の Downloads、それ以前はアプリ専用外部領域に保存します。
- ぼかし（アラートの内容・トリガーの文字、トーストの出入り）は **Android 12（API 31）以上**でのみ描画されます。
  それ以前は同じタイムラインのフェードだけになります（`Modifier.blur` の制約）。
- 影は Web の 2 層 drop-shadow を 1 層のプラットフォーム影で近似しています（高さは CSS のぼけ幅に、
  濃さは CSS の alpha に合わせています）。輪郭はスクワークルのままです。
- `list sortable` は**長押しで行をつかむ**方式です（ブラウザの pointer ドラッグはタッチのスクロールと
  ぶつかるため）。Web の `Alt+↑↓` キーボード並び替えは移植していません（物理キーボード前提のため）。
- `UI.alert` は OK・外側タップで閉じます。Android の戻るキーはアラートではなく画面を戻します
  （ホスト Activity が `runtime.back()` を呼ぶため）。
- `image` の `src` はアプリ相対パス（asset）に対応。ネットワーク画像は未対応です。
- 実機・エミュレータでの目視確認はこの環境では行っていません（APK のビルド・JVM テスト・
  Robolectric による描画キャプチャまで）。
