#!/usr/bin/env bash
# run-test-gate.sh — superchunk-1122 test ゲート恒常化スクリプト (q-superchunk-port-0059)
#
# gate46 完走形を 1 コマンドへ固定したもの:
#   JDK 25 + GRADLE_USER_HOME=guh46 + IPv4 優先 (GRADLE_OPTS / JAVA_TOOL_OPTIONS 両方)
#   + プロキシ env unset + ./gradlew test --offline --no-build-cache -x downloadFernflower
#   （cleanTest を前置して test タスクの up-to-date 判定による未実行を防ぐ）
#
# 実行後に build/test-results/test/TEST-*.xml を集計し、固定点
#   55 tests / 0 failures / 0 errors / 5 skipped / 16 suites
# と一致しなければ exit 1 で落ちる。suite 数だけでは非空のままの
# suite 間テスト移動・suite 改名を検出できないため、suite 名集合と
# suite 別 tests 件数も expected_suites として固定する (q-superchunk-port-0099)。
# skipped 総数だけでは suite 間の skipped 入れ替えを検出できないため、
# suite 別 skipped 分布も (tests, skipped) 対で固定する (q-superchunk-port-0100)。
set -euo pipefail

REPO_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$REPO_DIR"

export JAVA_HOME="${JAVA_HOME_OVERRIDE:-$HOME/.gradle/jdks/eclipse_adoptium-25-amd64-linux.2}"
export GRADLE_USER_HOME="${GRADLE_USER_HOME_OVERRIDE:-$HOME/workspace/superchunk-port/guh46}"
IPV4_OPT="-Djava.net.preferIPv4Stack=true"
export GRADLE_OPTS="${GRADLE_OPTS:-} $IPV4_OPT"
export JAVA_TOOL_OPTIONS="${JAVA_TOOL_OPTIONS:-} $IPV4_OPT"
unset http_proxy https_proxy HTTP_PROXY HTTPS_PROXY all_proxy ALL_PROXY || true

echo "[gate] HEAD: $(git rev-parse --short HEAD)"
echo "[gate] JAVA_HOME=$JAVA_HOME"
echo "[gate] GRADLE_USER_HOME=$GRADLE_USER_HOME"

./gradlew cleanTest test --offline --no-build-cache -x downloadFernflower

python3 - <<'PYEOF'
import glob, sys, xml.etree.ElementTree as ET

files = sorted(glob.glob("build/test-results/test/TEST-*.xml"))
if not files:
    print("[gate] FAIL: no TEST-*.xml found", file=sys.stderr)
    sys.exit(1)

tot = {"tests": 0, "failures": 0, "errors": 0, "skipped": 0}
actual_suites = {}
for f in files:
    r = ET.parse(f).getroot()
    for k in tot:
        tot[k] += int(r.get(k, 0))
    name = r.get("name")
    if not name:
        print(f"[gate] FAIL: missing suite name in {f}", file=sys.stderr)
        sys.exit(1)
    if name in actual_suites:
        print(f"[gate] FAIL: duplicate suite name {name}", file=sys.stderr)
        sys.exit(1)
    actual_suites[name] = (int(r.get("tests", 0)), int(r.get("skipped", 0)))
    print(f"  {r.get('name')}: tests={r.get('tests')} failures={r.get('failures')} errors={r.get('errors')} skipped={r.get('skipped')}")

expected = {"tests": 55, "failures": 0, "errors": 0, "skipped": 5}
# suite 名集合 + suite 別 (tests, skipped) の固定点 (合計 tests 55 / skipped 5 / 16 suites)
expected_suites = {
    "dev.superchunk.SuperChunkDiagLeadTest": (1, 0),
    "dev.superchunk.chunkio.AsyncAnvilIoTest": (4, 0),
    "dev.superchunk.chunkio.PlainBufferedOutputStreamTest": (1, 0),
    "dev.superchunk.config.SuperChunkConfigTest": (2, 0),
    "dev.superchunk.gpu.CLProgramCacheTest": (3, 0),
    "dev.superchunk.gpu.K1BypassTest": (3, 0),
    "dev.superchunk.gpu.Mc1122BatchBenchTest": (1, 1),
    "dev.superchunk.gpu.Mc1122LiveOpenCLTest": (2, 2),
    "dev.superchunk.gpu.Mc1122OverworldParityTest": (6, 0),
    "dev.superchunk.gpu.NetherEndCpuReferenceTest": (3, 0),
    "dev.superchunk.gpu.NetherEndGpuTerrainLiveTest": (2, 2),
    "dev.superchunk.gpu.OverworldGpuTerrainCaptureTest": (3, 0),
    "dev.superchunk.scheduler.TerrainPrefetchPoolTest": (17, 0),
    "dev.superchunk.worldgen.EndIslandCacheTest": (2, 0),
    "dev.superchunk.worldgen.FastRandomTest": (1, 0),
    "dev.superchunk.worldgen.ThreadLocalIntCacheTest": (4, 0),
}
print(f"[gate] total: {tot} (suites={len(files)})")
if tot != expected or actual_suites != expected_suites:
    print(f"[gate] FAIL: expected {expected} suites={len(expected_suites)}", file=sys.stderr)
    for name in sorted(set(expected_suites) | set(actual_suites)):
        if actual_suites.get(name) != expected_suites.get(name):
            print(f"[gate]   suite {name}: expected (tests,skipped)={expected_suites.get(name)} actual (tests,skipped)={actual_suites.get(name)}", file=sys.stderr)
    sys.exit(1)
print("[gate] PASS: 55 tests / 0 failures / 0 errors / 5 skipped / 16 suites reproduced")
PYEOF
