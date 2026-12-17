#!/bin/sh
# SYS-MRI 내부망 반입본 실행기(D-133). 같이 든 JRE·CVE 번들·BOM 표·한글 글꼴을 기본으로 쓴다.
# 이미 SYSMRI_VULN 같은 환경 변수를 정해 두었으면 그 값이 이긴다. JVM 옵션은 SYSMRI_JAVA_OPTS(예: -Xmx4g, JAVA_OPTS 뒤라 이긴다).
HERE=$(cd "$(dirname "$0")" && pwd)
if [ -n "${SYSMRI_JAVA:-}" ]; then JAVA="$SYSMRI_JAVA"
elif [ -x "$HERE/jre/bin/java" ]; then JAVA="$HERE/jre/bin/java"
elif [ -x "$HERE/../sysmri-jre/bin/java" ]; then JAVA="$HERE/../sysmri-jre/bin/java"   # 따로 반입한 JRE(D-141)
elif [ -n "${JAVA_HOME:-}" ]; then JAVA="$JAVA_HOME/bin/java"
else JAVA=java; fi
: "${SYSMRI_VULN:=$HERE/data/sysmri-vuln.tsv.gz}"
: "${SYSMRI_BOMS:=$HERE/data/sysmri-bom.txt.gz}"
: "${SYSMRI_FONT:=$HERE/fonts/NanumGothic-Regular.ttf,$HERE/fonts/NanumGothic-Bold.ttf}"
export SYSMRI_VULN SYSMRI_BOMS SYSMRI_FONT
case "${LC_ALL:-}${LANG:-}" in *UTF-8*|*utf8*|*UTF8*|*utf-8*) ;; *) LC_ALL=C.UTF-8; export LC_ALL ;; esac
# shellcheck disable=SC2086
exec "$JAVA" ${JAVA_OPTS:-} ${SYSMRI_JAVA_OPTS:-} -Dfile.encoding=UTF-8 -cp "$HERE/lib/*" io.github.drsmin.sysmri.app.cli.SysmriCli "$@"
