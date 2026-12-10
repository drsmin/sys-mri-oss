#!/usr/bin/env bash
# 게이트웨이(bank-core: 거래코드 /tx.do·MCI HTTP /mci.do·MCI TCP 수신, Spring 4.3·iBATIS 2) Boot 3 업그레이드 시험을 다시 만든다(D-054).
# 채널 시험(D-047·049)과 같은 길: 사본 → OpenRewrite UpgradeSpringBoot_3_4 → sysmri channel-upgrade → 전후 응답 차등. 벤치 원본은 건드리지 않는다.
#   bash docs/verification/gateway-boot3/prepare.sh build/gateway-boot3 && bash build/gateway-boot3/tools/compare.sh
# 필요: JDK 21, mvn(Maven Central), ./gradlew :agent:harnessClasspath :app:installDist (legacy.cp·sysmri 명령)
set -euo pipefail
ROOT=$(cd "$(dirname "$0")/../../.." && pwd); K=$ROOT/docs/verification/gateway-boot3
C=$ROOT/docs/verification/channel-boot3; X=$ROOT/docs/verification/compat-tx; B=$ROOT/benchmark
W=$(mkdir -p "$1" && cd "$1" && pwd); rm -rf "$W"/{original,rewrite,boot,before,db,shared,tools}; mkdir -p "$W"/{original,rewrite,before,db,shared,tools/out}
mvn_retry() { for i in 1 2 3 4; do mvn -B -q "$@" && return 0; sleep 20; done; return 1; }
S=$ROOT/app/build/install/sysmri/bin/sysmri; LEGACY=$(cat "$ROOT/agent/build/harness/legacy.cp")

