#!/usr/bin/env bash
# 현대화 에이전트 전 과정 데모 — 벤치 앱(가상 은행)으로 한 명령에 끝까지 돈다. 처음 보는 사람이 흐름을 따라가게 하는 것이 목적.
#   bash docs/verification/agent-demo/run.sh build/agent-demo        → <작업 폴더>/SUMMARY.md
# 단계: ① 분석 → ② 생성(녹화 재생, API 키 없음) → ③ 검증(원본과 차등 비교 + JUnit + 생성 프로젝트 빌드) → ④ assemble
#       → ⑤ adapt(운영 어댑터) + 모은 프로젝트 mvn test → ⑥ channel-upgrade(남는 채널 Boot 3, 전후 같은 요청 판정)
# 필요: JDK 21, mvn(Maven Central), ./gradlew :agent:harnessClasspath :app:installDist
# SKIP_CHANNEL=1 이면 ⑥ 을 건너뛴다(OpenRewrite·Tomcat 받기가 가장 오래 걸린다). 벤치 원본은 건드리지 않는다.
set -euo pipefail
ROOT=$(cd "$(dirname "$0")/../../.." && pwd); K=$ROOT/docs/verification/agent-demo
W=$(mkdir -p "$1" && cd "$1" && pwd)
rm -rf "$W"/{01-analyze,02-generate,04-assemble,05-adapt,06-channel,SUMMARY.md}
mkdir -p "$W"/{01-analyze,02-generate,04-assemble,05-adapt}
S=$ROOT/app/build/install/sysmri/bin/sysmri; H=$ROOT/agent/build/harness; R=$ROOT/agent/src/test/resources/replay
for f in "$S" "$H/legacy.cp" "$H/target.cp" "$H/junit.cp" "$H/channel.cp"; do
  [ -e "$f" ] || { echo "없음: $f — 먼저 ./gradlew :agent:harnessClasspath :app:installDist" >&2; exit 1; }
done
command -v mvn > /dev/null || { echo "mvn 이 필요하다(생성 프로젝트 빌드·채널 업그레이드)" >&2; exit 1; }
export JAVA_OPTS="${JAVA_OPTS:-} -Dstdout.encoding=UTF-8"
CP="--legacy-cp @$H/legacy.cp --target-cp @$H/target.cp --junit-cp @$H/junit.cp"
mvn_retry() { for i in 1 2 3 4; do mvn -B -q "$@" && return 0; sleep 20; done; return 1; }
step() { printf '\n━━ %s  (%s)\n' "$1" "$(date +%H:%M:%S)"; }
T0=$(date +%s); declare -A SEC
lap() { SEC[$1]=$(($(date +%s) - T0)); T0=$(date +%s); }
cd "$ROOT"

# ── ① 분석: 소스를 그래프로(SQLite 스냅샷). 이후 단계는 이 그래프를 읽는다
step "① 분석"
A=$W/01-analyze
$S analyze benchmark --out "$A/graph.db" | tee "$A/analyze.txt"
$S stack --db "$A/graph.db" > "$A/stack.txt"
$S patterns --db "$A/graph.db" > "$A/patterns.txt"
$S difficulty --db "$A/graph.db" --format md --out "$A/difficulty.md" > /dev/null
$S trace jsp:/WEB-INF/jsp/account/accountList.jsp --db "$A/graph.db" > "$A/trace-ac0101.txt"
lap analyze

# ── ②③ 생성·검증: 거래마다 원본을 돌려 골든을 남기고, 녹화된 생성 결과(attempt-n)를 차례로 컴파일·비교한다.
#    통과한 시도엔 JUnit 특성 테스트를 붙여 돌리고(--junit-cp), 생성 프로젝트를 mvn test 로 빌드한다(--build-check)
step "②③ 생성(녹화 재생)·검증"
G=$W/02-generate
TXS=(ac0101 tr0201 bnkacc0102)
modernize() { # 이름 진입점 [추가 인자…]
  local n=$1 e=$2; shift 2
  echo "· $n ($e)"
  $S modernize "$e" --db "$A/graph.db" --root benchmark --generated "$R/$n" --out "$G/$n" $CP --build-check "$@" > "$G/$n.log"
}
modernize ac0101 jsp:/WEB-INF/jsp/account/accountList.jsp
modernize tr0201 ria:/screens/TR/TR0201.xml --tx TR0201 --legacy-prop notice.sender=smsNoticeSender
modernize bnkacc0102 xscr:/xscreens/ACC/ACC0102.xml
lap generate

