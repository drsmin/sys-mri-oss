#!/usr/bin/env bash
# 시스템 분석(MRI) 결과서(D-063) 확인: 벤치 앱으로 PDF·HTML·xlsx·md 를 만들고 쪽 수를 본다.
# 사용: FONT=/path/NanumGothic.ttf,/path/NanumGothicBold.ttf bash docs/verification/mri-report.sh [출력 폴더]
#   FONT 를 비우면 SYSMRI_FONT·운영체제 기본 위치(맑은 고딕·나눔고딕)를 찾는다. 글꼴이 없으면 PDF 만 건너뛴다.
set -euo pipefail
ROOT=$(git rev-parse --show-toplevel)
OUT=${1:-$ROOT/build/mri-report}
mkdir -p "$OUT"
cd "$ROOT"
./gradlew :app:installDist --max-workers=1 -q
export LANG=C.UTF-8
BIN=app/build/install/sysmri/bin/sysmri
COMMON=(--src benchmark --system "가상은행 인터넷뱅킹(벤치마크)" --org "SYS-MRI 벤치마크")
for ext in html xlsx md; do
  "$BIN" mri-report "${COMMON[@]}" --out "$OUT/mri-report.$ext"
done
if "$BIN" mri-report "${COMMON[@]}" ${FONT:+--font "$FONT"} --out "$OUT/mri-report.pdf"; then
  command -v pdfinfo >/dev/null && pdfinfo "$OUT/mri-report.pdf" | grep -E "Pages|Title"
else
  echo "PDF 건너뜀: 한글 TTF 가 없다(FONT=… 로 준다). HTML 을 브라우저에서 인쇄해도 같은 문서다." >&2
fi
ls -la "$OUT"
