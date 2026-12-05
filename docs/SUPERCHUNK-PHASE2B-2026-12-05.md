# SuperChunk 1.12.2 Phase 2B 検証記録

2026-12-05 UTC · `superchunk-2b-sol-1205` · `q-superchunk-port-0005`

## 実装

- `e106071` は `ChunkGeneratorOverworld.setBlocksInChunk` のバイオーム取得直後に、オプトインの fp64 GPU 経路を追加した。Forge の `InitNoiseGensEvent` 適用後の実ノイズ表、バイオーム、高さ設定、石と海の登録済み ID を使う。バニラが書き込まない座標は既存の primer データを保持する。GPU が使えない場合や非対応のノイズ実装では、同じバイオーム配列でバニラ処理を続ける。Mixin が呼ぶバッチサイズは 1。ワールドの unload とサーバ停止で OpenCL 資源を解放する。
- `fb3522a` は `mc1122_nether_end.cl` に密度計算と primer 出力を追加した。Nether は 5×17×5、End は 3×33×3 の格子を使う。Nether の縦方向補正は Java の `Math.cos`、End の島の高さはバニラの Java メソッドをホスト入力として使う。補間は各ディメンションの計算順序と一致し、上半分は新規 primer の初期値を出力する。Phase 2B のゲーム内接続対象は Overworld。Nether/End は OpenCL カーネルと検証ハーネスまで実装した。
- `d346426` は実際の 1.12.2 ジェネレータとの比較、OpenCL が必須のテストモード、計測を追加した。OpenCL テストは同一のシードで通常の座標、負座標、End の外島境界付近、ワールド境界付近を含む。Overworld は Default と Amplified＋カスタム設定（溶岩海、海面 81、ノイズとバイオーム設定の変更）を検証した。

## 検証

VM の PCI/デバイスノードに GPU はなく、作業開始時の OpenCL loader は `clGetPlatformIDs = -1001`、プラットフォーム 0 件だった。PoCL 5.0 を導入して LWJGL 3.4.1 経由の OpenCL を実行した。対象は AMD EPYC 9D25、`CL_DEVICE_TYPE_CPU`、fp64 対応、PoCL のスレッド上限 4。以下の値はこの CPU OpenCL 環境での測定値。

| バニラとの直接比較 | チャンク数 | fp64 密度値 | primer ID | ビット差分 / ブロック差分 |
|---|---:|---:|---:|---:|
| Overworld Default | 128 | 105,600 | 8,388,608 | 0 / 0 |
| Overworld Amplified＋カスタム設定 | 128 | 105,600 | 8,388,608 | 0 / 0 |
| Nether | 128 | 54,400 | 8,388,608 | 0 / 0 |
| End | 128 | 38,016 | 8,388,608 | 0 / 0 |
| **合計** | **512** | **303,616** | **33,554,432** | **0 / 0** |

密度値は `Double.doubleToRawLongBits`、ブロックは `ChunkPrimer` の生 ID 全量を比較した。Overworld ではバニラの密度処理・ブロック生成をオラクルとし、取得済みバイオームから実装した接続処理を直接呼んだ。Nether/End では `prepareHeights` / `setBlocksInChunk` の格子と出力を比較した。既存の Overworld K=32 OpenCL ベクトルでも 26,400 密度値と 2,097,152 ブロックの差分 0。既存の Host C ベクトルは 384 チャンク、316,800 密度値、25,165,824 ブロックの差分 0。Clang 16 の OpenCL C 1.2 構文検査は両プログラムの fp64/fp32 で通過した。

### PoCL の計測値

| 経路 | バニラ CPU | OpenCL 初回 | OpenCL 温間 |
|---|---:|---:|---:|
| Overworld Default、K=1 | p50 4.407 ms / p95 63.408 ms | 692.483 ms | p50 6.255 ms / p95 74.884 ms |
| Overworld Amplified＋カスタム設定、K=1 | p50 1.786 ms / p95 17.406 ms | 80.620 ms | p50 5.466 ms / p95 72.041 ms |
| Nether、K=128 | 1,601.366 ms / 128 chunks | 304.708 ms | p50 196.045 ms |
| End、K=128 | 791.466 ms / 128 chunks | 179.944 ms | p50 100.070 ms |

