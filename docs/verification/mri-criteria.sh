#!/usr/bin/env bash
# 결과서 기준 파일(D-076) 확인: 기본 결과서·요지 → 은행 예시 기준(docs/verification/bank.criteria)으로 다시 →
# 부록 "결과서 기준" 절·요지 `결과서 기준` 판·기본 요지와 견준 "규칙 판 차이" 를 본다. 잘못된 기준은 파일:줄 오류.
# 사용: bash docs/verification/mri-criteria.sh [출력 폴더]
set -euo pipefail
ROOT=$(git rev-parse --show-toplevel)
OUT=${1:-$ROOT/build/mri-criteria}
mkdir -p "$OUT"
cd "$ROOT"
./gradlew :app:installDist --max-workers=1 -q ${GRADLE_ARGS:-}
export LANG=C.UTF-8
BIN=app/build/install/sysmri/bin/sysmri
C=(--src benchmark --system "가상은행 인터넷뱅킹(벤치마크)" --org "SYS-MRI 벤치마크" --date 2026-11-28)
K=docs/verification/bank.criteria
"$BIN" mri-report "${C[@]}" --out "$OUT/default.md"                 # 옆에 default.mri-digest.txt
"$BIN" mri-report "${C[@]}" --criteria "$K" --out "$OUT/bank.md"
"$BIN" mri-report "${C[@]}" --criteria "$K" --out "$OUT/bank.html" --no-digest
"$BIN" mri-diff "${C[@]}" --criteria "$K" --prev "$OUT/default.mri-digest.txt" --out "$OUT/bank-vs-default.md"
grep "^rule" "$OUT/bank.mri-digest.txt"
printf 'format = sysmri-mri-criteria/1\nfinding.vuln.text = {totl}건\n' > "$OUT/bad.criteria"
if "$BIN" mri-digest --src benchmark --criteria "$OUT/bad.criteria" 2>&1 | head -1; then :; fi
ls -la "$OUT"
