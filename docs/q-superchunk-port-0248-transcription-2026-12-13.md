# q-superchunk-port-0248 転写報告 — C2ME enhanced_autosave + mid-tick chunk tasks (2026-12-13)

未検証の転写（コンパイル確認なし・実行テストなし）。転写元は上流 SuperChunk 同梱 C2ME
`com/ishland/c2me/opts/scheduling/` 配下7ファイル＋ `common/Config.java`。

## 作成・変更したファイル

新規作成（作業ツリー `sc1122-ops248`）:

- `src/main/java/dev/superchunk/scheduler/ServerMidTickTask.java`
  — 上流 `common/ServerMidTickTask.java`。引数 `ServerLevel` → `WorldServer` に置換。
- `src/main/java/dev/superchunk/scheduler/ChunkLoaderIdleAutosave.java`（追加ヘルパー、要下記逸脱）
  — 上流 `common/idle_tasks/IThreadedAnvilChunkStorage.java`（`c2me$runOneChunkAutoSave()`）。
- `src/main/java/dev/superchunk/mixin/server/EnhancedAutosaveServerMixin.java`
  — 上流 `mixin/idle_tasks/autosave/enhanced_autosave/MixinMinecraftServer.java`。
- `src/main/java/dev/superchunk/mixin/server/EnhancedAutosaveChunkLoaderMixin.java`
  — 上流 `mixin/idle_tasks/autosave/enhanced_autosave/MixinThreadedAnvilChunkStorage.java`。
  対象は指示どおり `AnvilChunkLoader`。
- `src/main/java/dev/superchunk/mixin/server/MidTickServerMixin.java`
  — 上流 `mixin/mid_tick_chunk_tasks/MixinMinecraftServer.java` ＋後述の統合分。
- `src/main/java/dev/superchunk/mixin/server/MidTickChunkProviderMixin.java`
  — 上流 `mixin/mid_tick_chunk_tasks/MixinServerChunkManager.java`。対象は指示どおり `ChunkProviderServer`。
- 本報告ファイル（この md）。

変更:

- `src/main/resources/mixins.superchunk.json` — "mixins" 配列へ4エントリ追加
  （`server.EnhancedAutosaveServerMixin`, `server.EnhancedAutosaveChunkLoaderMixin`,
  `server.MidTickServerMixin`, `server.MidTickChunkProviderMixin`）。
  `server.ChunkProviderServerMixin` の直後に並べた。
- `SuperChunkConfig` は改変していない（指示どおり）。`SuperChunkMixinPlugin` も改変していない
  （新規4件は全て `dev.superchunk.mixin.server` パッケージなので、既存の CubicChunks スタンドダウン
  （`.mixin.server.` を対象）がそのまま効く）。

## 上流からの逸脱点

### 置換した対象名・シグネチャ

- `ServerLevel` → `WorldServer`（全ファイル）。`getAllLevels()` → `MinecraftServer.worlds` 配列 shadow。
- `MinecraftServer.nextTickTimeNanos` / `ServerTickRateManager` / `haveTime()` →
  1.12.2 の `currentTimeMillis` shadow ＋ 50ms tick pacing 近似（reserve 1ms の意図を維持）。
- `getPendingTasksCount()` → `scheduledTasks` List shadow の size 判定。
- `ServerChunkCache.getMainThreadExecutor().pollTask()`（上流 mid-tick の実行本体）→
  1.12.2 に task executor が無いため `MinecraftServer.pollTask()` shadow 呼び出しに置換。
  `world` 引数は throttling/thread チェックのみに使い、実質未使用。
- `ChunkMap.saveChunkIfNeeded(ChunkHolder)` ＋ `visibleChunkMap`/`updatingChunkMap` イテレータ →
  `AnvilChunkLoader.writeNextIO()` 1回ポンプ（pending が1減ったら true）。スナップショット側は
  バニラ経路（`ChunkProviderServer.tickChunks` 内の `saveChunk`）のまま。
- MixinExtras `@ModifyReturnValue` → plain `@Inject` RETURN + `CallbackInfoReturnable`
  （1.12.2 側既存コードに MixinExtras 使用例なしのため流儀に合わせた）。
- `c2me$` 前缀 → `superchunk$` 前缀（1.12.2 側流儀）。

### 統合・削除した箇所（理由付き）

