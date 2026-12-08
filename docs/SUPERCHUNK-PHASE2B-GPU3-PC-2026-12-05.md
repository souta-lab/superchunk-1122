# SuperChunk 1.12.2 Phase 2B GPU 後継2（fp64 パリティ座特定・enumerate 頑健化）

2026-12-05 · `superchunk-gpu3-1205` · `q-superchunk-port-0008`
前任記録: `SUPERCHUNK-PHASE2B-GPU2-PC-2026-12-05.md`（UHD630/NEO、Nether exact／Overworld 相対差 3.9e-9／End 相対差 3.1e-7、error[-1] の座は Rusticl の `CL.createPlatformCapabilities` 例外と確定）。

## (b) enumerate の try/catch 化 — 実装済み（VM 側ソースが正本）

`src/main/java/dev/superchunk/gpu/OpenCLBackend.java` の `enumerateGpuDevices()`:

- プラットフォーム単位: `CL.createPlatformCapabilities(platform)` を try/catch (Throwable) で包み、失敗したら `LOGGER.warn` を出してそのプラットフォームだけ skip（`continue`）。Rusticl のような「列挙はできるが capabilities 生成で死ぬ」ICD が同居しても、正常 ICD（NEO 等）の列挙が全滅しなくなった。
- デバイス単位: `CL.createDeviceCapabilities(device, platformCaps)` も同様に try/catch し、失敗したデバイスだけ skip。
- **検証済み（同日 18:02、PC fixture-pc-slot2、JUnit 直接実行）**: 修正ソースを PC ツリー（`/home/s0u7a/superchunk-test/superchunk-1122`）へ同期し javac で再コンパイル、**rusticl.icd を有効にしたまま**（前任の sudo mv 退避なし）で `Mc1122LiveOpenCLTest` を実行。ログ原典（PC `~/junit-direct5.log`）:
  - `[WARN]: Skipping OpenCL platform 140438917245520: createPlatformCapabilities failed: java.lang.RuntimeException: OpenCL error [-1]` — Rusticl を警告つきで skip。
  - 続いて `Intel(R) UHD Graphics 630 | OpenCL 3.0 NEO (driver 24.35.030872) | fp64=true` が列挙・選択され、テスト本体が GPU で走った。**合格条件（退避処置なしで NEO 到達）を満たす。**
  - 同ランで (a) も再現: Nether K=128 exact（54,400 density / 8,388,608 blocks）、Overworld は index 198、End は chunk 0 index 0 で前任と同一ビットパターンの不一致。テスト全体は 2 件失敗（いずれも既知のパリティ差分）で EXIT=1。

## (a) fp64 パリティ差分の座 — 机上切り分け

### 前任仮説（超越関数の精度差）は棄却

カーネル3本（`mc1122_noise.cl` / `mc1122_overworld.cl` / `mc1122_nether_end.cl`）を grep で原典確認した結果、**sin/cos/exp/log/pow 等の超越関数は一切含まれない**（ヒットはコメント中の言及のみ）。密度式は Perlin オクターブ（mul/add のみ、FP_CONTRACT OFF）＋除算＋float 中間値だけで構成される。NEO の超越関数精度は無関係。

### Nether exact が証明していること

Nether は同一の `mc1122_octaves_3d_column`・`mc_clamped_lerp`・`/512.0` 除算を使い、54,400 density 全点がビット一致した。したがって **NEO の fp64 加減乗除とノイズ経路そのものは、このコンパイル形ではビット正確**である。差分は Overworld／End に固有の演算か入力にだけ存在する。

### 数量級の検討（double の丸め順序・FMA contraction は座たり得ない）

