#!/usr/bin/env bash
# JEUS·WebLogic 데이터소스 설정·자바 코드 JNDI 조회 읽기(D-071) 확인 — 벤치 원본은 dbcp 라 건드리지 않고, bank-core 사본 세 판을 만들어
# 에이전트와 같은 코드(jndi-war/JndiGen)로 운영 설정·context.xml 을 쓰고 옮긴 값·비밀 누출을 본다:
#   jeus      jee:jndi-lookup jdbc/bankDS + WEB-INF/jeus-web-dd.xml(→ BANK_DS) + was/domain.xml(JEUS 8)
#   weblogic  같은 조회 + WEB-INF/weblogic.xml(→ jdbc.bankDS) + wls/config/config.xml → jdbc/bankDS-jdbc.xml
#   code      Spring 데이터소스 빈을 지우고 자바 코드 new InitialContext().lookup(상수) — web.xml resource-ref 없이
#   cluster   (D-072) jeus-web-dd.xml 만 앱에, 모듈 밖 ops/jeus/domain.xml(파일로 줌)에 JEUS 클러스터 BANK_DS = BANK_DS1·2
#   tomcat    (D-072) 앱 META-INF/context.xml ResourceLink(→ jdbc/BankGlobal), 모듈 밖 ops/tomcat/conf(폴더로 줌) server.xml 전역 자원
#   bash docs/verification/was-datasource/check.sh <작업 폴더>     (필요: ./gradlew :agent:classes)
set -euo pipefail
ROOT=$(cd "$(dirname "$0")/../../.." && pwd); K=$ROOT/docs/verification/was-datasource
W=$(mkdir -p "$1" && cd "$1" && pwd); rm -rf "$W"/{gen,jeus,weblogic,code,cluster,tomcat}; mkdir -p "$W/gen"
AC=$ROOT/agent/build/classes/java/main
javac -nowarn -d "$W/gen" -cp "$AC" "$ROOT/docs/verification/jndi-war/JndiGen.java"
for v in jeus weblogic code cluster tomcat; do
  L=$W/$v/legacy; mkdir -p "$L/src/main" "$W/$v/app"
  cp -r "$ROOT/benchmark/bank-core/src/main/resources" "$L/src/main/"
  python3 "$K/variant.py" "$v" "$L"
  EXT=(); [ "$v" = cluster ] && EXT=("$W/$v/ops/jeus/domain.xml"); [ "$v" = tomcat ] && EXT=("$W/$v/ops/tomcat/conf")
  java -cp "$W/gen:$AC" io.github.drsmin.sysmri.agent.JndiGen "$L" "$W/$v/app" "${EXT[@]}"
  P=$W/$v/app/src/main/resources/application-prod.properties
  echo "── $v"
  grep -E '^spring.datasource.(jndi-name|hikari\.(maximum-pool-size|minimum-idle|connection-timeout|validation-timeout|connection-test-query|connection-init-sql))=' "$P" | sed 's/^spring.datasource.//'
  echo "   검토 $(sed -n '/^# 검토/,/^$/p' "$P" | grep -c '^#   ') 줄 · 조회: $(sed -n '/JNDI 데이터소스를 조회한다/{n;p}' "$P" | sed 's/^#   //')"
  if grep -qE 'bank-db|vbank_app|c2VjcmV0|changeit' "$P" "$W/$v/app/src/main/webapp/META-INF/context.xml" 2>/dev/null; then echo "   비밀 누출!"; exit 1; fi
done
echo "비밀(접속 주소·계정·비밀번호) 누출 없음"
