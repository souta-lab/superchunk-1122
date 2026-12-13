# 転写記録 q-superchunk-port-0248 (2026-12-13)

上流 SuperChunk (NeoForge 1.21.1) の `PregenMemoryGate` + pregen 状態確認 + `/sc`
コマンド基盤を 1.12.2 (Cleanroom/Forge) 側へ転写。**未検証の転写**（コンパイル確認・
実行確認なし、指示どおり）。

## 作成・変更したファイル

- 新規 `src/main/java/dev/superchunk/pregen/PregenMemoryGate.java`
  — 上流 `dev/superchunk/pregen/PregenMemoryGate.java` (176行) の転写。
- 新規 `src/main/java/dev/superchunk/command/ScCommand.java`
  — 上流 `dev/superchunk/com/ishland/c2me/server/utils/common/C2MECommands.java`
  (43行) の `/c2me` 基盤を `CommandBase` な `/sc` へ読み替え。
  サブコマンド `pregen` / `diag`。
- 変更 `src/main/java/dev/superchunk/SuperChunkMod.java`
  — `onPreInit` で `PregenMemoryGate.init()`、新規 `onServerStarting`
  (`FMLServerStartingEvent`) ハンドラで `event.registerServerCommand(new ScCommand())`
  + ゲート状態の再ログ。
- 変更 `src/main/java/dev/superchunk/scheduler/TerrainPrefetchPool.java`
  — `runSingle` / `runBatch` の入口で `PregenMemoryGate.await()` を呼ぶ結線
  （import 1行 + 呼び出し2箇所のみ。ロジック無変更）。

## 上流からの逸脱点

### PregenMemoryGate
- ロガー: SLF4J (`LoggerFactory`) → Log4j2 (`LogManager.getLogger("SuperChunk-Pregen")`)
  （1122 側の流儀）。`warn()` の文面は Chunky 向けの案内
  （`pregen.chunkyWorkingCount` を下げよ）を 1122 の実在するノブへの案内に置換。
- ゲート判定のコア（2指標 AND 判定・4s floor ウィンドウ・`HELD_INTERVAL_MS=50`
  のスリープ・60s 間隔 warn・`-Dsuperchunk.pregen.memoryGate[.threshold]`）は上流そのまま。
- 追加（上流に無い状態確認面、`/sc pregen` 用）: `init()`（ブートログ1行）、
  `isEnabled()/threshold()/heldCount()/maxHeapBytes()/usedHeapBytes()/
  survivedBytes()/floorBytes()/isUnderPressure()/describeStatus()`。
  `await()` が実際に保持した回数を数える `heldCount` カウンタも追加。
  `isUnderPressure()/floorBytes()` は単なる読み取りではなく floor ウィンドウへ
  現在値を記録する副作用を持つ（ゲート判定時と同じ記録。javadoc に明記）。

### 結線（Chunky 連携の読み替え）
- 上流 `SuperChunk.java` 自体に `PregenMemoryGate` への参照はない。結線は
  `mixin/compat/MixinChunkyGenerationTask`（`@Pseudo`, 対象
  `org.popcraft.chunky.GenerationTask`、`Semaphore.acquire()` の直前に注入し
  `require=0`）である。
- 1122 に Chunky は無いため、フック位置は自前のプリフェッチ生成入口
  （`TerrainPrefetchPool.runSingle` = 単発、`runBatch` = バッチ1回につき1回）に
  読み替えた。`await()` はワーカー（プール）スレッドから呼ばれる形になり、
  上流の「Chunky のタスクスレッドから・サーバースレッド禁止」と同型。
- `SuperChunkMod` 側はライフサイクル結線として、preInit と server starting の
  両方で `PregenMemoryGate.init()` を呼ぶ（上流相当の「起動時にゲートが武装している」
  確認ログ）。ゲート自体はスレッドも登録も持たないため、init は状態ログのみ。
- `compat/ByePregenCompat.java` は精読したが、`PregenMemoryGate` / Chunky との
  結線は含まれていない（`byepregen` モッドと移転済み C2ME の fluid 後処理設定の
  互換処置が本体）。1122 側には移転済み C2ME 設定体系が無いため転写対象なし。
- 上流 `SuperChunkConfig.applyChunky()` が `pregen.memoryGate` プロパティを
  `-Dsuperchunk.pregen.memoryGate` へ受け渡す結線があるが、1122 の config は
  record 形式で当該キーが無い。config へのキー追加は本作業の範囲外としたため、
  1122 では `-D` 系（`superchunk.pregen.memoryGate` / `.threshold`）のみ有効。
  `pregen.chunkyWorkingCount` は Chunky 不在のため不転写（env 変数自体は
  1122 側に読み手が居ない）。

### /sc コマンド（C2MECommands の読み替え）
- Brigadier (`CommandDispatcher` / `Commands.literal`) は 1122 に無いため
  `net.minecraft.command.CommandBase` へ全面読み替え。引数解析は文字列分割
  （`args[0]` のサブコマンド名）のみ。
- 登録経路: 上流 `MixinCommandManager`（`Commands.<init>` への mixin 注入で
  `C2MECommands.register(dispatcher)`）→ 1122 は `FMLServerStartingEvent.
  registerServerCommand(...)`。
- 権限: 上流の `requires(source -> source.hasPermission(2))` を
  `getRequiredPermissionLevel() == 2` で保持。
- 上流の `/c2me` ツリー内容は、実行可能なブランチが dev-only の空 `debug`
  リテラルだけで、`notick` / `mobcaps` は notickvd モジュール未マージのため
  コメントアウト済みだった。それら空転写はせず、指示どおり `pregen`（ゲート
  状態表示）と `diag`（状態サマリの受け口）を持つ形にした。
  `FMLLoader.isProduction()` ゲートも不転写（空ブランチ用だったため）。
- `diag` はゲート状態 + 読み込み済み `SuperChunkConfig` の要約を表示する。
  `TerrainPrefetchPool` のカウンタ類には到達できない（プールは
  `ChunkProviderServerMixin` の static map に per-provider で保持され、
  グローバルなレジストリ/アクセサが存在しない）ため、推測で数字を作らず
  その旨をコマンド出力に明記した。レジストリの新設は本作業の範囲外。
- タブ補完は第1引数のサブコマンド名のみ（`getTabCompletions`）。

### Java 流儀
- 新規2ファイルは record 等の新構文を使っていない（ゲートは静的状態のみ、
  コマンドは通常クラス）。既存ファイルの流儀（Log4j2）には合わせた。

## 未検証であることの明示

指示どおりコンパイル確認は行っていない。想定される確認ポイント:
`FMLServerStartingEvent.registerServerCommand` / `CommandBase` の
`getRequiredPermissionLevel` / `getTabCompletions` 署名（1122 Forge API）/
`TextComponentString` の存在。これらは転写時に 1122 の API 形状として
既知のものとして書いているが、実コンパイルでの裏取りは後続作業に残る。
