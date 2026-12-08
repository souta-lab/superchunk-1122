# SuperChunk 1.12.2 Phase 2B 物理 GPU 実機確認（PC fixture）

2026-12-05 17:12–17:29 JST · `superchunk-gpu-1205` · `q-superchunk-port-0006`
対象: 前任記録 `SUPERCHUNK-PHASE2B-2026-12-05.md`「実機で残る確認」節。
fixture: fixture-pc-slot1 取得 #30733（lanechat）。PC = s0u7a-optiplex3060（Linux / Debian sid 系）。

## 環境の実測（原典: PC 上の clinfo / dpkg / lspci）

- GPU: Intel UHD Graphics 630（CoffeeLake-S GT2）＋ AMD Radeon RX 6400（Navi 24, rev c7）。`/dev/dri` に card1/card2・renderD128/renderD129。
- 着手時、PC には OpenCL ICD が皆無だった（ocl-icd loader `libOpenCL.so.1` のみ、`/etc/OpenCL/vendors/` 無し＝プラットフォーム 0 件相当）。
- 導入したもの（apt、sudo -n、恒久変更として記録）:
  - `mesa-opencl-icd 26.2.8-2` ＋ `clinfo 3.0.25.02.14-1`（依存で libclc-22 等）
  - `intel-opencl-icd 26.27.39122.14-1`（Intel NEO。初回は .dpkg-new で止まっており `dpkg --configure -a` で完遂）

## fp64 可否（確定所見）

| デバイス | ICD | OpenCL | fp64 |
|---|---|---|---|
| UHD Graphics 630 | Rusticl (mesa-opencl-icd) | 3.1 | **不可** — Double-precision (n/a)、`cl_khr_fp64` 無し |
| RX 6400 (radeonsi, navi24) | Rusticl | 3.1 | **不可** — 同上（`cl_khr_fp16` は有り） |
| UHD Graphics 630 | **Intel NEO (intel-opencl-icd)** | Intel(R) OpenCL Graphics | **可** — `cl_khr_fp64` 有り |

- RX 6400 については、この Linux スタック（Rusticl）では fp64 を提供する ICD が無く、物理 GPU fp64 パリティの対象にできないことが確定。対象は UHD 630 / NEO に切り替えた。
- LWJGL 3.4.1 プローブ（PC・JDK 21・自作 Probe.java、gradle cache の lwjgl/lwjgl-opencl 3.4.1 jar 使用）: プラットフォーム 2 件列挙、Intel プラットフォームで `Intel(R) UHD Graphics 630` を検出、**CL_DEVICE_DOUBLE_FP_CONFIG = 63**（フル fp64 構成）を実測。Rusticl プラットフォームは GPU デバイス 0 件（rc=-1、RUSTICL_ENABLE 未指定時）。

## Mc1122LiveOpenCLTest 実走（Gradle 経由、未完）

手順は前任記録の指定どおり: ソースツリー（build/run 除外、tar.gz 3,776,307 B、SHA-256 `661960babeb56d1fdb6e643af51fe22a35df88735b0bdbcb60cf477e696274db` 一致）を base64 100KB 分割×51 で PC `~/superchunk-test/` へ転送（morsh の cat 直通し・/tmp 経由は不可だった。/tmp はセッションを跨いで残らず、400KB 超の単一引数は黙って落ちる。ホーム直下＋100KB 分割で完遂）。
Gradle は systemd-run --user の transient unit `sc-test-1205` で発火（nohup は morsh セッション終了で巻き添え死になるため不可）。JDK 25 ホスト、JAVA_TOOL_OPTIONS に `requireOpenCL=true` / `deviceFilter=UHD` / `org.lwjgl.opencl.libname=libOpenCL.so.1` を指定。

試行の推移（いずれも `Mc1122LiveOpenCLTest.java:54` の requireOpenCL assert で停止）:

1. 1回目: `UnsatisfiedLinkError: Failed to locate library: liblwjgl.so` — LWJGL3 コアネイティブがテスト classpath に無い（PC の gradle cache に lwjgl-3.4.1-natives-linux.jar 自体が無かった）。
2. 対処: Maven Central から `lwjgl-3.4.1-natives-linux.jar` を PC へ直接取得し展開、`-Dorg.lwjgl.librarypath=/home/s0u7a/lwjgl-natives/linux/x64/org/lwjgl` を追加。
3. 2回目: ネイティブはロードされたが `RuntimeException: OpenCL error [-1]` で初期化失敗（backend の catch で CPU 継続→ assert 停止）。テスト XML は PC `~/superchunk-test/superchunk-1122/build/test-results/test/TEST-dev.superchunk.gpu.Mc1122LiveOpenCLTest.xml` に残置。
   - なお同一デバイス・同一 jar の LWJGL プローブは morsh シェル＋JDK 21 では正常列挙できている。差分候補は (a) Gradle テストワーカー（JDK 25 デーモン配下）での実行、(b) テスト classpath 上の LWJGL2（MC 1.12.2 側）との混在、(c) systemd unit の環境差。座の切り分けは未完。

## Cleanroom 実走

未実施。GPU テスト側の初期化で止まっており、SRG JAR（`superchunk-1122-0.1.0-alpha.1.jar`）を載せた Cleanroom サーバ生成比較は後継へ送る。

## 後継への申し送り（q-superchunk-port-0007 として enqueue 済み）

1. 前任フェーズが VM で使った方式（Gradle を介さず **JDK 21 の javac ＋ JUnit Platform Console 1.13.4 を直接実行**）で PC 上でも回す。プローブが JDK 21＋直接 java で成功しているため、この経路が本命。classpath は RFG 生成済み Forge＋キャッシュ依存（VM 側の手順が正本）。
2. それでも `OpenCL error [-1]` が出る場合は、LWJGL のデバッグ（`-Dorg.lwjgl.util.Debug=true`）で発生箇所（createPlatformCapabilities / createDeviceCapabilities / clCreateContext のどれか）を特定する。
3. パリティ合格後は Cleanroom サーバ実走（gpu.enabled=true/false の同一 seed ブロックハッシュ＋生成時間比較、前任記録 §3 の手順）。
4. PC 側の残置物: `~/superchunk-test/`（展開済みツリー）、`~/lwjgl-natives/`、`~/run-sc-test.sh`、`~/probe/`、`~/sc-src.b64` / `~/sc-src.tgz`。ICD 2件は導入済みのまま使う。

DeepSeek は未使用。作業が ICD 導入・転送・実走の実機操作に集中し、並行できる下位作業が無かったため。