# ── ④ assemble: 통과한 거래 셋을 한 Spring Boot 프로젝트로(실행 클래스·pom·운영 설정 하나, 호환 입구 /tx.do)
step "④ assemble"
P=$W/04-assemble/app
$S assemble --from "$G/ac0101,$G/tr0201,$G/bnkacc0102" --out "$P" --artifact bank-modern | tee "$W/04-assemble/assemble.log"
lap assemble

# ── ⑤ adapt: 거래들이 쓰는 외부 연동 포트에 원본 어댑터(실명확인·SMS)를 옮겨 붙이고, 모은 프로젝트 전체를 mvn test
step "⑤ adapt + 모은 프로젝트 mvn test"
D=$W/05-adapt
$S adapt RealNameVerifier --project "$P" --src benchmark --generated "$R/adapter-realname" --out "$D/realname" $CP > "$D/realname.log"
$S adapt NoticeSender --impl com.bank.common.notice.SmsNoticeSender --project "$P" --src benchmark \
  --generated "$R/adapter-sms-tr0201" --out "$D/sms" $CP > "$D/sms.log"
ok=
for i in 1 2 3 4; do (cd "$P" && mvn -B test > "$D/mvn-test.log" 2>&1) && { ok=1; break; }; grep -q 'Tests run:.*Failures: [1-9]\|COMPILATION ERROR' "$D/mvn-test.log" && break; sleep 20; done
[ -n "$ok" ] || { tail -n 40 "$D/mvn-test.log"; exit 1; }
lap adapt

# ── ⑥ channel-upgrade: 교살자로 남는 채널을 OpenRewrite + sysmri channel-upgrade 로 Boot 3 에 올리고,
#    분석 그래프에서 뽑은 요청(channel-requests)을 전·후에 보내 응답·백엔드 수신이 같은지 본다(D-047·049·053)
if [ -z "${SKIP_CHANNEL:-}" ]; then
  step "⑥ channel-upgrade"
  C=$W/06-channel
  bash "$ROOT/docs/verification/channel-boot3/prepare.sh" "$C" > "$W/06-channel.prepare.log" 2>&1 || { tail -n 40 "$W/06-channel.prepare.log"; exit 1; }
  bash "$C/tools/compare.sh" | tee "$C/compare.txt"
  lap channel
fi

python3 "$K/summary.py" "$W" "${SEC[analyze]}" "${SEC[generate]}" "${SEC[assemble]}" "${SEC[adapt]}" "${SEC[channel]:-}" > "$W/SUMMARY.md"
# SAMPLE=<폴더> 면 요약과 단계별 보고서를 그 폴더에 복사한다(작업 폴더 경로는 <작업 폴더> 로) — docs/verification/agent-demo/sample 이 이것
if [ -n "${SAMPLE:-}" ]; then
  mkdir -p "$SAMPLE"; rm -f "$SAMPLE"/*.md "$SAMPLE"/*.txt
  cp "$W/SUMMARY.md" "$W/01-analyze/difficulty.md" "$W/01-analyze/trace-ac0101.txt" "$W/01-analyze/patterns.txt" "$SAMPLE/"
  for t in "${TXS[@]}"; do cp "$W/02-generate/$t/report.md" "$SAMPLE/02-$t-report.md"; done
  cp "$W/04-assemble/assemble.log" "$SAMPLE/04-assemble.txt"
  for d in realname sms; do cp "$W/05-adapt/$d/report.md" "$SAMPLE/05-adapt-$d-report.md"; done
  [ -f "$W/06-channel/compare.txt" ] && cp "$W/06-channel/compare.txt" "$SAMPLE/06-channel-compare.txt"
  sed -i "s#$W#<작업 폴더>#g; s#$ROOT/##g" "$SAMPLE"/*
fi
step "끝 — $W/SUMMARY.md"
cat "$W/SUMMARY.md"
