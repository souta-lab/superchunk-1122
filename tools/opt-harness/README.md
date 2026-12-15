# SuperChunk 最適化ハーネス (superchunk-optloop-1213)

入力と出力を固定し、候補コードの良し悪しを機械判定するためのハーネス。
最適化ループ (Neon) はこのゲートを通った変更だけを採用できる。

## 構成

- `src/test/java/dev/superchunk/gpu/OptCorpus.java` — コーパスのケース定義・
  ハッシュ計算・CPU twin / VK 実行。ケースは (seed, settings, chunks) を固定し、
  期待出力は CPU twin (`Mc1122CpuReference`) の heightmap raw bits + primers の
  SHA-256 で固定する。
- `src/test/resources/optharness/corpus-manifest.txt` — 凍結した公開コーパス。
  **このファイルと下記の保護対象は最適化ループが変更してはならない。**
  ハッシュを現行コードに合わせて再生成することはゲートの自己否定であり禁止。
- `src/test/java/dev/superchunk/gpu/OptGateTest.java` — bit-exact ゲート。
  全ケースで (1) CPU twin の出力ハッシュが凍結ハッシュと一致すること
  (オラクル自体のドリフト検出)、(2) VK 候補の出力ハッシュが一致すること、
  の両方を要求する。1件でも不一致なら候補は棄却。
- `src/test/java/dev/superchunk/gpu/OptBenchTest.java` — スコア計測。
  対象ケースを warmup 2 reps の後に 7 reps 計測し、中央値の per-chunk 時間を
  スコアとする (q-0237 の VkBatchSteadyBenchTest と同じ host 側 nanoTime 方式)。

## ホールドアウト (過適合対策)

公開コーパスとは別に、ループへ公開しないホールドアウトコーパスがある。
その manifest はリポジトリ外 (`~/workspace/night-queue/superchunk-optloop-1213/
holdout-manifest.txt`) にあり、ケースの seed は同ディレクトリの salt から
導出される。ゲート/ベンチは `-Dsuperchunk.opt.manifest=<path>` で外部
manifest を読める。

採用条件にはホールドアウトでも bit-exact を通ることに加え、ホールドアウトの
per-chunk 改善率がコーパス改善率の 50% 以上であることを含める。コーパス専用の
出力キャッシュ等のズルは、ホールドアウトでは速くならないため構造的に弾かれる。
加えて候補 diff が保護対象ファイルに触れていたら自動棄却する。

## 保護対象 (ループが触ったら自動棄却)

- `src/main/java/dev/superchunk/gpu/Mc1122CpuReference.java` (オラクル)
- `src/main/java/dev/superchunk/gpu/Mc1122NoiseParity.java` (入力生成)
- `src/test/java/dev/superchunk/gpu/OptCorpus.java` / `OptGateTest.java` / `OptBenchTest.java`
- `src/test/resources/optharness/corpus-manifest.txt`
- `build.gradle.kts`

## 使い方 (PC / RX 6400 で実行)

ゲートとベンチは別々の gradle 実行で回すこと (同一 JVM 実行に混ぜると
backend のライフサイクル共有で skip/SIGSEGV になる既知の問題がある、
q-0237 RESULT 参照)。ドライバ `~/workspace/night-queue/superchunk-optloop-1213/
run-opt-round.sh` が同期・保護チェック・ゲート・ベンチ・台帳記録までを通す。

手で回す場合:

```
./gradlew cleanTest test --tests "dev.superchunk.gpu.OptGateTest" \
  -Dsuperchunk.test.requireVulkan=true
./gradlew cleanTest test --tests "dev.superchunk.gpu.OptBenchTest" \
  -Dsuperchunk.test.requireVulkan=true -Dsuperchunk.opt.benchCase=C1
```

## 拡張

manifest の `kernel` 列が拡張点。v1 は `overworld` のみ実装済み。
Nether/End は `OptCorpus.runCpu/runVk` に kernel 分岐を足し、ケースを
manifest へ追加する形で第2弾として接続する (フォーマット変更は不要)。

## CPU 側 (拡張、2026-12-13)

VK 側と同じ凍結コーパス/ホールドアウトを使い、本線 CPU 地形生成経路を
対象にする側を追加した。対象は `GpuTerrainBatcher.runOnCpu`、すなわち
`Mc1122CpuReference` (`generateHeightmap` + `setBlocksInChunk`) の
チャンクごとのループで、`OptCorpus.runCpu` がそれをそのまま再現する。
VK 側で `Mc1122CpuReference` がオラクル (保護対象) なのに対し、CPU 側では
本人が最適化対象そのものになる。出力の錨は変わらず凍結 manifest の
ハッシュであり、候補が参照実装を書き換えても出力が bit-exact でなければ
ゲートで落ちる。

- `src/test/java/dev/superchunk/gpu/OptCpuGateTest.java` — CPU 側ゲート。
  全ケースで CPU 経路の出力ハッシュが凍結ハッシュと一致することを要求。
  Vulkan デバイス不要なので VM/CI でも走る。
- `src/test/java/dev/superchunk/gpu/OptCpuBenchTest.java` — CPU 側スコア
  計測。VK 側と同じ方式 (warmup 2 + 7 reps、中央値の per-chunk 時間、
  host 側 nanoTime、テーブル/重み/バッチは事前構築、出力配列の確保は
  計測区間内 = q-0237 の VkBatchSteadyBenchTest の CPU 腕と同じ規約)。
  最終 rep の出力を凍結ハッシュと照合し、計測した計算がゲートの計算と
  同一であることを保証する。`-Dsuperchunk.opt.benchCase` 指定時のみ実行。
- 評価ドライバは `~/workspace/night-queue/superchunk-optloop-1213/
  run-cpu-round.sh`。台帳は `trials-cpu.tsv` / `state-cpu.tsv`、判定条件の
  事前登録は `opt-loop-config-cpu.md` が正本 (採用条件は VK 側と同規則)。
- CPU 側の保護対象は config-cpu 側の一覧が正本。VK 側との差分は
  `Mc1122CpuReference.java` が対象側に回る点だけで、入力生成
  (`Mc1122NoiseParity`)・`OptCorpus`・CPU ゲート/ベンチ・凍結 manifest・
  `build.gradle.kts` は引き続き保護対象。

手で回す場合 (CPU 側はデバイス不要、計測の正は PC):

```
./gradlew cleanTest test --tests "dev.superchunk.gpu.OptCpuGateTest"
./gradlew cleanTest test --tests "dev.superchunk.gpu.OptCpuBenchTest" \
  -Dsuperchunk.opt.benchCase=C1
```
