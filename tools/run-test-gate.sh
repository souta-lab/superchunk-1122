#!/usr/bin/env bash
# run-test-gate.sh — superchunk-1122 test ゲート恒常化スクリプト (q-superchunk-port-0059)
#
# gate46 完走形を 1 コマンドへ固定したもの:
#   JDK 25 + GRADLE_USER_HOME=guh46 + IPv4 優先 (GRADLE_OPTS / JAVA_TOOL_OPTIONS 両方)
#   + プロキシ env unset + ./gradlew test --offline --no-build-cache -x downloadFernflower
#   （cleanTest を前置して test タスクの up-to-date 判定による未実行を防ぐ）
#
# 実行後に build/test-results/test/TEST-*.xml を集計し、固定点
#   54 tests / 0 failures / 0 errors / 5 skipped / 16 suites
# と一致しなければ exit 1 で落ちる。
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
for f in files:
    r = ET.parse(f).getroot()
    for k in tot:
        tot[k] += int(r.get(k, 0))
    print(f"  {r.get('name')}: tests={r.get('tests')} failures={r.get('failures')} errors={r.get('errors')} skipped={r.get('skipped')}")

expected = {"tests": 54, "failures": 0, "errors": 0, "skipped": 5}
expected_suites = 16
print(f"[gate] total: {tot} (suites={len(files)})")
if tot != expected or len(files) != expected_suites:
    print(f"[gate] FAIL: expected {expected} suites={expected_suites}", file=sys.stderr)
    sys.exit(1)
print("[gate] PASS: 54 tests / 0 failures / 0 errors / 5 skipped / 16 suites reproduced")
PYEOF
