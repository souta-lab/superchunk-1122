# SuperChunk 1.12.2 Phase 2B GPU 後継5（修正済みカーネルの実走検証・合格）

2026-12-05 19:32–19:33 JST · `superchunk-gpu6-1205` · `q-superchunk-port-0011`
前任記録: `SUPERCHUNK-PHASE2B-GPU5-PC-2026-12-05.md`（実走準備完遂、fixture 待ちで引き継ぎ）

## 実走

- fixture-pc-slot2 を取得（lanechat #30908）し、PC で `~/run-junit-gpu5.sh` を1回実行。SCRIPT_EXIT=0。
- 原典: PC `~/junit-direct6.log`（19:32:53–19:33 実行分）。
- デバイス: Intel(R) UHD Graphics 630 / OpenCL 3.0 NEO（driver 24.35.030872）/ CU=23 / fp64=true / crDivideFp32=true。

## 結果（全次元ビット一致・合格）

| 対象 | 原典数値 | 判定 |
|---|---|---|
| Overworld default K=1 | 128 chunks / 105600 density / 8388608 blocks, **exact** | 一致 |
| Overworld amplified K=1 | 128 chunks / 105600 density / 8388608 blocks, **exact** | 一致 |
| Nether K=128 | 54400 density / 8388608 blocks, **exact** | 一致 |
| End K=128 | 38016 density / 8388608 blocks, **exact** | 一致 |

- JUnit: tests found 2 / successful 2 / failed 0、EXIT=0。
- 修正前（direct5、EXIT=1）で不一致だった Overworld density index 198 と End chunk 0 index 0 は、修正後はいずれも exact。`mc_java_float_div` の volatile double 経由修正（mc1122_noise.cl）が実カーネルでも有効と確定。
- 副次数値（参考）: Overworld default warm OpenCL p50 2.832 ms / p95 2.973 ms（vanilla p50 1.710 ms）、Nether warm dispatch+readback p50 14.883 ms、End 同 p50 9.998 ms。速度は本項目の判定対象外（ビット一致が合格条件）。

## 完了処理

- fixture-pc-slot2 は実走直後に release。
- DeepSeek 使用: なし（単一コマンドの実走と原典確認のみで、並行できる大量処理が無かったため）。
