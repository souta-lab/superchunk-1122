# SuperChunk 1.12.2 Phase 2B GPU 後継4（修正済みカーネルの実カーネル再検証）

2026-12-05 · `superchunk-gpu5-1205` · `q-superchunk-port-0011`
前任記録: `SUPERCHUNK-PHASE2B-GPU4-PC-2026-12-05.md`（座 = `mc_java_float_div` の NEO demote、volatile double 経由に修正、マイクロプローブ全項目ビット一致）

## 状態（着任時点の原典確認）

- VM 正本 `src/main/resources/assets/superchunk/kernels/mc1122_noise.cl` に volatile 修正あり（65–74 行、根拠コメント付き）。
- PC ツリー `~/superchunk-test/superchunk-1122` の src 側・`build/resources/main` 側の両方に volatile あり（grep 各 3 件）。実走は build/resources 側を読むため、同期漏れは無い。
- 修正前の実走結果（PC `~/junit-direct5.log`、18:02）: Overworld は density index 198 で 1 件目の不一致、End は chunk 0 density index 0 で不一致、**Nether は K=128 で exact**。両テストとも失敗（EXIT=1）。これが修正後の比較対象。

## JUnit 直接実行の classpath 再構成（解決済み）

前任が残した「正確な classpath 再構成が残作業」は、PC 上の実績ファイルで解決した:

- 起動スクリプトの正本形: PC `~/run-junit-gpu3.sh`（direct5 を回したもの）。
  - classpath は PC `~/testcp.txt` の `CPBEGIN`〜`CPEND` 区間を `sed` で抽出（build/classes/java/{test,main,patchedMc,mcLauncher,…}＋Gradle キャッシュの全依存 jar）。
  - 実行: Java 21 (`/usr/lib/jvm/java-21-openjdk-amd64/bin/java`)、`-Dsuperchunk.test.requireOpenCL=true -Dsuperchunk.test.deviceFilter=UHD -Dorg.lwjgl.opencl.libname=libOpenCL.so.1 -Dorg.lwjgl.librarypath=/home/s0u7a/lwjgl-natives/linux/x64/org/lwjgl`、`-jar ~/junit-console.jar execute --class-path "$CP" --select-class dev.superchunk.gpu.Mc1122LiveOpenCLTest`。
  - Gradle は使わない（Java 25 + downloadFernflower onlyIf 評価で失敗する実績どおり）。
- 後継用に PC `~/run-junit-gpu5.sh` を用意済み（reports-dir=`~/junit-reports6`、ログ=`~/junit-direct6.log` に差し替えただけの同形）。fixture が空けば **この1コマンドで実走完了** する。
- テストは `@TempDir` を CLProgramCache に使うため、ディスクキャッシュの陳腐化による偽陽性は無い。

## fixture 待ちの経緯

- `fixture-pc-slot2` は 18:36 から `g5-evidence-pc-1205` が G5 証跡 leg 束（q-0258/0260/0261/0263、main jar 基点）で保持中。本レーンは 18:37 に `lc wait` 登録済み（#30838）。
- 本テストはヘッドレス JUnit＋OpenCL で Minecraft インスタンスは使わないが、同一 GPU／CPU を共有するため、leg 計測中の並行実行は計測の正直さを汚す。解放まで実走しないのが正しい。
## 引き継ぎ（本レーンの予算終了時点）

18:53 時点でも slot2 の解放 post は無く（lanechat 最新 #30863 まで確認）、`g5-evidence-pc-1205` の leg 束が継続中。本レーンは実走未実施のまま予算終了のため、`q-superchunk-port-0011` を requeue して引き継ぐ。

後継の残作業は1つだけ: **slot2 が空いたら PC で `~/run-junit-gpu5.sh` を実行し、`~/junit-direct6.log` の結果（Overworld DEFAULT/AMPLIFIED・Nether・End の exact 表記と EXIT=0）を確認して本ファイルへ追記する**。classpath・デバイスフィルタ・キャッシュ条件は全て上記のとおり確定済みで、再調査は不要。

判定基準: 修正前（direct5）は Overworld index 198 と End chunk 0 index 0 で不一致・EXIT=1。修正後は両テスト成功（tests successful 2 / failed 0、EXIT=0）かつ各次元の "exact" 出力が合格条件。

DeepSeek 使用: なし（原典照合と実走準備が中心で、並行できる大量処理が無かったため）。
