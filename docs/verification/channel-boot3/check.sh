#!/usr/bin/env bash
# channel-upgrade --check 판정 명령(D-052): 현재 폴더(업그레이드 출력)를 다시 빌드하고 전후 응답을 견준다.
#   sysmri channel-upgrade --module <W>/rewrite --out <폴더> --check "bash <W>/tools/check.sh" [--generated …]
set -u
T=$(cd "$(dirname "$0")" && pwd)
for i in 1 2 3 4; do mvn -B -q package -DskipTests && break; [ $i = 4 ] && exit 1; sleep 20; done
BOOT_DIR=$PWD bash "$T/compare.sh"
