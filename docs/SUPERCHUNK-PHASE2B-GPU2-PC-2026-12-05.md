# SuperChunk 1.12.2 Phase 2B GPU 後継（JUnit 直接実行・UHD630/NEO）

2026-12-05 17:41–17:53 JST · `superchunk-gpu2-1205` · `q-superchunk-port-0007`
fixture: fixture-pc-slot2 取得 #30776。PC = s0u7a-optiplex3060、前任記録 `SUPERCHUNK-PHASE2B-GPU-PC-2026-12-05.md` の申し送りを実施。

## 実施形（前任の轍の回避）

- Gradle テストワーカーは使わず、Gradle は classpath 吸い出し専用（init script の `printTestCp` タスク、JDK 25 ホスト、exit 0）。
- テスト本体は **JDK 21 ＋ JUnit Platform Console Standalone 1.13.4 を直接実行**（PC `~/junit-console.jar`、Maven Central から取得）。発火は systemd-run --user の transient unit（`sc-junit2/3/4-1205`）。morsh nohup は不使用。
- プロパティ: `requireOpenCL=true` / `deviceFilter=UHD` / `org.lwjgl.opencl.libname=libOpenCL.so.1` / `org.lwjgl.librarypath=~/lwjgl-natives/linux/x64/org/lwjgl`。

## OpenCL error [-1] の座（確定）

直接実行でも同じ `OpenCL error [-1]` で初期化失敗したため、**Gradle ワーカー説は棄却**。切り分けハーネス（PC `~/harness/`、backend の enumerate を反射呼び出し）のスタックで座を確定:

```
java.lang.RuntimeException: OpenCL error [-1]
  at org.lwjgl.opencl.CL.checkCLError(CL.java:367)
  at org.lwjgl.opencl.CL.createPlatformCapabilities(CL.java:250)
  at dev.superchunk.gpu.OpenCLBackend.enumerateGpuDevices(OpenCLBackend.java:189)
```

- 原因: プラットフォーム列挙で **Rusticl プラットフォームに対する `CL.createPlatformCapabilities` が例外を投げ**、backend の列挙全体が落ちる。プローブが成功したのは createPlatformCapabilities を呼ばなかったため。**これは実コードの頑健性欠陥**: Rusticl のような「デバイス列挙は -1 を返すが capabilities 生成で死ぬ」ICD が同居する環境では、NEO のような正常 ICD があっても GPU 経路が全滅する。恒常対策は enumerate のプラットフォーム単位 try/catch（後継項目に起票）。
- 回避の試行: `OCL_ICD_VENDORS`（ファイル指定・自作ディレクトリ・symlink の3形）はこの ocl-icd loader では拾われず platforms=-1001。`OCL_ICD_FILENAMES` は追加形で Rusticl が残る。
- 採用した可逆処置: テスト実行中だけ `sudo mv /etc/OpenCL/vendors/rusticl.icd → rusticl.icd.disabled` し、スクリプトの trap で必ず復元（PC `~/run-junit2.sh`）。実行後に `/etc/OpenCL/vendors/` に rusticl.icd が戻っていることを実測確認済み。

## fp64 パリティ結果（UHD 630 / Intel NEO）- ビット一致は未達

デバイス実測（テストログ原典）: `Intel(R) UHD Graphics 630 | OpenCL 3.0 NEO (driver 24.35.030872) | CU=23 | mem=14.1 GiB | fp64=true | crDivideFp32=true`。プログラム compile 1,783 ms、ログに `Overworld fp64 OpenCL terrain generation active`。

| 対象 | 結果 |
|---|---|
| Nether K=128 | **exact**（54,400 density / 8,388,608 blocks 一致。vanilla 134.491 ms、warm dispatch+readback p50 14.371 ms） |
| Overworld | **不一致で停止**: density index 198、期待 1378.8500961380398 vs 実測 1378.8501015698705、相対差 **3.9e-9** |
| End | **不一致で停止**: density index 0、期待 -47.83194635541091 vs 実測 -47.83193147528064、相対差 **3.1e-7** |

- 判定: UHD630/NEO の fp64 演算自体は動作し Nether は完全一致するが、Overworld/End は超越関数を含む経路で Java 実装とビット一致しない（NEO 側の sin/cos 等の精度差が疑い。座の特定は未実施）。**「fp64 パリティ確定」とは言えない**。次は (a) 差分が出る密度式の項ごとの切り分け、(b) ビット一致を要求するか許容誤差＋ブロック一致で判定するかの設計判断、が要る。なおテストは最初の不一致で停止するため、Overworld の primer/ブロック一致可否と全体の差分分布は未測定。
- ログ原典: PC `~/junit-direct2.log`（成功形）、`~/junit-direct.log`（-1 再現形）、JUnit XML は PC `~/junit-reports/`。

## Cleanroom 実走

未実施（時間切れ）。後継へ送る: SRG JAR を載せた Cleanroom サーバで gpu.enabled=true/false の同一 seed ブロックハッシュ＋生成時間比較。ただし上記のパリティ未達があるため、gpu.enabled=true 側はバニラとブロックが一致しない可能性がある前提で回すこと。

## 後継への申し送り

1. パリティ差分の座特定（Overworld/End の密度式で NEO と Java がずれる項。超越関数が第一候補）と、判定基準（ビット一致 vs 許容誤差）の設計判断。
2. `OpenCLBackend.enumerateGpuDevices` のプラットフォーム単位 try/catch 化（Rusticl 同居環境での全滅回避）。VM 側ソースが正本、PC ツリーはコピー。
3. Cleanroom サーバ実走（上記 1 の結論を踏まえて実施）。

DeepSeek は未使用。作業が実機の切り分けと実走に集中し、並行できる下位作業が無かったため。
