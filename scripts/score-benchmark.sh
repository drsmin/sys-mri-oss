#!/usr/bin/env bash
# 벤치마크 정답셋 채점(AC-1) — 분석기를 benchmark/ 에 돌려 benchmark/expected/ 와 비교한 보고서를 보인다.
#
# 사용: bash scripts/score-benchmark.sh          (요약 표만)
#       bash scripts/score-benchmark.sh --full   (못 찾음·오탐 후보·세지 않은 엣지 목록까지)
# 게이트: 같은 테스트(JavaBenchmarkScoreTest)가 ./gradlew check 안에서 돌고, 기준(재현율·정밀도 95%,
#         함정 0, 해석 실패 0)에 못 미치면 check.sh 가 실패한다. 이 스크립트는 보고서만 다시 만든다.
# 채점 범위는 JavaBenchmarkScoreTest.SCOPE — 범위 밖 엣지 종류는 "미구현" 행으로 따로 나온다. 경로(AC-2)·영향(AC-3) 표도 함께.
set -uo pipefail
ROOT=$(git rev-parse --show-toplevel 2>/dev/null) || ROOT=$(cd "$(dirname "$0")/.." && pwd)
cd "$ROOT" || exit 1
REPORT=lang-java/build/reports/benchmark/score.md

out=$(./gradlew :lang-java:benchmarkScore --console=plain -q 2>&1)
rc=$?
if [ ! -f "$REPORT" ]; then
  printf '✗ 보고서를 만들지 못했다 — 출력 전문:\n%s\n' "$out"
  exit 1
fi
if [ "${1:-}" = "--full" ]; then
  cat "$REPORT"
else
  # 첫 "## 세부" 목록 앞까지 = 요약과 표
  awk '/^## (해석 실패|함정|못 찾음|못 찾은|정답에 없|위치 다름|세지 않음|끊긴 경로|영향 함정)/{exit} {print}' "$REPORT"
  echo "(목록 전체: bash scripts/score-benchmark.sh --full · 파일 $REPORT)"
fi
[ "$rc" -eq 0 ] || printf '\n✗ 기준 미달 — 실패한 검사:\n%s\n' "$(grep -E 'FAILED|Expecting|재현율|정밀도' <<<"$out" | head -20)"
exit "$rc"