# 0) 원본 사본 + 검증 묶음(전·후 같게): 벤치 iBATIS 설정엔 Spring 트랜잭션 연결이 없어 웹앱으로 안 뜬다(compat-tx 와 같은 후처리기 빈 하나)
cp -r "$B/bank-core"/* "$W/original/"; O=$W/original
mkdir -p "$O/src/main/java/sysmri/verify"; cp "$X/IbatisSpringTx.java" "$O/src/main/java/sysmri/verify/"
printf '%s\n' '<?xml version="1.0" encoding="UTF-8"?>' \
  '<beans xmlns="http://www.springframework.org/schema/beans" xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"' \
  '  xsi:schemaLocation="http://www.springframework.org/schema/beans http://www.springframework.org/schema/beans/spring-beans-4.3.xsd">' \
  '  <bean class="sysmri.verify.IbatisSpringTx"/>' '</beans>' > "$O/src/main/resources/spring/context-zz-verify.xml"

# 1단위: OpenRewrite 기계 변환(채널과 같은 레시피·판)
cp -r "$O"/* "$W/rewrite/"
python3 - "$W/rewrite/pom.xml" <<'PY'
import sys; p=sys.argv[1]; s=open(p).read()
s=s.replace('<java.version>1.6</java.version>','<java.version>8</java.version>')
s=s.replace('<configuration><source>${java.version}</source><target>${java.version}</target></configuration>','<configuration><release>8</release></configuration>')
s=s.replace('        </plugins>','''            <plugin>
                <groupId>org.openrewrite.maven</groupId><artifactId>rewrite-maven-plugin</artifactId><version>6.46.1</version>
                <configuration><activeRecipes><recipe>org.openrewrite.java.spring.boot3.UpgradeSpringBoot_3_4</recipe></activeRecipes></configuration>
                <dependencies><dependency><groupId>org.openrewrite.recipe</groupId><artifactId>rewrite-spring</artifactId><version>6.37.1</version></dependency></dependencies>
            </plugin>
            <plugin><groupId>org.apache.maven.plugins</groupId><artifactId>maven-war-plugin</artifactId><version>3.4.0</version></plugin>
        </plugins>''')
open(p,'w').write(s)
PY
(cd "$W/rewrite" && git init -q && git add -A && git -c user.name=sysmri -c user.email=sysmri@example.invalid commit -qm original \
  && mvn_retry org.openrewrite.maven:rewrite-maven-plugin:6.46.1:run && git diff --stat > ../rewrite.stat)

# 2~4단위: Boot 3 — 채널과 같은 명령(web.xml 루트 컨텍스트·DispatcherServlet XML 을 @ImportResource)
"$S" channel-upgrade --module "$W/rewrite" --out "$W/boot" > "$W/channel-upgrade.log"
# 시험 환경만: H2 드라이버(운영은 원본 ojdbc6 그대로) — check.sh 도 같은 것을 다시 넣는다(보정 루프가 pom 을 새로 쓸 때)
python3 "$K/test-h2.py" "$W/boot/pom.xml"
(cd "$W/boot" && mvn_retry package -DskipTests)

# 업그레이드 전: 원본 그대로(release 8, 원본 라이브러리) web.xml 째 내장 Tomcat 9
cp "$C/before-pom.xml" "$W/before/pom.xml"
(cd "$W/before" && mvn_retry dependency:copy-dependencies -DoutputDirectory=tomcat-lib)
d=$W/before/webapp; cp -r "$O/src/main/webapp" "$d"; mkdir -p "$d/WEB-INF/classes" "$d/WEB-INF/lib"
cp -r "$O/src/main/resources/"* "$d/WEB-INF/classes/"
javac -nowarn --release 8 -encoding UTF-8 -cp "$LEGACY" -d "$d/WEB-INF/classes" $(find "$O/src/main/java" -name '*.java')
for j in ${LEGACY//:/ }; do case $j in *servlet-api*) ;; *) cp "$j" "$d/WEB-INF/lib/";; esac; done

# DB 두 벌(스키마 + 시드)
H2=$(tr ':' '\n' <<< "$LEGACY" | grep '/h2-')
for db in before after; do
  java -cp "$H2" org.h2.tools.RunScript -url "jdbc:h2:file:$W/db/$db;MODE=Oracle" -user sa -script "$B/bank-core/db/schema.sql"
  java -cp "$H2" org.h2.tools.RunScript -url "jdbc:h2:file:$W/db/$db;MODE=Oracle" -user sa -script "$B/bank-core/db/seed.sql"
  # 거래별 추가 시드(실명확인 갈래 고객·내역 기간 경계) — 사례가 그 값을 쓴다(D-055)
  for f in "$B"/bank-core/db/cases/*.seed.sql; do
    java -cp "$H2" org.h2.tools.RunScript -url "jdbc:h2:file:$W/db/$db;MODE=Oracle" -user sa -script "$f"
  done
done
rm -rf "$W/db-seed"; cp -r "$W/db" "$W/db-seed"   # compare.sh 가 판정마다 이것으로 되돌린다
echo "$H2" > "$W/tools/h2.path"

# 원본 VO 공유 jar — 채널처럼 /tx.do 응답(Java 직렬화)을 타입째 읽는다
(cd "$d/WEB-INF/classes" && jar cf "$W/shared/bank-vo.jar" $(find com -path '*/vo/*.class'))

# 판정 요청: HTTP 입구는 그래프에서(D-053 channel-requests — /tx.do·/mci.do·없는 경로)
JAVA_OPTS="${JAVA_OPTS:-} -Dstdout.encoding=UTF-8" "$S" channel-requests --src "$O" --out "$W/tools/requests.tsv" > "$W/channel-requests.log"
# 거래·인터페이스 사례도 거래 표·그래프에서(D-055 gateway-cases — 특성 케이스와 같은 입력 규칙 + 게이트웨이 규약 사례)
JAVA_OPTS="${JAVA_OPTS:-} -Dstdout.encoding=UTF-8" "$S" gateway-cases --src "$O" --out "$W/tools/cases.txt" > "$W/gateway-cases.log"
cp "$C/LegacyTomcat.java" "$X/TxCall.java" "$X/MciCall.java" "$X/TcpCall.java" "$K/compare.sh" "$K/check.sh" "$K/test-h2.py" "$ROOT/docs/verification/war-tomcat10/tomcat.sh" "$W/tools/"
javac -d "$W/tools/out" -cp "$W/before/tomcat-lib/*" "$W/tools/LegacyTomcat.java"
javac -d "$W/tools/out" -cp "$W/shared/bank-vo.jar" "$W/tools/TxCall.java" "$W/tools/MciCall.java" "$W/tools/TcpCall.java"
echo "준비 끝: bash $W/tools/compare.sh"