- 上流 `MixinServerWorld`（`tickBlock`/`tickFluid` RETURN）: **削除**。
  1.12.2 `WorldServer` に該当メソッド分割がなく、MinecraftServer mixin からも hook 不可
  （別 mixin ファイルが必要で、本指示の納品リスト外）。理由は `MidTickServerMixin` javadoc に明記。
- 上流 `MixinWorld`（`guardEntityTick` TAIL）: **削除**。同上（1.12.2 に `guardEntityTick` なし、
  対象が MinecraftServer でない）。
- 上流 `MixinServerChunkManager` の per-chunk INVOKE 点: `ChunkProviderServer.tickChunks` の
  RETURN inject に粗く置換（1.12.2 側の INVOKE target 文字列が未検証のため）。
- 上流 `MixinThreadedAnvilChunkStorage.onTick`（`ChunkMap.tick` RETURN のイテレータ刷新）:
  **削除**。`AnvilChunkLoader` に tick メソッドがない。
- `mainThreadExecutor.isSameThread()` ガードと `level.noSave()` ガード（loader mixin 側）: **削除**。
  1.12.2 `AnvilChunkLoader` は executor も level も持たない。server-thread 制約は呼び出し側
  （`EnhancedAutosaveServerMixin` の `serverThread` チェック）で担保する形にした。
- 上流 `SkeinCompat.isDimensionPhaseActive()` ガード（enhanced_autosave server 側）: **削除**。
  1.12.2 側に相当する並列ディメンション機構がないため。

### 追加したヘルパー（納品リスト外1点）

- `scheduler/ChunkLoaderIdleAutosave.java`: 上流 `common/idle_tasks/IThreadedAnvilChunkStorage.java`
  の転写。interface がないと server mixin が target インスタンス経由で loader mixin のメソッドを
  呼べないため追加した。`scheduler` パッケージ置き場の流儀（`ServerMidTickTask` と同居）に従った。

### 有効化トグル

- 上流 `Config.autoSaveMode`（default ENHANCED）／`Config.midTickChunkTasksInterval`
  （default 100_000ns、-1 で無効）に対応するキーが `SuperChunkConfig` に存在しないため、
  両 mixin とも定数 `true` ＋ interval 100_000ns 定数＋コメントで置いた。config 側は改変していない。

### TODO(q-0248) 箇所（検証が必要な対象名）

- `EnhancedAutosaveServerMixin`: `serverThread`, `pollTask()`, `scheduledTasks`,
  `currentTimeMillis`, `worlds`, `WorldServer.getChunkProvider()`。
- `MidTickServerMixin`: `serverThread`, `pollTask()`。
- `MidTickChunkProviderMixin`: `ChunkProviderServer.tickChunks`（名前・シグネチャ自体未検証）、
  `WorldServer.getMinecraftServer()`。
- いずれも MCP stable_39 名で書き、SRG 名は未確認。

### 重なり・矛盾候補（指示どおり報告のみ、統合はしていない）

- `MidTickChunkProviderMixin` と既存 `server.ChunkProviderServerMixin` は同対象
  （`ChunkProviderServer`）だが注入メソッドが異なる（`tickChunks` vs `provideChunk`）ため
  注入点の重なりはない。別名で並べた。両者とも `server.` パッケージなので CubicChunks
  スタンドダウンは揃って効く（半適用のペアにはならない）。
- `EnhancedAutosaveChunkLoaderMixin` と既存 `chunkio.AnvilChunkLoaderMixin` は同じ
  `AnvilChunkLoader.writeNextIO()` を叩く。async chunk IO 有効時は既存 mixin が HEAD で
  全件 drain（同期 await 付き）するため、「idle 時に1チャンクずつ」の平準化意図が崩れる候補。
  また本 mixin は指示どおり `server.` パッケージ配置のため、UniversalTweaks スタンドダウン
  （`chunkio.` のみ対象）が効かず、UT の `writeNextIO` hook と同居しうる非対称性がある。
  いずれも上流形を優先して写し、プラグイン側の改変はしていない。

## 未検証事項

- コンパイル未確認（指示どおり実施していない）。
- 上記 TODO の対象名・フィールド・シグネチャは全て未検証。特に `tickChunks` の存在/シグネチャ、
  `getMinecraftServer()` の名称、`scheduledTasks`/`currentTimeMillis`/`worlds` の実在と型。
- ランタイムでの autosave 平準化・mid-tick polling の効果は未測定。
