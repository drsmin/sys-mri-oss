#!/usr/bin/env bash
# 모은 프로젝트의 공통 DAO·VO 합치기(D-061)를 실제 Maven 으로 확인한다.
# 전 과정 데모(agent-demo/run.sh)가 남긴 거래 셋 산출물에, 이체(TR0201)를 다른 패키지·경로로 복제한 거래(TR0201B — 같은 DAO·VO 를
# 가진 둘째 거래 흉내, 벤치 테스트 ProjectAssemblyBenchmarkTest 와 같은 복제)를 더해 넷을 모으고 mvn test 를 돌린다.
# 사용: bash docs/verification/common-types.sh <데모 작업 폴더>   (먼저 bash docs/verification/agent-demo/run.sh <같은 폴더>)
set -euo pipefail
W=$(cd "$1" && pwd)
G=$W/02-generate
O=$W/07-common
S=app/build/install/sysmri/bin/sysmri
rm -rf "$O" && mkdir -p "$O"
gen=$(ls -d "$G"/tr0201/attempt-*/generated | sort -V | tail -1)
python3 - "$gen" "$O/tr0201b" <<'EOF'
import os, sys
src, dst = sys.argv[1], sys.argv[2]
for root, _, files in os.walk(src):
    for f in files:
        p = os.path.join(root, f)
        if os.path.relpath(p, src).startswith('target'):
            continue
        rel = os.path.relpath(p, src).replace('tr0201', 'tr0201b').replace('compat/TR0201.json', 'compat/TR0201B.json')
        t = open(p, encoding='utf-8').read()
        for a, b in [('com.bank.modern.tr0201', 'com.bank.modern.tr0201b'), ('/sysmri/tr0201/', '/sysmri/tr0201b/'),
                     ('modern/tr0201/', 'modern/tr0201b/'), ('tx=TR0201', 'tx=TR0201B'), ('"tx":"TR0201"', '"tx":"TR0201B"'),
                     ('"/api/transfers"', '"/api/transfers-b"')]:
            t = t.replace(a, b)
        q = os.path.join(dst, rel)
        os.makedirs(os.path.dirname(q), exist_ok=True)
        open(q, 'w', encoding='utf-8').write(t)
EOF
$S assemble --from "$G/ac0101,$G/tr0201,$O/tr0201b,$G/bnkacc0102" --out "$O/app" --artifact bank-modern | tee "$O/assemble.log"
for i in 1 2 3 4; do (cd "$O/app" && mvn -B test > "$O/mvn-test.log" 2>&1) && break
  grep -q 'Tests run:.*Failures: [1-9]\|COMPILATION ERROR' "$O/mvn-test.log" && { tail -n 40 "$O/mvn-test.log"; exit 1; }; sleep 20; done
grep -E '^\[INFO\] Tests run:|BUILD' "$O/mvn-test.log" | tail -n 2
grep -q 'BUILD SUCCESS' "$O/mvn-test.log" || { echo 'mvn test 실패(네트워크면 다시)' >&2; exit 1; }
