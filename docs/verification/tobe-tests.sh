#!/usr/bin/env bash
# AS-IS 기준 TO-BE 검증(D-096) 전 과정 — LLM 없이:
#   ① AS-IS 기록(asis-record) → ② 손으로 짠 TO-BE 에 JUnit 생성·실행(tobe-tests --run)
#   → ③ 실행 중인 TO-BE 서버에 리플레이(tobe-replay) → ④ AS-IS 명세(asis-openapi)
# 같은 과정을 의도적 차이를 넣은 TO-BE(benchmark-tobe/deposit-tobe-drift)에도 돌려 차이 검출을 보인다.
#
# 쓰는 법: bash docs/verification/tobe-tests.sh [<산출 폴더>]   (기본 build/tobe-demo)
# 먼저: ./gradlew :agent:harnessClasspath :app:installDist   (JDK 21 필요)
set -euo pipefail
cd "$(dirname "$0")/../.."
ROOT=$(pwd)
OUT=$(realpath -m "${1:-build/tobe-demo}")
SYSMRI="$ROOT/app/build/install/sysmri/bin/sysmri"
H=agent/build/harness
export JAVA_OPTS="${JAVA_OPTS:-} -Dstdout.encoding=UTF-8 -Dstderr.encoding=UTF-8"
rm -rf "$OUT" && mkdir -p "$OUT"

echo "== ① AS-IS 기록 (원본 bank-core 를 그대로 돌린다)"
"$SYSMRI" asis-record --src benchmark --out "$OUT/record/AC0101" --legacy-cp @$H/legacy.cp
"$SYSMRI" asis-record ria:/screens/TR/TR0201.xml --tx TR0201 --legacy-prop notice.sender=smsNoticeSender \
  --src benchmark --out "$OUT/record/TR0201" --legacy-cp @$H/legacy.cp
REC="$OUT/record/AC0101,$OUT/record/TR0201"
MAP=benchmark-tobe/deposit-tobe/sysmri

# TO-BE 한 벌 준비: 원본 폴더 복사(+ 덮어쓸 변형) → 컴파일(사람 손으로는 mvn package)
prepare() { # <이름> [덮어쓸 폴더]
  local p="$OUT/$1/project"
  mkdir -p "$p" && cp -r benchmark-tobe/deposit-tobe/. "$p"
  if [ -n "${2:-}" ]; then cp -r "$2/src" "$p"; fi
  mkdir -p "$p/target/classes"
  javac -parameters -encoding UTF-8 --release 21 -nowarn -d "$p/target/classes" -cp "$(cat $H/target.cp)" \
    $(find "$p/src/main/java" -name '*.java')
  cp -r "$p/src/main/resources/." "$p/target/classes/"
}

run_all() { # <이름>
  local p="$OUT/$1/project"
  echo "== ② [$1] JUnit 생성·실행"
  "$SYSMRI" tobe-tests --record "$REC" --mappings "$MAP" --project "$p" \
    --tobe-cp "$p/target/classes:$(cat $H/tobe-test.cp)" --run --junit-cp @$H/junit.cp --out "$OUT/$1/junit" || true

  echo "== ③ [$1] 실행 중인 서버에 리플레이"
  local db="jdbc:h2:file:$OUT/$1/db/tobe;AUTO_SERVER=TRUE;MODE=Oracle"
  local port=$(( 18080 + RANDOM % 1000 ))
  java -cp "$p/target/classes:$(cat $H/target.cp)" com.acme.deposit.DepositApplication \
    --server.port=$port "--spring.datasource.url=$db" > "$OUT/$1/server.log" 2>&1 &
  local pid=$!
  for _ in $(seq 1 60); do
    grep -q "Started DepositApplication" "$OUT/$1/server.log" && break
    sleep 1
  done
  H2=$(tr ':' '\n' < $H/target.cp | grep '/h2-' | head -1)
  "$SYSMRI" tobe-replay --record "$REC" --mappings "$MAP" --base-url "http://localhost:$port" \
    --db-url "$db" --db-cp "$H2" --out "$OUT/$1/replay" || true
  kill $pid; wait $pid 2>/dev/null || true
}

prepare pass
prepare drift benchmark-tobe/deposit-tobe-drift
run_all pass
run_all drift

echo "== ④ AS-IS 명세 (기록 케이스를 예시로 단 OpenAPI + 스웨거 화면)"
"$SYSMRI" asis-openapi --record "$REC" --mappings "$MAP" --out "$OUT/openapi"

echo
echo "산출물: $OUT"
for f in pass/junit pass/replay drift/junit drift/replay; do
  echo "  $f/report.md: $(grep '^| \*\*합계' "$OUT/$f/report.md" || echo '없음')"
done
