#!/usr/bin/env bash
# 옛 채널·MCI 를 바꾸지 않고 백엔드만 바꿨을 때 같은 응답인지 본다(D-048·050).
#   전: 옛 채널 → 원본 백엔드(core-a: /tx.do·/mci.do·TCP 17001, DB before)
#   후: 옛 채널 → 새 백엔드의 호환 입구(app: /tx.do·/mci.do·TCP 17005, DB after) → 안 옮긴 거래·인터페이스는 원본 둘째 벌(core-b: TCP 17002, 같은 DB after)로 넘김
# 같은 요청을 같은 순서로 보내 채널 화면(상태·Content-Type·본문)·백엔드 /tx.do·/mci.do 응답(Java 직렬화, 타입째)·TCP 응답 전문·끝난 뒤 DB 를 견준다.
# MCI 허브는 받은 것을 그대로 넘기므로 허브 자리에 백엔드 주소를 바로 준다. 개설 일시(실행 시각 14자리)는 가린다.
set -u
D=$(cd "$(dirname "$0")/.." && pwd); T=$D/tools; OUT=$D/compare; rm -rf "$OUT"; mkdir -p "$OUT"
H2=$(cat "$T/h2.path"); TC="$T/out:$T/tomcat/lib/*"
CH="-Dmci.tcp.host=127.0.0.1"
DBO="MODE=Oracle;AUTO_SERVER=TRUE"
core() { # 이름 포트 DB
  java -Djdbc.driver=org.h2.Driver "-Djdbc.url=jdbc:h2:file:$D/db/$3;$DBO" -Djdbc.username=sa -Djdbc.password= \
    -Dnotice.sender=smsNoticeSender -cp "$TC" LegacyTomcat "$2" "$D/$1/webapp" > "$OUT/$1.log" 2>&1 &
}
core core-a 18091 before; A=$!
core core-b 18093 after; Bp=$!
APP_OPTS="-Dspring.profiles.active=prod -Dsysmri.compat.legacy-url=http://127.0.0.1:18093 -Dsysmri.compat.mci-tcp-port=17005 -Dsysmri.compat.legacy-mci-tcp=127.0.0.1:17002"
export SYSMRI_DB_URL="jdbc:h2:file:$D/db/after;$DBO" SYSMRI_DB_USERNAME=sa SYSMRI_DB_PASSWORD=
if [ -n "${AFTER_WAS:-}" ]; then # 새 백엔드를 외부 WAS(Tomcat 10.1)에 war 로(D-056) — 시험 DB 드라이버(H2)는 WAS lib 에
  EXTRA_LIB="$H2" CATALINA_OPTS="$APP_OPTS" bash "$T/tomcat.sh" run "$AFTER_WAS" "$(ls "$D"/app/target/*.war | head -n 1)" 18095 "$OUT/was" \
    > "$OUT/app.log" 2>&1 & N=$!
else
  java $APP_OPTS -cp "$D/app/target/classes:$(cat "$D/app/runtime.cp")" com.bank.modern.BankModernApplication \
    --server.port=18095 > "$OUT/app.log" 2>&1 & N=$!
fi
java $CH -Dcore.url=http://127.0.0.1:18091 -Dmci.hub.url=http://127.0.0.1:18091/mci.do -Dmci.tcp.port=17001 \
  -cp "$TC" LegacyTomcat 8091 "$D/channel-before/webapp" > "$OUT/channel-before.log" 2>&1 & C1=$!
java $CH -Dcore.url=http://127.0.0.1:18095 -Dmci.hub.url=http://127.0.0.1:18095/mci.do -Dmci.tcp.port=17005 \
  -cp "$TC" LegacyTomcat 8092 "$D/channel-after/webapp" > "$OUT/channel-after.log" 2>&1 & C2=$!
