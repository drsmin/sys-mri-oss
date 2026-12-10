#!/usr/bin/env bash
# 생성 때 이미 모은 공통 타입을 쓰게 하기(D-062)를 실제 Maven 으로 확인한다.
# common-types.sh 가 남긴 모은 프로젝트(07-common/app, 공통 타입 넷)를 --common 으로 주고, 셋째 이체 거래(TR0201C)를 생성한다 —
# 녹화 이체 코드에서 공통 타입 넷을 지우고 import 만 한 "생성 결과"(벤치 테스트 CommonReuseBenchmarkTest 와 같은 것).
# ① 원본과 같은 판정으로 통과 + 혼자 서는 생성 프로젝트 mvn test(--build-check) ② 모은 프로젝트에 더하기(공통 타입 새 파일 없음) + mvn test.
# 사용: bash docs/verification/common-reuse.sh <데모 작업 폴더>   (먼저 agent-demo/run.sh, common-types.sh 를 같은 폴더로)
set -euo pipefail
W=$(cd "$1" && pwd)
O=$W/07-common
C=$W/08-reuse
S=app/build/install/sysmri/bin/sysmri; H=agent/build/harness
[ -f "$O/app/sysmri/project.properties" ] || { echo "없음: $O/app — 먼저 common-types.sh" >&2; exit 1; }
rm -rf "$C" && mkdir -p "$C"
python3 - agent/src/test/resources/replay/tr0201/attempt-3 "$C/replay/attempt-1" "$C/module" <<'PY'
import os, sys
src, dst, _ = sys.argv[1:]
skip = {'TransferException', 'TransferRepository', 'TransferRequest', 'TransferResult'}
for root, _, files in os.walk(src):
    for f in files:
        if f[:-5] in skip:
            continue
        p = os.path.join(root, f)
        t = open(p, encoding='utf-8').read().replace('com.bank.modern.tr0201', 'com.bank.modern.tr0201c')
        t = t.replace('"/api/transfers"', '"/api/transfers-c"').replace(';\n', ';\n\nimport com.bank.modern.common.*;\n', 1)
        q = os.path.join(dst, os.path.relpath(p, src).replace('tr0201', 'tr0201c'))
        os.makedirs(os.path.dirname(q), exist_ok=True)
        open(q, 'w', encoding='utf-8').write(t)
PY
$S modernize ria:/screens/TR/TR0201.xml --db "$W/01-analyze/graph.db" --root benchmark --generated "$C/replay" --out "$C/tr0201c" \
  --tx TR0201 --legacy-prop notice.sender=smsNoticeSender --package com.bank.modern.tr0201c --common "$O/app" \
  --legacy-cp @$H/legacy.cp --target-cp @$H/target.cp --junit-cp @$H/junit.cp --build-check > "$C/modernize.log"
grep -E '결과:|실행: |빌드 확인' "$C/modernize.log" || tail -n 20 "$C/modernize.log"
# 거래코드를 TR0201C 로(같은 원본 거래를 셋째 거래로 흉내 — 기대값·호환 정보 경로)
python3 - "$C/tr0201c/attempt-1/generated" "$C/module" <<'PY'
import os, sys
src, dst = sys.argv[1:]
for root, _, files in os.walk(src):
    for f in files:
        p = os.path.join(root, f)
        rel = os.path.relpath(p, src)
        if rel.startswith('target'):
            continue
        rel = rel.replace('sysmri/tr0201/', 'sysmri/tr0201c/').replace('compat/TR0201.json', 'compat/TR0201C.json')
        t = open(p, encoding='utf-8').read()
        for a, b in [('/sysmri/tr0201/', '/sysmri/tr0201c/'), ('tx=TR0201', 'tx=TR0201C'), ('"tx":"TR0201"', '"tx":"TR0201C"')]:
            t = t.replace(a, b)
        q = os.path.join(dst, rel)
        os.makedirs(os.path.dirname(q), exist_ok=True)
        open(q, 'w', encoding='utf-8').write(t)
PY
rm -rf "$C/app" && cp -r "$O/app" "$C/app" && rm -rf "$C/app/target"
$S assemble --into "$C/app" --from "$C/module" | tee "$C/assemble.log"
for i in 1 2 3 4; do (cd "$C/app" && mvn -B test > "$C/mvn-test.log" 2>&1) && break
  grep -q 'Tests run:.*Failures: [1-9]\|COMPILATION ERROR' "$C/mvn-test.log" && { tail -n 40 "$C/mvn-test.log"; exit 1; }; sleep 20; done
grep -E '^\[INFO\] Tests run:|BUILD' "$C/mvn-test.log" | tail -n 2
grep -q 'BUILD SUCCESS' "$C/mvn-test.log" || { echo 'mvn test 실패(네트워크면 다시)' >&2; exit 1; }
