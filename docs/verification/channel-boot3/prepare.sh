#!/usr/bin/env bash
# 남는 채널(bank-channel) Boot 3 업그레이드 시험을 다시 만든다(D-047). 벤치 원본은 건드리지 않고 <작업 폴더>에 사본을 만든다.
#   bash docs/verification/channel-boot3/prepare.sh build/channel-boot3 && bash build/channel-boot3/tools/compare.sh
#   둘째 인자 converters: 원본 dispatcher XML 이 변환기를 직접 고른 변형(channel-upgrade 가 JSON charset 을 못 고친다) — repair.sh 로 보정 루프(D-052)
# 필요: JDK 21, mvn(Maven Central), ./gradlew :agent:harnessClasspath :app:installDist (channel.cp·sysmri 명령)
set -euo pipefail
ROOT=$(cd "$(dirname "$0")/../../.." && pwd); K=$ROOT/docs/verification/channel-boot3; O=$ROOT/benchmark/bank-channel
W=$(mkdir -p "$1" && cd "$1" && pwd); rm -rf "$W"/{original,rewrite,boot,before,tools}; mkdir -p "$W"/{original,rewrite,before,tools/out}
mvn_retry() { for i in 1 2 3 4; do mvn -B -q "$@" && return 0; sleep 20; done; return 1; }

# 원본 사본(변형이면 전·후 모두 같은 변형에서 시작한다)
cp -r "$O"/* "$W/original/"; O=$W/original
if [ "${2:-}" = converters ]; then
  python3 - "$O/src/main/webapp/WEB-INF/config/dispatcher-servlet.xml" <<'PY'
import sys; p=sys.argv[1]; s=open(p).read()
s=s.replace('<mvc:annotation-driven/>','''<mvc:annotation-driven>
        <mvc:message-converters>
            <bean class="org.springframework.http.converter.json.MappingJackson2HttpMessageConverter"/>
        </mvc:message-converters>
    </mvc:annotation-driven>''')
open(p,'w').write(s)
PY
fi

# 1단위: OpenRewrite 기계 변환(Spring 6·jakarta·Java 17). 원본 pom 은 source 1.6 이라 release 8 로 두고 플러그인만 더한다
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
# 작업 폴더가 상위 저장소의 .gitignore(build/) 안이면 OpenRewrite 가 파일을 건너뛴다 — 사본을 자체 git 저장소로
(cd "$W/rewrite" && git init -q && git add -A && git -c user.name=sysmri -c user.email=sysmri@example.invalid commit -qm original \
  && mvn_retry org.openrewrite.maven:rewrite-maven-plugin:6.46.1:run && git diff --stat > ../rewrite.stat)

# 2~4단위: Boot 3 빌드·진입·응답 보정 — sysmri channel-upgrade(D-049)가 web.xml·pom·XML 에서 만든다
"$ROOT/app/build/install/sysmri/bin/sysmri" channel-upgrade --module "$W/rewrite" --out "$W/boot" > "$W/channel-upgrade.log"
(cd "$W/boot" && mvn_retry package -DskipTests)

# 업그레이드 전: 원본 그대로(release 8, 벤치 pom 의존성)를 web.xml 째 내장 Tomcat 9 에
cp "$K/before-pom.xml" "$W/before/pom.xml"
(cd "$W/before" && mvn_retry dependency:copy-dependencies -DoutputDirectory=tomcat-lib)
CP=$(cat "$ROOT/agent/build/harness/channel.cp")
cp -r "$O/src/main/webapp" "$W/before/webapp"; mkdir -p "$W/before/webapp/WEB-INF/classes" "$W/before/webapp/WEB-INF/lib"
cp -r "$O/src/main/resources/"* "$W/before/webapp/WEB-INF/classes/"
javac -nowarn --release 8 -encoding UTF-8 -cp "$CP" -d "$W/before/webapp/WEB-INF/classes" $(find "$O/src/main/java" -name '*.java')
for j in ${CP//:/ }; do case $j in *servlet-api*) ;; *) cp "$j" "$W/before/webapp/WEB-INF/lib/";; esac; done

cp "$K/StubBackend.java" "$K/LegacyTomcat.java" "$K/compare.sh" "$K/check.sh" "$ROOT/docs/verification/war-tomcat10/tomcat.sh" "$W/tools/"
# 외부 WAS 판정(D-056)에서 context.xml 의 JNDI 자원이 실제로 만들어지는지 보려고 시험 DB 드라이버(H2)를 WAS lib 에 넣는다
tr ':' '\n' < "$ROOT/agent/build/harness/legacy.cp" | grep '/h2-' > "$W/tools/h2.path"
# 판정 요청 목록: 원본 사본을 분석한 그래프에서(D-053). 값은 벤치 시드에 있는 고객·계좌
JAVA_OPTS="${JAVA_OPTS:-} -Dstdout.encoding=UTF-8" "$ROOT/app/build/install/sysmri/bin/sysmri" channel-requests --src "$O" \
  --values "$K/request-values.properties" --out "$W/tools/requests.tsv" > "$W/channel-requests.log"
javac -d "$W/tools/out" -cp "$W/before/tomcat-lib/*" "$W/tools/LegacyTomcat.java"
echo "준비 끝: bash $W/tools/compare.sh"