for p in 18091 18093 18095 8091 8092; do for i in $(seq 1 90); do curl -s -o /dev/null "localhost:$p/" && break; sleep 1; done; done
same=0; diff=0
judge() { # 이름
  sed -i -E "s/;jsessionid=[0-9A-F]+//g; s/20[0-9]{12}/<개설 시각>/g" "$OUT/before-$1" "$OUT/after-$1"
  if diff -q "$OUT/before-$1" "$OUT/after-$1" > /dev/null; then same=$((same + 1)); echo "같음   $1 ($(head -c 90 "$OUT/after-$1" | head -n 1))"
  else diff=$((diff + 1)); echo "다름   $1"; diff "$OUT/before-$1" "$OUT/after-$1" | head -n 20; fi
}
page() { # 이름 메서드 경로 [본문] — 옛 채널 화면
  for side in before:8091 after:8092; do
    s=${side%%:*}; port=${side##*:}
    if [ "$2" = GET ]; then curl -s -D "$OUT/$s.hdr" -o "$OUT/$s.body" "localhost:$port$3"
    else curl -s -D "$OUT/$s.hdr" -o "$OUT/$s.body" -X POST -d "$4" "localhost:$port$3"; fi
    { head -n 1 "$OUT/$s.hdr" | tr -d '\r'; grep -i '^content-type' "$OUT/$s.hdr" | tr -d '\r' | tr 'A-Z' 'a-z'; cat "$OUT/$s.body"; } > "$OUT/$s-$1"
  done
  judge "$1"
}
tx() { # 이름 거래코드 [키=값…] — 옛 채널(가상 RIA 화면)이 부르는 백엔드 /tx.do 그대로
  n=$1; shift
  java -Dstdout.encoding=UTF-8 -cp "$T/out:$D/shared/bank-vo.jar" TxCall http://127.0.0.1:18091 "$@" > "$OUT/before-$n" 2> "$OUT/before-$n.err"
  java -Dstdout.encoding=UTF-8 -cp "$T/out:$D/shared/bank-vo.jar" TxCall http://127.0.0.1:18095 "$@" > "$OUT/after-$n" 2> "$OUT/after-$n.err"
  judge "$n"
}
page account-list GET '/account/list.do?custNo=C000000001'
page account-list-empty GET '/account/list.do?custNo=C000000003'
page account-list-nocust GET '/account/list.do'
page balance POST /account/balance.do 'acctNo=11000000000001'
tx tx-ac0101 AC0101 custNo=C000000002
tx tx-ac0101-blank AC0101 'custNo=  '
tx tx-transfer TR0201 fromAcctNo=11000000000003 toAcctNo=11000000000001 amount=10000 memo=X
tx tx-transfer-edge TR0201 fromAcctNo=11000000000001 toAcctNo=11000000000003 amount=329500
tx tx-transfer-short TR0201 fromAcctNo=11000000000003 toAcctNo=11000000000001 amount=99999999
tx tx-transfer-same TR0201 fromAcctNo=11000000000003 toAcctNo=11000000000003 amount=10000
tx tx-transfer-closed TR0201 fromAcctNo=11000000000003 toAcctNo=11000000000006 amount=10000
tx tx-unknown XX9999 a=1
tx tx-noheader - a=1
mci() { # 이름 인터페이스 [키=값…] — MCI 허브가 넘기는 /mci.do 그대로
  n=$1; shift
  java -Dstdout.encoding=UTF-8 -cp "$T/out:$D/shared/bank-vo.jar" MciCall http://127.0.0.1:18091 "$@" > "$OUT/before-$n" 2> "$OUT/before-$n.err"
  java -Dstdout.encoding=UTF-8 -cp "$T/out:$D/shared/bank-vo.jar" MciCall http://127.0.0.1:18095 "$@" > "$OUT/after-$n" 2> "$OUT/after-$n.err"
  judge "$n"
}
tcp() { # 이름 인터페이스 [필드…] — MCI TCP 허브가 넘기는 고정길이 전문 그대로
  n=$1; shift
  java -Dstdout.encoding=UTF-8 -cp "$T/out" TcpCall 17001 "$@" > "$OUT/before-$n" 2> "$OUT/before-$n.err"
  java -Dstdout.encoding=UTF-8 -cp "$T/out" TcpCall 17005 "$@" > "$OUT/after-$n" 2> "$OUT/after-$n.err"
  judge "$n"
}
mci mci-hist BNKTRH0301 acctNo=11000000000001
mci mci-hist-period BNKTRH0301 acctNo=11000000000003 fromDt=20240101 toDt=20991231
mci mci-hist-blank BNKTRH0301 'acctNo= ' fromDt=
mci mci-hist-none BNKTRH0301 acctNo=11000000000009
mci mci-unknown BNKXXX0000 a=1
page open POST /xsvc/account/open.do 'custNo=C000000001&acctNm=%EC%A0%81%EA%B8%88&initAmt=50000'
page open-default POST /xsvc/account/open.do 'custNo=C000000002&acctNm=&initAmt=0'
page open-nocust POST /xsvc/account/open.do 'custNo=C999999999&acctNm=x&initAmt=1'
page open-realname POST /xsvc/account/open.do 'custNo=C000000009&acctNm=x&initAmt=1'
tcp tcp-open BNKACC0102 custNo:10=C000000003 acctNm:50=급여통장 initAmt:15n=7
tcp tcp-open-blank BNKACC0102 custNo:10=C000000001 acctNm:50= initAmt:15=
tcp tcp-open-short BNKACC0102 custNo:10=C000000001
tcp tcp-unknown BNKXXX0000 a:5=1
mci mci-hist-after BNKTRH0301 acctNo=11000000000003
page account-list-after GET '/account/list.do?custNo=C000000001'
page balance-after POST /account/balance.do 'acctNo=11000000000001'
grep -h 'SmsNoticeSender\|ERROR' "$OUT/app.log" | head -n 3
kill $C1 $C2 $N $A $Bp 2>/dev/null; wait 2>/dev/null
# 끝난 뒤 테이블(거래 시각은 가린다) — 원본과 새 백엔드가 DB 에 같은 일을 했나
for db in before after; do
  java -cp "$H2" org.h2.tools.Shell -url "jdbc:h2:file:$D/db/$db;MODE=Oracle" -user sa -sql \
    "SELECT ACCT_NO, CUST_NO, ACCT_NM, BALANCE, STATUS, CASE WHEN LAST_TRN_DTM IS NULL THEN '-' ELSE 'NOW' END FROM TB_ACCOUNT ORDER BY ACCT_NO;
     SELECT TRN_SEQ, FROM_ACCT_NO, TO_ACCT_NO, AMOUNT, MEMO FROM TB_TRANSFER_HIST ORDER BY 1" 2>/dev/null | grep -v '^(' > "$OUT/$db-db"
done
judge db
echo "같음 $same · 다름 $diff"
[ "$diff" = 0 ]
