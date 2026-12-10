#!/usr/bin/env bash
# 채널 업그레이드 보정 루프 재현(D-052). prepare.sh <W> converters 뒤에:
#   bash docs/verification/channel-boot3/repair.sh build/channel-boot3-conv
# channel-upgrade 틀은 변환기를 직접 고른 XML 에 JSON charset 을 못 넣는다(D-049 대가) → 판정 다름 → 녹화한 보정(repair/attempt-n)으로 다시 판정
set -euo pipefail
export JAVA_OPTS="${JAVA_OPTS:-} -Dstdout.encoding=UTF-8"
ROOT=$(cd "$(dirname "$0")/../../.." && pwd); K=$ROOT/docs/verification/channel-boot3; W=$(cd "$1" && pwd)
rm -rf "$W/boot-repair"
"$ROOT/app/build/install/sysmri/bin/sysmri" channel-upgrade --module "$W/rewrite" --out "$W/boot-repair" \
  --check "bash $W/tools/check.sh" --generated "${GENERATED:-$K/repair}" --max-attempts 3 | tee "$W/repair.log"
