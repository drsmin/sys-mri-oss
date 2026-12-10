#!/usr/bin/env bash
# 지난 분석 대비(D-074)·요지 파일(D-075) 확인: 벤치 사본에 benchmark/mri-prev/edits.tsv 를 걸어 지난 판을 만들고, 두 판으로 결과서·변화 표를 만든다.
# 사용: FONT=/path/NanumGothic.ttf,/path/NanumGothicBold.ttf bash docs/verification/mri-diff.sh [출력 폴더]
set -euo pipefail
ROOT=$(git rev-parse --show-toplevel)
OUT=${1:-$ROOT/build/mri-diff}
mkdir -p "$OUT"
cd "$ROOT"
./gradlew :app:installDist --max-workers=1 -q
export LANG=C.UTF-8
BIN=app/build/install/sysmri/bin/sysmri
PREV=build/mri-diff-prev/benchmark   # 결과서에 이 경로가 지난 분석 대상으로 찍힌다
python3 docs/verification/mri-prev.py benchmark "$PREV"
COMMON=(--src benchmark --system "가상은행 인터넷뱅킹(벤치마크)" --org "SYS-MRI 벤치마크" --date 2026-11-28
        --prev "$PREV" --prev-date 2026-05-29)
"$BIN" mri-diff "${COMMON[@]}" --out "$OUT/mri-diff.md"
for ext in html xlsx; do
  "$BIN" mri-report "${COMMON[@]}" --out "$OUT/mri-report.$ext"
done
if "$BIN" mri-report "${COMMON[@]}" ${FONT:+--font "$FONT"} --out "$OUT/mri-report.pdf"; then
  command -v pdfinfo >/dev/null && pdfinfo "$OUT/mri-report.pdf" | grep -E "Pages|Title"
else
  echo "PDF 건너뜀: 한글 TTF 가 없다(FONT=… 로 준다)." >&2
fi
# 요지 파일(D-075): 지난 판 요지만 남은 경우 — 원문 비교와 같은 표가 나와야 한다
"$BIN" mri-digest --src "$PREV" --system "가상은행 인터넷뱅킹(벤치마크)" --date 2026-05-29 --out "$OUT/prev.mri-digest.txt"
"$BIN" mri-diff --src benchmark --system "가상은행 인터넷뱅킹(벤치마크)" --org "SYS-MRI 벤치마크" --date 2026-11-28 --prev "$OUT/prev.mri-digest.txt" --out "$OUT/mri-diff-digest.md"
diff "$OUT/mri-diff.md" "$OUT/mri-diff-digest.md" && echo "요지 비교 = 원문 비교"
# 웹: serve --web --src benchmark --prev "$PREV" 로 띄우면 요약 화면에 "지난 분석 대비" 카드가 나온다
ls -la "$OUT"
