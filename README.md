# FRAMEFLOW — SMB Video Library

Windows と Android で NAS 上の動画を検索・再生できる、Kotlin Multiplatform と Compose Multiplatform 製のアプリです。SMB 2/3 の共有フォルダを登録すると、動画の一覧、再生位置、お気に入り、プレイリストを端末内で管理できます。

このリポジトリは Windows 0.4.76、Android 0.3.37 のソースコードです。インストーラー、mpv 本体、実環境の接続設定は含みません。

## はじめに

ビルドには JDK 17、Android SDK Platform 35 と Gradle Wrapper を使います。Android SDK の場所を環境変数 `ANDROID_HOME` またはローカルの `local.properties` に設定してください。Android は API 26 以上が対象です。

### Windows

64 ビット版 VLC 3.x をインストールしてから、リポジトリのルートで実行します。

```powershell
.\gradlew.bat :composeApp:run
```

mpv を使う場合は、別途用意した `mpv.exe` をタイトルバーの「設定」→「再生」から指定できます。

### Android

```powershell
.\gradlew.bat :composeApp:assembleDebug
```

APK は `composeApp/build/outputs/apk/debug/composeApp-debug.apk` に生成されます。

## 共有フォルダの登録

Windows は「設定」→「ライブラリ」、Android はメニューの「設定・管理」で「SMB共有を追加」を選びます。ホスト、共有名、開始フォルダは別々に入力します。

| 項目 | 入力例 |
|---|---|
| ホスト | `nas.example.invalid` |
| 共有名 | `Video` |
| 開始フォルダ | `Movies` |

読み取り可能なアカウントで接続し、スキャンを実行します。接続情報や認証情報をソースコードに書き込む必要はありません。

## Windows の操作

検索欄と設定ボタンの間の余白で、ウィンドウをドラッグできます。ダブルクリックで最大化・復元、右クリックで操作メニューを開きます。幅が狭いときは虫眼鏡から検索欄を開けます。

| 操作 | キー |
|---|---|
| タイトル・フォルダの検索 | Ctrl + F |
| 接続先の差分更新 | F5 |
| 設定 | Ctrl + , |
| 最前面固定の切替 | Ctrl + Shift + T |
| 小窓への切替・復帰 | Ctrl + Shift + P |

再生欄の四隅をドラッグするとサイズを変更できます。映像上のホイールで前後の動画に切り替え、Ctrl + ホイールで拡大・縮小できます。小窓への切替は映像内のボタンからも操作できます。

## 一覧の集計

Windows と Android のライブラリメニューで「一覧の集計」を開くと、絞り込み後の全動画の本数、全編の合計再生時間、ファイル容量の合計を確認できます。未取得・0・負の値は項目ごとに不明とし、判明分の合計と不明な本数を表示します。

再生時間は合算してから秒未満を切り捨て、正の合計が 1 秒に満たないときは「1秒未満」と表示します。容量は 1,024 進の単位を使い、KiB 以上は小数第 2 位以下を切り捨てて小数第 1 位まで表示します。

## 開発と検証

```powershell
.\gradlew.bat :composeApp:desktopTest :composeApp:compileDebugKotlin
```

この公開版にはアプリ本体、共通・デスクトップの単体テストとビルド用スクリプトを収録しています。端末別の検証記録、Android 実機向けの試験素材、内部検証用パッケージは含みません。外部データを必要とする試験は既定でスキップされます。
