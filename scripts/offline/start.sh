#!/bin/sh
# 한 번에 띄우기.
#   ./start.sh                     → 실행 화면(D-139): 브라우저에서 소스 폴더 고르기·옵션 체크·분석·결과서 저장·웹 화면 열기.
#                                     결과는 옆 ../sysmri-work/ 에 남는다(새 판도 같이 씀, SYSMRI_WORK 로 바꿈). 포트는 SYSMRI_UI_PORT(기본 7300).
#   ./start.sh /path/to/src [포트] [server 옵션…]   → 예전처럼 바로 분석해 웹 화면(+ /mcp)(git 저장소면 기여도 탭도, 끄려면 --no-git)
HERE=$(cd "$(dirname "$0")" && pwd)
if [ $# -eq 0 ]; then
  PORT=${SYSMRI_UI_PORT:-7300}
  echo "SYS-MRI 실행 화면: http://127.0.0.1:$PORT/#/run (끝내려면 Ctrl+C)"
  exec "$HERE/sysmri.sh" ui --workspace "${SYSMRI_WORK:-$HERE/../sysmri-work}" --sample "$HERE/sample" --port "$PORT" --open
fi
SRC=$1
PORT=${2:-7300}
[ $# -ge 2 ] && shift 2 || shift $#
echo "SYS-MRI: $SRC 분석 뒤 http://127.0.0.1:$PORT/ 에서 연다 (끝내려면 Ctrl+C)"
exec "$HERE/sysmri.sh" server --src "$SRC" --port "$PORT" "$@"
