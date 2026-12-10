#!/usr/bin/env bash
# 외부 WAS(Apache Tomcat 10.1) 로 war 띄우기 — war 판 검증용(D-056).
#   tomcat.sh fetch <폴더>                         Maven Central 에서 Tomcat 10.1 을 받아 <폴더>/apache-tomcat-<판> 에 푼다(경로를 찍는다)
#   tomcat.sh run <TOMCAT_HOME> <war> <포트> <작업 폴더>  CATALINA_BASE 를 새로 만들어 war 를 ROOT 로 올리고 앞에서 돈다(kill 로 끈다)
# JVM 옵션(-Djdbc.url 등 시스템 속성)은 환경 변수 CATALINA_OPTS 로, WAS 공통 lib 에 둘 jar 는 EXTRA_LIB 로. 원본 화면 경로가 / 기준이라 ROOT 컨텍스트로 올린다.
set -euo pipefail
V=${TOMCAT_VERSION:-10.1.34}
case $1 in
  fetch)
    d=$(mkdir -p "$2" && cd "$2" && pwd)
    if [ ! -x "$d/apache-tomcat-$V/bin/catalina.sh" ]; then
      for i in 1 2 3 4; do
        curl -sfL -o "$d/tomcat.tar.gz" "https://repo.maven.apache.org/maven2/org/apache/tomcat/tomcat/$V/tomcat-$V.tar.gz" && break; sleep 15
      done
      tar xzf "$d/tomcat.tar.gz" -C "$d"
    fi
    echo "$d/apache-tomcat-$V";;
  run)
    H=$2; WAR=$3; PORT=$4; B=$5
    rm -rf "$B"; mkdir -p "$B"/{conf,logs,temp,webapps,work}
    cp -r "$H/conf/." "$B/conf/"
    # HTTP 포트만 바꾸고 종료 포트·AJP 는 끈다(여러 개를 나란히 띄운다)
    sed -i -E "s/port=\"8005\"/port=\"-1\"/; s/port=\"8080\"/port=\"$PORT\"/" "$B/conf/server.xml"
    cp "$WAR" "$B/webapps/ROOT.war"
    # EXTRA_LIB: WAS 공통 lib 에 둘 jar(콜론 구분 — 시험 DB 드라이버 등, 운영 WAS 가 주는 것)
    if [ -n "${EXTRA_LIB:-}" ]; then mkdir -p "$B/lib"; for j in ${EXTRA_LIB//:/ }; do cp "$j" "$B/lib/"; done; fi
    CATALINA_HOME=$H CATALINA_BASE=$B exec "$H/bin/catalina.sh" run;;
  *) echo "모르는 명령: $1" >&2; exit 2;;
esac
