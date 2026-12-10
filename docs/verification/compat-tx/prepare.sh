#!/usr/bin/env bash
# 옛 채널 호환 입구 검증을 다시 만든다(D-048 /tx.do · D-050 MCI HTTP /mci.do·TCP 전문). 벤치 원본은 건드리지 않고 <작업 폴더>에 만든다.
#   bash docs/verification/compat-tx/prepare.sh build/compat-tx && bash build/compat-tx/tools/compare.sh
# 필요: JDK 21, mvn(Maven Central), ./gradlew :agent:harnessClasspath :app:installDist
#
# 만드는 것
#   app/      계좌 조회(AC0101)·이체(TR0201)·이체 내역(BNKTRH0301, MCI HTTP)·계좌 개설(BNKACC0102, MCI TCP) 녹화를 통과시켜 모은 새 백엔드
#             (+ SMS·실명확인 어댑터) — 호환 입구 /tx.do·/mci.do·MCI TCP 수신기가 들어 있다
#   core-a/   원본 백엔드(bank-core 그대로, Spring 4.3) — "전" 쪽
#   core-b/   원본 백엔드 둘째 벌 — "후" 쪽에서 아직 안 옮긴 거래(AC0103 잔액 조회)를 넘겨받는다. 새 백엔드와 DB 를 같이 쓴다
#   channel/  옛 채널(bank-channel 그대로, Spring 4.3·JSP) + 원본 VO 공유 jar(운영 채널에 있는 것)
set -euo pipefail
ROOT=$(cd "$(dirname "$0")/../../.." && pwd); K=$ROOT/docs/verification/compat-tx; B=$ROOT/benchmark
W=$(mkdir -p "$1" && cd "$1" && pwd); rm -rf "$W"/{gen,app,core-a,core-b,channel,channel-before,channel-after,shared,db,tools}; mkdir -p "$W"/{gen,shared,db,tools/out}
mvn_retry() { for i in 1 2 3 4; do mvn -B -q "$@" && return 0; sleep 20; done; return 1; }
S=$ROOT/app/build/install/sysmri/bin/sysmri; H=$ROOT/agent/build/harness
CP="--legacy-cp @$H/legacy.cp --target-cp @$H/target.cp --junit-cp @$H/junit.cp"
cd "$ROOT"

# 1) 새 백엔드: 거래 둘을 통과시켜 모으고 SMS 어댑터를 붙인다(녹화, LLM 없음)
$S modernize jsp:/WEB-INF/jsp/account/accountList.jsp --src benchmark \
  --generated agent/src/test/resources/replay/ac0101 --out "$W/gen/ac0101" $CP > "$W/gen/ac0101.log"
$S modernize ria:/screens/TR/TR0201.xml --tx TR0201 --legacy-prop notice.sender=smsNoticeSender --src benchmark \
  --generated agent/src/test/resources/replay/tr0201 --out "$W/gen/tr0201" $CP > "$W/gen/tr0201.log"
$S modernize jsp:/WEB-INF/jsp/transfer/transferHistList.jsp --src benchmark \
  --generated agent/src/test/resources/replay/bnktrh0301 --out "$W/gen/bnktrh0301" $CP > "$W/gen/bnktrh0301.log"
$S modernize xscr:/xscreens/ACC/ACC0102.xml --src benchmark \
  --generated agent/src/test/resources/replay/bnkacc0102 --out "$W/gen/bnkacc0102" $CP > "$W/gen/bnkacc0102.log"
$S assemble --from "$W/gen/ac0101,$W/gen/tr0201,$W/gen/bnktrh0301,$W/gen/bnkacc0102" --out "$W/app" --artifact bank-modern > "$W/gen/assemble.log"
$S adapt RealNameVerifier --project "$W/app" --src benchmark \
  --generated agent/src/test/resources/replay/adapter-realname --out "$W/gen/adapt-rn" $CP > "$W/gen/adapt-rn.log"
$S adapt NoticeSender --impl com.bank.common.notice.SmsNoticeSender --project "$W/app" --src benchmark \
  --generated agent/src/test/resources/replay/adapter-sms-tr0201 --out "$W/gen/adapt-sms" $CP > "$W/gen/adapt.log"
(cd "$W/app" && mvn_retry test && mvn_retry package -DskipTests \
  && mvn_retry dependency:build-classpath -Dmdep.includeScope=test -Dmdep.outputFile=runtime.cp)
# 외부 WAS 판(D-056): 같은 프로젝트를 mvn -Pwar 로 — compare.sh 를 AFTER_WAS=<TOMCAT_HOME> 로 돌리면 새 백엔드를 Tomcat 10.1 에 올린다
(cd "$W/app" && mvn_retry -Pwar package -DskipTests)

