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