- End: index 0、期待 -47.83194635541091 vs 実測 -47.83193147528064、**絶対差 +1.488e-5**（相対 3.1e-7）。
- Overworld: index 198、絶対差 +5.43e-6（相対 3.9e-9）。
- double の丸め順序差・FMA contraction が生む誤差は相対 1e-13 級であり、観測値より **6 桁小さい**。座は「double 演算の並び替え」ではあり得ない。誤差の数量級は **float 精度の量が 1–2 ulp ずれて増幅された**形と整合する（例: End の y<8 ブレンド `value*(1-bottom) + (-30)*bottom` は bottom に対する感度が約 -125 倍。bottom が float 1 ulp（1.2e-7）ずれると結果は約 1.5e-5 ずれる — 観測値と一致）。

### 残る候補（優先順）

1. **Overworld の float バイオーム平滑セクション**（heightmap カーネル冒頭、vanilla の float 演算の移植）。`f2 * 0.9f + 0.1f` 等の native float mul-add は NEO 側で float FMA contraction され得る（FP_CONTRACT OFF プラグマが float 側に効くかは未検証）。f2/f3 は d8/d9/d0 を経て全 density に効くため、Overworld 固有の差分の第一候補。Nether/End に float セクションは無い。
2. **End のブレンド係数 bottom の出所**: カーネル内では `mc_java_float_div((float)(8-y), 7.0f)` で、fp64 モードでは double 除算→float キャストとなり数学的に正確なはず。ただし実測の数量級は「bottom が float 精度でずれた」形と一致するため、NEO のコンパイル結果が本当にこの形になっているか（fp32 経路へのフォールバックや近似除算の混入がないか）は実走プローブでしか確定できない。
3. **可変除算**（Overworld の `/ d9`・`depthVal / 8000.0`）: NEO の fp64 除算が全域で correctly rounded でない可能性。End index 0 の経路には可変除算が無いため、End の座はこれでは説明できない（＝座は1つとは限らない）。

入力側は原典確認済みで除外できる: End の bias はテスト・バニラ双方とも `(float) getIslandHeightValue(...)` を double へ widen した同一値、octave テーブル（perms/coords）は Nether と共通で exact が出ている。

### 判定基準の判断（本レーンの裁定）

- **パリティゲートはビット一致のまま維持する。** 根拠: (i) カーネルは op-for-op 移植として設計され、C ホスト実行（gcc -ffp-contract=off）ではビット一致が実証済み（`Mc1122NoiseParity`）、(ii) Nether は NEO 上でもビット一致しており「GPU では無理」ではない、(iii) 許容誤差への緩和は座の特定を放棄することになり、ブロック境界（density の符号）で顕在化するリスクを測れなくなる。
- **実走（Cleanroom）側の合格条件は分離する**: 本番経路の受入は primer（ブロック）一致＋生成時間比較とし、density のビット一致は上記ゲートで別に追う。パリティ未達のまま gpu.enabled=true を既定にしない。

### 次の実走プローブ（設計済み・未実施）

PC fixture で NEO に対し、実カーネルと同じ連結ソース＋ビルドオプションで以下を1回で判定するマイクロカーネルを走らせる:
1. float mul-add（`a * 0.9f + 0.1f` 型）の contraction 有無（Java float とビット比較）。
2. End ブレンド式そのもの（bottom = float(8/7) widen、value は実測 index 0 の中間値域）での GPU vs Java double ビット比較。
3. 可変除算（/8000.0、/d9 型）の correctly rounded 性。
これで候補1〜3が一括で弁別できる。

## (c) Cleanroom 実走

未着手（後継項目へ起票）。上記プローブで座が確定し、必要なら修正が入ってから回すのが順序として正しい（パリティ未達のままの実走は前任申し送りの前提どおり「ブロックが一致しない可能性」を抱えたままになる）。

## 後継

- 弁別マイクロプローブ（上記設計）で候補1〜3を確定し、座に応じてカーネル／ビルドオプションを修正、ビット一致まで持っていく。
- Cleanroom サーバ実走（gpu.enabled=true/false の同一 seed ブロックハッシュ＋生成時間比較）。enumerate 修正は検証済みなので rusticl 退避は不要。

DeepSeek 使用: なし（机上の原典照合・実装・実走検証が中心で、並行できる大量処理が無かったため）。
