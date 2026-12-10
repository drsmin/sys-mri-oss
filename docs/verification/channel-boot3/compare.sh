#!/usr/bin/env bash
# 채널 업그레이드 전(Tomcat 9·Spring 4.3)·후(Boot 3) 를 같은 흉내 백엔드에 붙여 같은 요청의 응답·백엔드가 받은 요청을 견준다.
# 요청 목록은 REQUESTS(기본 tools/requests.tsv — prepare.sh 가 sysmri channel-requests 로 그래프에서 뽑는다, D-053).
# 후 쪽 Boot 프로젝트는 BOOT_DIR(기본 <작업 폴더>/boot)의 target/*.war — java -jar, AFTER_WAS=<TOMCAT_HOME> 면 외부 Tomcat 10.1 에 ROOT 로(D-056). 요청마다 "같음 <이름>"/"다름 <이름>"+차이 — channel-upgrade --check 가 읽는다(D-052)
set -u
D=$(cd "$(dirname "$0")/.." && pwd); T=$D/tools; OUT=$D/compare; rm -rf "$OUT"; mkdir -p "$OUT"
JOPT="-Dcore.url=http://127.0.0.1:18080/core -Dmci.hub.url=http://127.0.0.1:18080/mci -Dmci.tcp.host=127.0.0.1 -Dmci.tcp.port=18081"
java "$T/StubBackend.java" 18080 "$OUT/backend.log" 18081 & SP=$!
sleep 3
java $JOPT -cp "$T/out:$D/before/tomcat-lib/*" LegacyTomcat 8091 "$D/before/webapp" > "$OUT/before-server.log" 2>&1 & BP=$!
WAR=$(ls "${BOOT_DIR:-$D/boot}"/target/*.war | head -n 1)
if [ -n "${AFTER_WAS:-}" ]; then # 후 쪽을 외부 WAS(Tomcat 10.1)에 war 로 올린다(D-056) — AFTER_WAS=<TOMCAT_HOME>
  EXTRA_LIB=$(cat "$T/h2.path") CATALINA_OPTS="$JOPT -Djndi.channelDS.url=jdbc:h2:mem:ch" \
    bash "$T/tomcat.sh" run "$AFTER_WAS" "$WAR" 8092 "$OUT/was" > "$OUT/after-server.log" 2>&1 & AP=$!
else
  java $JOPT -Djndi.channelDS.url=jdbc:h2:mem:ch -jar "$WAR" --server.port=8092 > "$OUT/after-server.log" 2>&1 & AP=$!
fi
for p in 8091 8092; do for i in $(seq 1 60); do curl -s -o /dev/null "localhost:$p/" && break; sleep 1; done; done
req() { # 이름 메서드 경로 [본문]
  for side in before:8091 after:8092; do
    s=${side%%:*}; port=${side##*:}
    n=$(cat "$OUT/backend.log" 2>/dev/null | wc -l)
    if [ "$2" = GET ]; then
      curl -s -D "$OUT/$s-$1.hdr" -o "$OUT/$s-$1.body" "localhost:$port$3"
    else
      curl -s -D "$OUT/$s-$1.hdr" -o "$OUT/$s-$1.body" -X POST -d "$4" "localhost:$port$3"
    fi
    { head -n 1 "$OUT/$s-$1.hdr" | tr -d '\r'; grep -i '^content-type' "$OUT/$s-$1.hdr" | tr -d '\r' | tr 'A-Z' 'a-z'; } > "$OUT/$s-$1.status"
    tail -n +$((n + 1)) "$OUT/backend.log" 2>/dev/null >> "$OUT/$s-$1.status"   # 백엔드가 받은 요청도 같아야 한다
    # 4xx·5xx 는 상태만 본다(오류 페이지 문구는 컨테이너 몫)
    case $(head -n 1 "$OUT/$s-$1.status") in
      *" 4"[0-9][0-9]*|*" 5"[0-9][0-9]*) : > "$OUT/$s-$1.body"; head -n 1 "$OUT/$s-$1.status" > "$OUT/$s-$1.st1"; tail -n +3 "$OUT/$s-$1.status" >> "$OUT/$s-$1.st1"; mv "$OUT/$s-$1.st1" "$OUT/$s-$1.status";;
    esac
  done
  sed -i -E "s/;jsessionid=[0-9A-F]+//g" "$OUT/before-$1.body" "$OUT/after-$1.body" 2>/dev/null
  if diff -q "$OUT/before-$1.body" "$OUT/after-$1.body" >/dev/null && diff -q "$OUT/before-$1.status" "$OUT/after-$1.status" >/dev/null; then
    echo "같음   $1 ($(head -n 1 "$OUT/after-$1.status"))"
  else
    echo "다름   $1"; diff "$OUT/before-$1.status" "$OUT/after-$1.status"; diff "$OUT/before-$1.body" "$OUT/after-$1.body" | head -n 20
  fi
}
# 요청 목록은 분석 그래프에서 뽑은 것(sysmri channel-requests, D-053: 핸들러 경로·화면 폼/Ajax 메서드·파라미터·공개 화면·정적 자원·없는 경로)
REQ=${REQUESTS:-$T/requests.tsv}
while IFS=$'\t' read -r name method path body; do
  [ -n "$name" ] && req "$name" "$method" "$path" "$body"
done < <(grep -v '^#' "$REQ")
# WEB-INF 화면은 그리는 핸들러 요청이 덮는다(D-055 뷰 리졸버 연결) — 어느 요청 판정이 어느 화면인지
grep '^# 뷰 ' "$REQ" | sed 's/^# 뷰 /덮은 화면 /' || true
# 외부 WAS 면 context.xml JNDI 자원이 만들어졌는지도 본다(원본 채널은 요청에서 이 자원을 쓰지 않는다)
if [ -n "${AFTER_WAS:-}" ] && grep -q "Unexpected exception resolving reference" "$OUT/after-server.log"; then
  echo "다름   was-jndi (context.xml 자원을 못 만들었다 — $OUT/after-server.log)"
fi
kill $BP $AP $SP 2>/dev/null; wait 2>/dev/null
