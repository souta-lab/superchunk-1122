# SuperChunk 1.12.2 Phase 2B GPU 後継6（GPU 有効化条件の実測判定・交点特定）

2026-12-05 20:00–20:02 JST · `superchunk-gpu7-1205` · `q-superchunk-port-0012`
前任記録: `SUPERCHUNK-PHASE2B-GPU6-PC-2026-12-05.md`（全次元ビット一致合格。ただし Overworld default warm OpenCL p50 2.832 ms > vanilla 1.710 ms）

## 前提の原典確認

- 本番経路 `OverworldGpuTerrain.tryGenerate` はチャンクごとに同期で `GpuTerrainBatcher.tryGenerateGpuBatch` を **K=1** で呼ぶ。`GpuConfig` の `batchLimit`（既定32）/`batchWindowMicros`（既定500）は config 読み込みとテンプレート出力にしか現れず、呼び出し側では未使用（grep 原典確認済み）。
- したがって「GPU が vanilla を上回る条件」はバッチサイズ K の関数として測るのが正しい対象になる。

## 実測（PC NEO 実走）

- fixture-pc-slot2 を取得（lanechat #30938）し、PC で新規ベンチ `Mc1122BatchBenchTest`（`GpuTerrainBatcher.generateBatch` を K=1,2,4,8,16,32,64,128 で直接駆動）を1回実行。原典: PC `~/junit-direct7.log`（実行スクリプト `~/run-junit-gpu7.sh`、gpu5 と同形・対象クラスとログ名のみ差し替え）。EXIT=0、tests successful 1 / failed 0。
- デバイス: Intel(R) UHD Graphics 630 / OpenCL 3.0 NEO（driver 24.35.030872）/ CU=23 / fp64=true。
- 手順: K ごとに warmup 3 バッチ後、標本は per-chunk 換算で reps = max(5, 256/K) バッチ（K=1 で256標本 〜 K=128 で5標本）。biome base/variation は全チャンク一様値（0.5 / 0.2、カーネルの計算量は biome 値に依存しない定数時間ノイズ演算のため時刻への影響なし）。全 K で `usedGpu=true` を assert（CPU フォールバック混入なし）。
- 比較相手 vanilla: 同一 PC・同一デバイス・同日の前任実走 `~/junit-direct6.log` の Overworld default vanilla p50 **1.710 ms/chunk**（128 chunks、本番経路 `setBlocksInChunk` 実測）。本ベンチは batcher 単体計測のため、本番 K=1 の 2.832 ms との差 ≈0.39 ms が `OverworldGpuTerrain` 側の接着コスト。

## 結果（per-chunk p50、warm）

| K | p50 (ms/chunk) | p95 (ms/chunk) | vanilla 1.710 ms との比 |
|---|---|---|---|
| 1 | 2.442 | 2.595 | 1.43x 遅い |
| 2 | 1.155 | 1.194 | **0.68x（ここで逆転）** |
| 4 | 0.645 | 0.662 | 0.38x |
| 8 | 0.351 | 0.397 | 0.21x |
| 16 | 0.247 | 0.362 | 0.14x |
| 32 | **0.187** | 0.195 | **0.11x（最小）** |
| 64 | 0.210 | 0.241 | 0.12x |
| 128 | 0.216 | 0.230 | 0.13x |

- 固定費モデル: バッチ時間 ≈ 2.26 ms + 0.18 ms × K（K=1 と K=32 の2点からの線形近似）。支配項は K=1 ではディスパッチ＋バッファ確保＋readback の固定費。
- **交点: K>=2 で GPU が vanilla を上回る。最適は K=32（0.187 ms/chunk、vanilla の約 9.1 倍速）。** K=64 以降は readback 量の増加で微増し横ばい。

## 判定とコード反映

- `gpu.enabled` 既定: **false のままが正**（根拠を `GpuConfig.defaults()` のコメントに明記）。理由: 現行の唯一の本番呼び出しは K=1 同期ディスパッチで、実測で vanilla より遅い。既定で有効化するとワールド生成が遅くなる。
- 分岐閾値の反映（VM 正本＋PC ツリーへ同期、PC で javac コンパイル確認 COMPILE_OK）:
  - `src/main/java/dev/superchunk/gpu/GpuTerrainBatcher.java`: 定数 `MIN_EFFICIENT_BATCH_CHUNKS = 2` と `OPTIMAL_BATCH_CHUNKS = 32` を新設し、実測条件（相手・デバイス・原典ログ）を javadoc に固定。
  - `src/main/java/dev/superchunk/gpu/GpuConfig.java`: `defaults()` に上記判定の根拠コメント。`batchLimit` 既定 32 は実測最適と一致するため変更なし。
- バッチャ本体に K<2 のハードゲートは入れていない: `Mc1122LiveOpenCLTest`（q-0011 合格の原典）が K=1 の GPU 経路そのものを検証対象としており、ゲートを入れるとその契約を壊すため。閾値の実効化はバッチング呼び出し側の実装とセットで行う（後継項目）。

## 後継

- 本番経路のバッチング化: `OverworldGpuTerrain` にチャンクキューを実装し、`batchLimit`（32）/`batchWindowMicros`（500）の範囲で蓄積してから `generateBatch` する。これが入れば GPU 経路が本番でも vanilla の約9倍（K=32 実測）になる見込み [見積: 接着コスト込みでも 0.2–0.6 ms/chunk 圏]。キューへ enqueue 済み（下記完了処理参照）。

## 完了処理

- fixture-pc-slot2 は実測直後に release（lanechat #30943）。
- ベンチテスト `src/test/java/dev/superchunk/gpu/Mc1122BatchBenchTest.java` は VM 正本と PC ツリーの両方に配置済み。
- DeepSeek 使用: なし（ベンチ設計・実測・原典確認が単一レーンで完結し、並行できる大量処理が無かったため）。
