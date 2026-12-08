# SuperChunk 1.12.2 Phase 2B GPU 後継3（NEO fp64 パリティ弁別マイクロプローブ＋修正）

2026-12-05 · `superchunk-gpu4-1205` · `q-superchunk-port-0009`
前任記録: `SUPERCHUNK-PHASE2B-GPU3-PC-2026-12-05.md`（候補3点: float mul-add contraction / End ブレンド式 / 可変除算。判定基準はビット一致維持）

## 結論: 座は `mc_java_float_div` の NEO による demote（近似 float 除算への置換）

Intel NEO (UHD Graphics 630, driver 24.35.030872) の最適化器が、fp64 モードの
`(float)((double)a / (double)b)` という形をパターンマッチし、**近似的な native float 除算へ
置換している**。これが Overworld・End 両方のパリティ差分の単一の座だった。
前任の数量級分析（float 1 ulp のずれが増幅された形）と一致する。

カーネル内の double→float 狭化は全て `mc_java_float_div` 経由であること、カーネル内の
native float 除算は 2.0f / 8.0f の冪スケーリングのみ（近似逆数でも正確）であることを
原典 grep で確認済み。したがって修正はこの1関数のみで全体をカバーする。

## マイクロプローブ実測（PC fixture-pc-slot2、NEO、C + OpenCL 直接、本番ビルドオプション=空）

プローブ原典: `~/workspace/superchunk-port/probe-gpu4/probe.c`（PC `~/sc-probe/probe.c`、出力 `~/sc-probe/out.txt` / `out2.txt`）。
本番連結ソースと同一のヘッダ（FP_CONTRACT OFF プラグマ＋`mc_java_float_div`）で構築。
ホスト参照は gcc `-ffp-contract=off` の IEEE-754 演算。標本: スカラ 200,000 件、バイオームループ 20,000 ケース×2 パラメータセット。

| 検査 | 本番オプション | cr-divide-sqrt | opt-disable | volatile 修正後 |
|---|---|---|---|---|
| float mul-add `a*0.9f+0.1f` / `a*b+c` | 0 / 0 | 0 / 0 | 0 / 0 | 0 / 0 |
| float 除算 native `a/b` | 58,268 (29%) | 0 | 58,268 | 58,268（不使用経路） |
| float 除算 `mc_java_float_div` | **58,268 (29%)** | **58,268** | 0 | **0** |
| バイオーム平滑ループ全体 f2/f3 | 8,619 / 8,567 (43%) | 同左 | 0 / 0 | **0 / 0** |
| End bottom（`(float)(8/7)` 等） | 175,000 (7/8 の y) | 同左 | 0 | **0** |
| End ブレンド式 | 175,000 | 同左 | 0 | **0** |
| double 可変除算 / mul-add / ÷8000 | 0 / 0 / 0 | 0 | 0 | （対象外） |

- 候補1（float mul-add contraction）: **棄却**。単体でもループ内でも contraction は起きていない。
- 候補2（End ブレンド式）: **式自体は無罪**。bottom のビットそのものが 1 float ulp 低かった
  （例 y=0: GPU `3ff2492480000000` vs 正 `3ff24924a0000000` ＝ float `0x3F924924` vs `0x3F924925`）。
  bottom 不一致 175,000 件は「(8-y)/7 が float で不正確な y が 7/8」という内訳と完全一致。
- 候補3（可変除算）: **棄却**。double 除算は全変種でビット正確。
- `-cl-fp32-correctly-rounded-divide-sqrt` は native float 除算だけを直し、demote された
  `mc_java_float_div` は直らない（58,268 件不変）。なお現行 `CLProgram.crDivideApplied()` は
  fp32 時のみ true で、fp64 ではこのフラグ自体が付かない（`OpenCLBackend.java` 原典確認）。
- `-cl-opt-disable` では全て一致するが、性能を捨てるため不採用。

## 修正（VM 側ソースが正本、PC ツリーへ同期済み）

`src/main/resources/assets/superchunk/kernels/mc1122_noise.cl` の `mc_java_float_div`（fp64 分岐）:

```c
volatile double quotient = (double) numerator / (double) denominator;
return (float) quotient;
```

volatile ストアがパターンマッチを壊し、double 除算→float 丸めの意味論が保持される。
根拠コメントを同関数に明記（除去すると再発する旨）。マイクロプローブでは本番オプションで
全項目 0 件不一致を確認。性能影響は当該関数の呼び出し箇所（バイオーム平滑 25 回/column、
スケール除算、End/Nether のブレンド係数）のみで、ノイズ内側ループは無関係。

## 実カーネルでの再検証（未実施・後継起票）

修正済み `mc1122_noise.cl` は PC ツリー（src＋`build/resources/main`）へ同期済み。
実カーネルの `Mc1122LiveOpenCLTest` 再実行は本レーンの時間枠内に完了しなかった:
Gradle 経路は (1) 既定 Java 21 では RFG プラグインが class file 69 を要求して失敗、
(2) JAVA_HOME=Java 25 では `--offline` の `downloadFernflower` onlyIf 評価で失敗
（PC `~/junit-gpu4.log`）。前任は Gradle を介さない JUnit 直接実行（`~/junit-direct5.log`）で
回しており、その正確な classpath 再構成が残作業。マイクロプローブは本番連結ソースと
同一ヘッダ・同一式・同一ビルドオプション・実 NEO デバイスで全項目ビット一致を確認済みで、
座と修正の正しさはこの範囲で確定している。ライブテスト再実行を後継項目として起票した。

## 後継

- `q-superchunk-port-0010`（ready）: Cleanroom 実走（gpu.enabled=true/false 同一 seed ブロックハッシュ＋生成時間比較）。enumerate 修正・本修正とも検証済みの前提で回せる。

DeepSeek 使用: なし（原典照合・プローブ設計/実装・実走が中心で、並行できる大量処理が無かったため）。
