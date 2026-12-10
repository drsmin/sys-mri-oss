#!/usr/bin/env bash
# 게이트웨이 업그레이드 전(Tomcat 9·Spring 4.3)·후(Boot 3) 를 같은 시드 DB 에서 차례로 띄워 같은 요청을 같은 순서로 보내고 견준다(D-054).
#   HTTP 입구(그래프에서 뽑은 requests.tsv: 상태·Content-Type·본문 바이트) · /tx.do 거래(Java 직렬화 응답을 타입째) · /mci.do · MCI TCP 전문 · 끝난 뒤 DB
# 4xx·5xx 는 상태만 본다. 차례로 띄우므로 MCI TCP 수신 포트(원본 XML 에 17001 박힘)를 바꾸지 않는다. 개설 일시(실행 시각 14자리)는 가린다.
# 요청마다 "같음 <이름>"/"다름 <이름>"+차이 — channel-upgrade --check 가 읽는다(D-052). 후 쪽은 BOOT_DIR(기본 <작업 폴더>/boot)의 target/*.war — java -jar, AFTER_WAS=<TOMCAT_HOME> 면 외부 Tomcat 10.1(D-056)
set -u
D=$(cd "$(dirname "$0")/.." && pwd); T=$D/tools; OUT=$D/compare; rm -rf "$OUT"; mkdir -p "$OUT"
# 판정마다 처음 시드 그대로의 DB 두 벌에서(쓰기 거래가 섞여 있어 다시 돌리면 상태가 다르다)
[ -d "$D/db-seed" ] && { rm -rf "$D/db"; cp -r "$D/db-seed" "$D/db"; }
H2=$(cat "$T/h2.path"); TC="$T/out:$D/before/tomcat-lib/*"; VO="$T/out:$D/shared/bank-vo.jar"
JD="-Djdbc.driver=org.h2.Driver -Djdbc.username=sa -Djdbc.password= -Dnotice.sender=smsNoticeSender"
up() { for i in $(seq 1 90); do curl -s -o /dev/null "localhost:$1/" && return 0; sleep 1; done; return 1; }
call() { # 쪽 이름 종류 … — 결과는 $OUT/<쪽>-<이름>
  local s=$1 n=$2 kind=$3; shift 3
  case $kind in
    http) # 메서드 경로 본문
      if [ "$1" = GET ]; then curl -s -D "$OUT/$s.hdr" -o "$OUT/$s.body" "localhost:$PORT$2"
      else curl -s -D "$OUT/$s.hdr" -o "$OUT/$s.body" -X POST --data-raw "${3:-}" "localhost:$PORT$2"; fi
      # 4xx·5xx 는 상태만(오류 페이지 문구·Content-Type 은 컨테이너 몫 — 채널 시험과 같은 규칙)
      case $(head -n 1 "$OUT/$s.hdr") in
        *" 4"[0-9][0-9]*|*" 5"[0-9][0-9]*) head -n 1 "$OUT/$s.hdr" | tr -d '\r' > "$OUT/$s-$n";;
        *) { head -n 1 "$OUT/$s.hdr" | tr -d '\r'; grep -i '^content-type' "$OUT/$s.hdr" | tr -d '\r' | tr 'A-Z' 'a-z'; od -An -tx1 "$OUT/$s.body"; } > "$OUT/$s-$n";;
      esac;;
    tx)  java -Dstdout.encoding=UTF-8 -cp "$VO" TxCall "http://127.0.0.1:$PORT" "$@" > "$OUT/$s-$n" 2> "$OUT/$s-$n.err";;
    mci) java -Dstdout.encoding=UTF-8 -cp "$VO" MciCall "http://127.0.0.1:$PORT" "$@" > "$OUT/$s-$n" 2> "$OUT/$s-$n.err";;
    tcp) java -Dstdout.encoding=UTF-8 -cp "$T/out" TcpCall 17001 "$@" > "$OUT/$s-$n" 2> "$OUT/$s-$n.err";;
  esac
}
cases() { # 쪽 — 요청 목록 전부(같은 순서). 쓰기 거래가 섞여 있어 순서가 곧 DB 상태다
  local s=$1
  while IFS=$'\t' read -r name method path body; do
    [ -n "$name" ] && call "$s" "http-$name" http "$method" "$path" "$body" && echo "http-$name" >> "$OUT/names.$s"
  done < <(grep -v '^#' "${REQUESTS:-$T/requests.tsv}")
  while read -r line; do
    case $line in ""|"#"*) continue;; esac
    eval "set -- $line"; n=$1; k=$2; shift 2
    call "$s" "$n" "$k" "$@"; echo "$n" >> "$OUT/names.$s"
  done < "$T/cases.txt"
  java -cp "$H2" org.h2.tools.Shell -url "jdbc:h2:file:$D/db/$s;MODE=Oracle;AUTO_SERVER=TRUE" -user sa -sql \
    "SELECT ACCT_NO, CUST_NO, ACCT_NM, BALANCE, STATUS, CASE WHEN LAST_TRN_DTM IS NULL THEN '-' ELSE 'NOW' END FROM TB_ACCOUNT ORDER BY ACCT_NO;
     SELECT TRN_SEQ, FROM_ACCT_NO, TO_ACCT_NO, AMOUNT, MEMO FROM TB_TRANSFER_HIST ORDER BY 1" 2>/dev/null | grep -v '^(' > "$OUT/$s-db"
  echo db >> "$OUT/names.$s"
}
PORT=18091
java $JD "-Djdbc.url=jdbc:h2:file:$D/db/before;MODE=Oracle;AUTO_SERVER=TRUE" -cp "$TC" LegacyTomcat $PORT "$D/before/webapp" > "$OUT/before-server.log" 2>&1 & P=$!
up $PORT || echo "전 쪽이 안 떴다 — $OUT/before-server.log"
cases before; kill $P 2>/dev/null; wait $P 2>/dev/null
PORT=18092
WAR=$(ls "${BOOT_DIR:-$D/boot}"/target/*.war | head -n 1)
if [ -n "${AFTER_WAS:-}" ]; then # 후 쪽을 외부 WAS(Tomcat 10.1)에 war 로 올린다(D-056) — AFTER_WAS=<TOMCAT_HOME>
  # catalina.sh 가 CATALINA_OPTS 를 eval 한다 — URL 의 ';' 를 따옴표로 감싼다
  CATALINA_OPTS="$JD \"-Djdbc.url=jdbc:h2:file:$D/db/after;MODE=Oracle;AUTO_SERVER=TRUE\"" bash "$T/tomcat.sh" run "$AFTER_WAS" "$WAR" $PORT "$OUT/was" \
    > "$OUT/after-server.log" 2>&1 & P=$!
else
  java $JD "-Djdbc.url=jdbc:h2:file:$D/db/after;MODE=Oracle;AUTO_SERVER=TRUE" -jar "$WAR" --server.port=$PORT > "$OUT/after-server.log" 2>&1 & P=$!
fi
up $PORT || echo "후 쪽이 안 떴다 — $OUT/after-server.log"
cases after; kill $P 2>/dev/null; wait $P 2>/dev/null
same=0; diff=0
while read -r n; do
  # 시드의 SYSDATE(DB 두 벌을 따로 만든 시각)·개설 일시(실행 시각)는 가린다
  sed -i -E "s/20[0-9]{12}/<개설 시각>/g; s/Timestamp:[0-9-]+ [0-9:.]+/Timestamp:<시각>/g" "$OUT/before-$n" "$OUT/after-$n" 2>/dev/null
  if diff -q "$OUT/before-$n" "$OUT/after-$n" > /dev/null; then same=$((same + 1)); echo "같음   $n ($(head -c 90 "$OUT/after-$n" | head -n 1))"
  else diff=$((diff + 1)); echo "다름   $n"; diff "$OUT/before-$n" "$OUT/after-$n" | head -n 20; fi
done < "$OUT/names.before"
echo "판정 끝 — 같음 $same · 다름 $diff"
[ "$diff" = 0 ]