Overworld は最初の 8 チャンクを除いた 120 件のレイテンシ。バニラ側はバイオーム取得込みで、GPU 側は Mixin が引き継ぐ時点からの入力処理・dispatch・readback・primer 反映を含む。Nether/End は事前確保した GPU バッファで dispatch と readback を 6 回計測し、初回を除く 5 回の中央値を記載した。End の島入力生成は別途 133.643 ms、Nether/End のアプリ側キャッシュが空の状態でのソースビルド＋書き込みは 498.302 ms、メモリキャッシュ破棄後のバイナリ読み込みは 73.080 ms（ディスクヒット 1/1）。PoCL 内部のキャッシュ消去は行っていない。共用 VM 上で 1 回採取した値。

JDK 21 の `javac --release 21` と JUnit Platform Console 1.13.4 で全 31 テスト成功。クラスパスは先行フェーズの RFG で生成・コンパイル済みの Forge 1.12.2 とキャッシュ済み依存関係を使用した。Mixin 0.8.7 / ASM 9.7.1 の単体変換で、MCP と SRG の両方のバイトコードに Overworld の callback が挿入されたことを確認した。変換後の両クラスは JDK 21 の `-Xverify:all` を通過した。これは Mixin をロードするゲーム全体の起動とは別の検証。

通常の Gradle はこの VM で daemon の接続待ちになった。Gradle を同一 JVM で起動すると RFG の `downloadFernflower` が offline で失敗し、そのタスクを除外した JDK 25 実行では `:compileJava` が JDK 21 コンパイラ worker の接続待ちになった。 キャッシュ済みの RFG 入力を使い、一時 init script で `compileJava.options.forkOptions.executable` に JDK 21 の `javac` を指定すると、JDK 25 ホストで `compileJava shadowJar` と `reobfShadowJar` が成功した。

配布用の SRG 変換済み JAR は `build/libs/superchunk-1122-0.1.0-alpha.1.jar`。SHA-256 は `f262b4b157c7536eba6b6bdf01fec3f034b0a9feca182a63f359cc51c94b4b54`。ZIP 検査、Mixin 設定・3 カーネル・LWJGL OpenCL バインディングの格納、Overworld 接続コードの MCP 呼び出しが SRG 名に変換されたことを確認した。既存の Mixin 設定が参照する `mixins.superchunk.refmap.json` はこの JAR に含まれていない。今回の Overworld Mixin は MCP/SRG 両方の明示的なターゲットを使用しており、配布 JAR 全体の起動で従来の Mixin も検証する必要がある。

## 実機で残る確認

物理 GPU 上の fp64 パリティ、GPU の JIT・バイナリ再ロード・スループット、パッケージをロードした Cleanroom サーバでの Mixin 実走が残る。fp64 対応の OpenCL GPU ICD、Java 21、対象 OS/アーキテクチャの LWJGL 3.4.1 コアネイティブが必要。PC fixture は着手時に別レーンが保持していた。後継の `q-superchunk-port-0006` を ready で登録した。

1. `Mc1122LiveOpenCLTest` を対象に `-Dsuperchunk.test.requireOpenCL=true` をテスト JVM に渡す。複数デバイスがある場合は `-Dsuperchunk.test.deviceFilter=<GPU 名の部分文字列>` を追加する。実機では `superchunk.gpu.allowCpuDevice` を無効のままにする。
2. RFG 2.0.4 の Gradle ホストには JDK 25 を使う。Gradle 経由では `JAVA_TOOL_OPTIONS` でテスト JVM に上記のプロパティと `-Dorg.lwjgl.librarypath=<ネイティブの展開先>` を渡し、`./gradlew test --rerun --tests '*Mc1122LiveOpenCLTest'` を実行する。Linux の loader が `libOpenCL.so.1` のみを提供する環境では `-Dorg.lwjgl.opencl.libname=libOpenCL.so.1` も指定する。結果は `build/test-results/test/TEST-dev.superchunk.gpu.Mc1122LiveOpenCLTest.xml` に出力される。GPU 型・ドライバー情報・両差分 0・バイナリのロード結果・温間の計測値を保存する。
3. Cleanroom サーバで上記の SRG 変換済み JAR をロードし、`gpu.enabled=true` / `gpu.desiredFp=fp64` で新規 Overworld を生成する。ログの `Overworld fp64 OpenCL terrain generation active` で実際の dispatch を確認する。同じ seed・設定・座標を `gpu.enabled=false` で生成してブロックハッシュと生成時間を比較する。

DeepSeek は未使用。対象はローカルの生成器 3 クラス、既存 OpenCL ホスト、Mixin 接続に絞られており、コードとテストオラクルを直接照合した。
