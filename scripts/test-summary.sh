#!/usr/bin/env bash
# Runs backend `mvn verify` in Docker, then prints per-class results and any failure messages from surefire.
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
rm -rf "$ROOT/backend/target/surefire-reports"
"$ROOT/scripts/mvn.sh" verify "$@" > "$ROOT/backend/target-build.log" 2>&1; rc=$?
python - "$ROOT/backend/target/surefire-reports" <<'PY'
import glob, sys, xml.etree.ElementTree as ET
tot = fail = 0
for f in sorted(glob.glob(sys.argv[1] + "/TEST-*.xml")):
    s = ET.parse(f).getroot(); n = int(s.get("tests")); bad = int(s.get("failures")) + int(s.get("errors"))
    tot += n; fail += bad
    print(f"{'FAIL' if bad else 'ok  '} {s.get('name')}: {n - bad}/{n}")
    for tc in s.iter("testcase"):
        for e in list(tc.iter("failure")) + list(tc.iter("error")):
            print(f"     - {tc.get('name')}: {(e.get('message') or '')[:300]}")
print(f"TOTAL {tot - fail}/{tot} passed")
PY
[ $rc -ne 0 ] && { echo "BUILD FAILED (exit $rc). Tail of log:"; grep -E "ERROR|\.java:\[" "$ROOT/backend/target-build.log" | head -20; }
exit $rc