# 2) 원본 백엔드 두 벌(web.xml 그대로 내장 Tomcat 9). MCI TCP 수신 포트만 벌마다 다르게
LEGACY=$(cat "$H/legacy.cp")
mkdir -p "$W/tools/core-classes"
javac -nowarn --release 8 -encoding UTF-8 -cp "$LEGACY" -d "$W/tools/core-classes" $(find "$B/bank-core/src/main/java" -name '*.java')
# 벤치 iBATIS 설정엔 연결이 없다 — 에이전트 원본 실행기(D-028)와 같은 묶음을 후처리기 빈 하나로(원본 파일은 그대로)
mkdir -p "$W/tools/verify-classes"
javac -nowarn --release 8 -encoding UTF-8 -cp "$LEGACY" -d "$W/tools/verify-classes" "$K/IbatisSpringTx.java"
for side in a:17001 b:17002; do
  d=$W/core-${side%%:*}/webapp; mkdir -p "$(dirname "$d")"
  cp -r "$B/bank-core/src/main/webapp" "$d"; mkdir -p "$d/WEB-INF/classes" "$d/WEB-INF/lib"
  cp -r "$W/tools/core-classes/"* "$B/bank-core/src/main/resources/"* "$d/WEB-INF/classes/"
  sed -i "s/value=\"17001\"/value=\"${side##*:}\"/" "$d/WEB-INF/classes/spring/context-service.xml"
  cp -r "$W/tools/verify-classes/"* "$d/WEB-INF/classes/"
  printf '%s\n' '<?xml version="1.0" encoding="UTF-8"?>' \
    '<beans xmlns="http://www.springframework.org/schema/beans" xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"' \
    '  xsi:schemaLocation="http://www.springframework.org/schema/beans http://www.springframework.org/schema/beans/spring-beans-4.3.xsd">' \
    '  <bean class="sysmri.verify.IbatisSpringTx"/>' '</beans>' > "$d/WEB-INF/classes/spring/context-zz-verify.xml"
  for j in ${LEGACY//:/ }; do case $j in *servlet-api*) ;; *) cp "$j" "$d/WEB-INF/lib/";; esac; done
done

# 3) DB 두 벌(스키마 + 시드). 전 = 원본만, 후 = 새 백엔드 + 원본 둘째 벌이 같이 쓴다(운영에서 같은 Oracle 을 보듯)
H2=$(tr ':' '\n' <<< "$LEGACY" | grep '/h2-')
for db in before after; do
  java -cp "$H2" org.h2.tools.RunScript -url "jdbc:h2:file:$W/db/$db;MODE=Oracle" -user sa -script "$B/bank-core/db/schema.sql"
  java -cp "$H2" org.h2.tools.RunScript -url "jdbc:h2:file:$W/db/$db;MODE=Oracle" -user sa -script "$B/bank-core/db/seed.sql"
done
echo "$H2" > "$W/tools/h2.path"

# 4) 원본 VO 공유 jar — 옛 채널은 /tx.do 응답 속 원본 클래스(AccountVO 등)를 이것으로 읽는다(D-031 의 공유 클래스)
(cd "$W/tools/core-classes" && jar cf "$W/shared/bank-vo.jar" $(find com -path '*/vo/*.class'))

# 5) 옛 채널(바꾸지 않는다): 채널 빌드 선언 라이브러리 + 공유 jar
CH=$(cat "$H/channel.cp")
cp -r "$B/bank-channel/src/main/webapp" "$W/channel"; mkdir -p "$W/channel/WEB-INF/classes" "$W/channel/WEB-INF/lib"
cp -r "$B/bank-channel/src/main/resources/"* "$W/channel/WEB-INF/classes/"
javac -nowarn --release 8 -encoding UTF-8 -cp "$CH" -d "$W/channel/WEB-INF/classes" $(find "$B/bank-channel/src/main/java" -name '*.java')
for j in ${CH//:/ }; do case $j in *servlet-api*) ;; *) cp "$j" "$W/channel/WEB-INF/lib/";; esac; done
cp "$W/shared/bank-vo.jar" "$W/channel/WEB-INF/lib/"
for side in before after; do mkdir -p "$W/channel-$side"; cp -r "$W/channel" "$W/channel-$side/webapp"; done   # 벌마다 JSP 작업 폴더를 따로

# 내장 Tomcat 9(채널 업그레이드 시험과 같은 것)
mkdir -p "$W/tools/tomcat"; cp "$ROOT/docs/verification/channel-boot3/before-pom.xml" "$W/tools/tomcat/pom.xml"
(cd "$W/tools/tomcat" && mvn_retry dependency:copy-dependencies -DoutputDirectory=lib)
cp "$ROOT/docs/verification/channel-boot3/LegacyTomcat.java" "$K/TxCall.java" "$K/MciCall.java" "$K/TcpCall.java" "$K/compare.sh" "$ROOT/docs/verification/war-tomcat10/tomcat.sh" "$W/tools/"
javac -d "$W/tools/out" -cp "$W/tools/tomcat/lib/*" "$W/tools/LegacyTomcat.java"
javac -d "$W/tools/out" -cp "$W/shared/bank-vo.jar" "$W/tools/TxCall.java" "$W/tools/MciCall.java" "$W/tools/TcpCall.java"
echo "준비 끝: bash $W/tools/compare.sh"
