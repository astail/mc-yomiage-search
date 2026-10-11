# CLAUDE.md

Claude がこのリポジトリで作業する際の開発メモ（Paper プラグイン）。

## プラグインの目的

YomiageSearch は、クリエイティブモードでアイテムを**音声で検索**できるようにする。
クリエイティブ画面の検索欄はクライアント内だけで動き、サーバーからは触れない（パケットも来ない）。
そこで、音声認識はブラウザ（Web Speech API）に任せる。プラグインは組み込み HTTP サーバーで認識結果を受け取り、
結果をゲーム内のチェスト GUI で開く。クライアントはバニラのまま（MOD 不要）。

公式の音声入力は無い（ナレーターは出力のみ）。既存 MOD にも「音声でクリエイティブ検索」は無い（2026-10 調査）。

## ビルド要件

- Java 25 + Maven。生成物は `YomiageSearch-1.0.0.jar`。
- 依存（どれも `provided`）:
  - `io.papermc.paper:paper-api:26.2.build.40-alpha`
  - `com.atilika.kuromoji:kuromoji-ipadic:0.9.0`（実行時は `plugin.yml` の `libraries` で Paper が取得する）
- テスト依存は JUnit 5。
- ローカルビルドは `./deploy.sh`（Homebrew `openjdk@25` を想定）。
- JDK 25 が無い Linux 環境では、Docker でビルドできる:
  `docker run --rm --user "$(id -u):$(id -g)" -v "$PWD":/work -v ~/.m2:/m2 -w /work maven:3-eclipse-temurin-25 mvn -B -Dmaven.repo.local=/m2/repository clean package < /dev/null`

## アーキテクチャ構成

- **YomiageSearchPlugin**: 本体（`JavaPlugin` 兼 `Listener`）。担当は次の通り。
  - config の読み込み
  - アイテム名索引の構築（`rebuildIndex`）
  - HTTP サーバーの起動・停止
  - 検索の実行（`search`。メインスレッド専用）
  - GUI クリックの処理とログアウト時のトークン破棄
- **YomiageSearchCommand**: `/ys`（リンク発行）・`/ys <言葉>`（文字検索）・`/ys reload`。
- **VoiceWebServer**: JDK 標準 `com.sun.net.httpserver.HttpServer`。次を受け持つ。
  - `GET /` でページを返す。
  - `POST /api/search` で検索を受け付ける。
  - トークン（プレイヤー → ランダム 144bit、TTL 付き、プレイヤーごとに 1 つ）を管理する。
  - 検索は `searchHandler` 経由で本体に渡す。本体は `callSyncMethod` でメインスレッドに渡し、最大 5 秒待つ。
- **ItemMatcher**: Bukkit 非依存・不変の検索器。テスト対象。
- **KanaReader**: Kuromoji で文字列を読み（カタカナ）に変換する。
- **LangDownloader**: 言語ファイルを Mojang の asset から取得してキャッシュする。
  取得経路は version_manifest_v2 → バージョン JSON → assetIndex → `resources.download.minecraft.net/<hash 先頭2>/<hash>`。
- **SearchGui**: `InventoryHolder` 実装の 54 スロットのチェスト。クリックはすべてキャンセルし、複製を `addItem` で渡す。
- **web/index.html**: 音声検索ページ。認識言語の `{{SPEECH_LANG}}` は配信時に置換する（`ja_jp` → `ja-JP`）。
  `maxAlternatives=5` の全候補を送る。文字検索フォームも付いている。

## 設計上の要点

- **言語ファイルは同梱しない**: Mojang の asset を再配布しないため、初回に公式配布元から取得する。
  キャッシュ先は `plugins/YomiageSearch/lang/<MCバージョン>/<lang>.json`。
  取得に失敗したら、英語の整形名（`diamond sword`）だけで検索する。
- **索引は 2 段階で作る**: `onEnable` ではまず英語名だけの索引を同期で作る。
  そのあと非同期で言語ファイルと Kuromoji を読み込み、索引を作り直す。
  `matcher` と `displayNames` は volatile で差し替える。
- **採点**（`ItemMatcher.score`。正規化した文字列どうしで比べる）:
  - 完全一致 100
  - 前方一致 80
  - 部分一致 60
  - 発話の中に名前が含まれる 50（名前が 3 文字以上のときだけ。「いし」が「まるいし」に誤爆するのを防ぐため）
  - 2-gram の Dice 係数 0.5 以上なら ×40
  - 同点なら名前が短い方を上にする。
- **正規化**: NFKC → 小文字化 → カタカナをひらがなに → 文字・数字・「ー」以外を除去。漢字はそのまま残す。
- **読みでの照合**: 日本語のときは、名前と発話の両方を `KanaReader` で読みに変換し、表記と読みの両方を索引・クエリに入れる。
  例: たいまつ → 松明、さぎょうだい → 作業台。
  Kuromoji が読み込めない（`LinkageError`）ときは、読みなしで動き続ける（`createKanaReader`）。
- **マイクは secure context 必須**: ブラウザは https か localhost でしかマイクを許可しない。
  `public-url` はブラウザから見た URL。リモートのサーバーでは HTTPS 化が必要になる（README に Tailscale serve などの例）。
  ページは `isSecureContext` を見てマイクを無効にし、文字検索だけ使えるようにする。
- **権限・モード**:
  - `require-creative`（既定 true）なら、検索と受け取りの両方でクリエイティブかを確認する。受け取りはクリック時にも再確認する。
  - 権限は `yomiagesearch.use`（true）と `yomiagesearch.manage`（op）。
- **HTTP の入力制限**:
  - 本文は 8KB まで。
  - 候補は 5 件まで、1 候補 100 文字まで。
  - トークンが無効なら 401。

## 既知の制限

- クリエイティブ画面の検索欄そのものには入力できない。直接入力するにはクライアント MOD（Fabric）が必要。
- 言い換え（白い羊毛 → 白色の羊毛）は当たらないことがある。読み「はくしょく」と「しろい」が一致しないため。
- 実験的機能フラグで無効なアイテムも候補に出る可能性がある（未対処）。
- Paper 26.2 は experimental（alpha）。

## 検証メモ

- `mvn -B clean package` でビルドし、JUnit（`ItemMatcherTest`。正規化・採点・読みでの照合）を実行する。
- 実際の読み込みは Docker で確認した。
  - 構成: `itzg/minecraft-server:java25`、`TYPE=PAPER` / `VERSION=26.2` / `PAPER_CHANNEL=experimental`。
  - 確認したログ: `SpigotLibraryLoader` での Kuromoji 取得、`アイテム名（ja_jp / 26.2）を読み込みました: 1536 件`。
  - 確認した HTTP 応答: `GET /` は 200、不正なトークンは 401、不正な JSON は 400。
- ログインしてから GUI が開くまでの通し動作は、実クライアントで手動確認する。
  手順: `/ys` → リンク → 発話 → チェストが開く → クリックで受け取り。

## リリース手順

- セマンティックバージョニング。`v*` タグの push で GitHub Actions がビルドし、リリースに jar を添付する。
- バージョンを上げるときは、次の場所のファイル名・バージョンを揃える:
  - `pom.xml` の `<version>`
  - `plugin.yml` の `version`
  - README / deploy.sh のファイル名
