#!/usr/bin/env bash
# 여러 회차 추이(D-077) 확인: 지난 판(2026-05-29)·지금 판(2026-08-28) 요지 + 은행 기준으로 다시 본 이번 분석(2026-11-28) = 3회차.
# 사용: FONT=/path/NanumGothic.ttf,/path/NanumGothicBold.ttf bash docs/verification/mri-trend.sh [출력 폴더]
set -euo pipefail
ROOT=$(git rev-parse --show-toplevel)
OUT=${1:-$ROOT/build/mri-trend}
mkdir -p "$OUT/digests"
cd "$ROOT"
./gradlew :app:installDist --max-workers=1 -q
export LANG=C.UTF-8
BIN=app/build/install/sysmri/bin/sysmri
SYS="가상은행 인터넷뱅킹(벤치마크)"
PREV=build/mri-diff-prev/benchmark
python3 docs/verification/mri-prev.py benchmark "$PREV"
"$BIN" mri-digest --src "$PREV" --system "$SYS" --date 2026-05-29 --out "$OUT/digests/2026-05.mri-digest.txt"
"$BIN" mri-digest --src benchmark --system "$SYS" --date 2026-08-28 --out "$OUT/digests/2026-08.mri-digest.txt"
COMMON=(--src benchmark --system "$SYS" --org "SYS-MRI 벤치마크" --date 2026-11-28
        --criteria docs/verification/bank.criteria --trend "$OUT/digests")
"$BIN" mri-trend "${COMMON[@]}" --out "$OUT/mri-trend.md"
"$BIN" mri-trend "${COMMON[@]}" --out "$OUT/mri-trend.svg"
for ext in html xlsx; do
  "$BIN" mri-report "${COMMON[@]}" --no-digest --out "$OUT/mri-report.$ext"
done
if "$BIN" mri-report "${COMMON[@]}" --no-digest ${FONT:+--font "$FONT"} --out "$OUT/mri-report.pdf"; then
  command -v pdfinfo >/dev/null && pdfinfo "$OUT/mri-report.pdf" | grep -E "Pages|Title"
else
  echo "PDF 건너뜀: 한글 TTF 가 없다(FONT=… 로 준다)." >&2
fi
# 웹: serve --web --src benchmark --trend "$OUT/digests" 로 띄우면 요약 화면에 "분석 추이" 카드가 나온다(MCP 는 mri_trend)
ls -la "$OUT"
