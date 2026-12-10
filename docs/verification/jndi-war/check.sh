#!/usr/bin/env bash
# 원본 JNDI 데이터소스 옮기기(D-067) 실행 확인 — 벤치 원본은 dbcp 라, bank-core 리소스를 JNDI 판으로 바꾼 사본으로 운영 설정·context.xml 을 다시 쓰고
# 모은 프로젝트(agent-demo ④)를 war 하나로 세 번 띄운다:
#   jar-off  java -jar 판(내장 Tomcat) + prod + SYSMRI_DB_JNDI=false → 접속 값·Hikari
#   jar-on   java -jar 판 + prod (JNDI 켬)               → 내장 Tomcat 에 JNDI 가 없어 기동 실패가 맞다
#   was      Tomcat 10.1 + prod (JNDI 켬, 생성한 META-INF/context.xml 자원 · -Djndi.bankDS.url) → 자원 풀로 같은 응답
#   bash docs/verification/jndi-war/check.sh <모은 프로젝트(예 build/agent-demo/04-assemble/app)> <TOMCAT_HOME> <작업 폴더>
# 필요: ./gradlew :agent:harnessClasspath(agent 클래스·legacy.cp), mvn, tomcat.sh fetch 로 받은 Tomcat
set -euo pipefail
ROOT=$(cd "$(dirname "$0")/../../.." && pwd); K=$ROOT/docs/verification/jndi-war
APP=$(cd "$1" && pwd); TH=$2; W=$(mkdir -p "$3" && cd "$3" && pwd)
rm -rf "$W"/{legacy,app,db,out,gen}; mkdir -p "$W"/{legacy,out,gen,db}
# 1) JNDI 판 원본 모듈: dbcp 빈 → jee:jndi-lookup(이름은 속성 파일 자리표시자), WAS 자원 풀은 원본 context.xml 에
L=$W/legacy/bank-core; mkdir -p "$L/src/main/webapp/META-INF"; cp -r "$ROOT/benchmark/bank-core/src/main/resources" "$L/src/main/"
python3 - "$L" <<'PY'
import re, sys
m = sys.argv[1]; f = m + '/src/main/resources/spring/context-common.xml'
s = open(f, encoding='utf-8').read()
s = re.sub(r'<bean id="dataSource".*?</bean>', '<jee:jndi-lookup id="dataSource" jndi-name="${jdbc.jndi}"/>', s, flags=re.S)
s = s.replace('xmlns:context=', 'xmlns:jee="http://www.springframework.org/schema/jee"\n       xmlns:context=', 1)
open(f, 'w', encoding='utf-8').write(s)
open(m + '/src/main/resources/config/jdbc.properties', 'a', encoding='utf-8').write('\njdbc.jndi=jdbc/bankDS\n')
open(m + '/src/main/webapp/META-INF/context.xml', 'w', encoding='utf-8').write('''<Context>
  <Resource name="jdbc/bankDS" auth="Container" type="javax.sql.DataSource"
            driverClassName="oracle.jdbc.OracleDriver" url="jdbc:oracle:thin:@bank-db.internal:1521/BANK"
            username="vbank_app" password="changeit" maxTotal="25" maxIdle="10" minIdle="3"
            maxWaitMillis="4000" validationQuery="SELECT 1 FROM DUAL"/>
</Context>
''')
PY
# 2) 모은 프로젝트 사본에 에이전트 코드(LegacyJndi)로 운영 설정·context.xml 을 다시 쓴다
cp -r "$APP" "$W/app"; rm -rf "$W/app/target"
AC=$ROOT/agent/build/classes/java/main
javac -nowarn -d "$W/gen" -cp "$AC" "$K/JndiGen.java"
java -cp "$W/gen:$AC" io.github.drsmin.sysmri.agent.JndiGen "$L" "$W/app"
grep -n '^spring.datasource.jndi-name' "$W/app/src/main/resources/application-prod.properties"
(cd "$W/app" && for i in 1 2 3 4; do mvn -B -q -Pwar package -DskipTests && break; sleep 20; done)
WAR=$(ls "$W"/app/target/*.war | head -n 1)
# 3) 시험 DB(H2, 스키마 + 시드)
H2=$(tr ':' '\n' < "$ROOT/agent/build/harness/legacy.cp" | grep '/h2-')
for s in schema seed; do java -cp "$H2" org.h2.tools.RunScript -url "jdbc:h2:file:$W/db/bank;MODE=Oracle" -user sa -script "$ROOT/benchmark/bank-core/db/$s.sql"; done
URL="jdbc:h2:file:$W/db/bank;MODE=Oracle;AUTO_SERVER=TRUE"
Q='/api/v1/accounts?custNo=C000000001'
up() { for i in $(seq 1 90); do curl -s -o /dev/null "localhost:$1/" && return 0; kill -0 "$2" 2>/dev/null || return 1; sleep 1; done; return 1; }
call() { curl -s -o "$W/out/$1.body" -w '%{http_code}' "localhost:$2$Q"; }
# 4) 세 번 띄운다. java -jar 둘은 war 를 푼 것에 시험 드라이버(H2)를 더해(운영은 -Poracle 이 war 에 넣는다) Start-Class 로
X=$W/out/war-x; mkdir -p "$X"; (cd "$X" && jar xf "$WAR")
MAIN=$(sed -n 's/^Start-Class: *//p' "$X/META-INF/MANIFEST.MF" | tr -d '\r')
JCP="$X/WEB-INF/classes:$X/WEB-INF/lib/*:$X/WEB-INF/lib-provided/*:$H2"
SYSMRI_DB_JNDI=false SYSMRI_DB_URL="$URL" SYSMRI_DB_USERNAME=sa SYSMRI_DB_PASSWORD= \
  java -cp "$JCP" "$MAIN" --spring.profiles.active=prod --server.port=18191 > "$W/out/jar-off.log" 2>&1 & P=$!
if up 18191 $P; then echo "jar-off  $(call jar-off 18191)"; else echo "jar-off  기동 실패"; fi; kill $P 2>/dev/null || true; wait $P 2>/dev/null || true
SYSMRI_DB_URL="$URL" SYSMRI_DB_USERNAME=sa SYSMRI_DB_PASSWORD= \
  java -cp "$JCP" "$MAIN" --spring.profiles.active=prod --server.port=18192 > "$W/out/jar-on.log" 2>&1 & P=$!
if up 18192 $P; then echo "jar-on   $(call jar-on 18192) (기동됐다 — 예상과 다름)"; kill $P; else echo "jar-on   기동 실패(예상): $(grep -o -m1 'javax.naming.[A-Za-z]*\|Failed to look up JNDI DataSource[^;]*' "$W/out/jar-on.log" | head -n 1)"; fi; wait $P 2>/dev/null || true
EXTRA_LIB="$H2" CATALINA_OPTS="-Dspring.profiles.active=prod '-Djndi.bankDS.url=$URL' -Djndi.bankDS.username=sa" \
  bash "$ROOT/docs/verification/war-tomcat10/tomcat.sh" run "$TH" "$WAR" 18193 "$W/out/was-base" > "$W/out/was.log" 2>&1 & P=$!
if up 18193 $P; then echo "was      $(call was 18193) · $(grep -o -m1 'modern-pool - Start completed' "$W/out/was.log" "$W"/out/was-base/logs/* 2>/dev/null | head -n 1 | sed 's/.*://')"; else echo "was      기동 실패"; fi
kill $P 2>/dev/null || true; pkill -f "catalina.base=$W/out/was-base" 2>/dev/null || true; wait $P 2>/dev/null || true
cmp -s "$W/out/jar-off.body" "$W/out/was.body" && echo "응답 jar-off = was (같음)" || echo "응답 jar-off ≠ was (다름)"
