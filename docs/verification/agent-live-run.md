# 실제 Claude 키로 현대화 에이전트 한 바퀴 (한 장 안내)

지금까지 데모(`agent-demo/run.sh`, D-060)는 **녹화 재생**(`--generated`)이라 과금이 없었다. 여기서는 같은 거래를
`--llm anthropic` 으로 바꿔 **실제 Claude 가 코드를 쓰게** 한다. 통과 판정은 녹화 때와 똑같이 에이전트의 차등 검증이 한다.
명령은 모두 리포에서 확인한 것이다(2026-11-29, `ff21b35`). 비용 숫자는 **추정**이고 근거를 함께 적었다.

## 0. 준비 (한 번)

| 필요 | 확인 | 비고 |
| --- | --- | --- |
| JDK 21 이상 | `java -version` | Gradle·sysmri·원본 하네스 모두 |
| Maven | `mvn -v` | `--build-check`(생성 프로젝트 `mvn test`)용. 사내망이면 `~/.m2/settings.xml` 미러 |
| git·bash | | macOS·Linux·WSL. 아래 명령은 bash 기준 |
| API 키 | [Console](https://platform.claude.com/) → API Keys | 결제 수단 등록 필요. 지출 한도를 낮게 걸어 두면 안심 |

```bash
# 받기 (처음이면 clone, 이미 있으면 pull)
git clone https://github.com/drsmin/sys-mri.git && cd sys-mri      # Private — GitHub 로그인 필요
git checkout main && git pull                                        # 이미 받아 둔 경우

./gradlew :agent:harnessClasspath :app:installDist   # sysmri 명령 + 원본/대상/JUnit 클래스패스(@agent/build/harness/*.cp)
export ANTHROPIC_API_KEY=sk-ant-...                  # 키는 코드·파일에 두지 않는다(SDK 가 환경에서 읽음)

# 연결만 확인 — 짧은 요청 한 번(effort low, 출력 상한 2000 → 최대 약 $0.04)
SYSMRI_LIVE_LLM=1 ./gradlew :llm-anthropic:test --tests '*Live*'
```

## 1. 거래 하나 (AC0101 계좌 조회 — 가장 쉬운 것부터)

```bash
S=app/build/install/sysmri/bin/sysmri; H=agent/build/harness; W=build/live
export JAVA_OPTS="-Dstdout.encoding=UTF-8"
CP="--legacy-cp @$H/legacy.cp --target-cp @$H/target.cp --junit-cp @$H/junit.cp"

$S analyze benchmark --out $W/graph.db                     # ① 분석(그래프). 과금 없음

$S modernize jsp:/WEB-INF/jsp/account/accountList.jsp \
  --db $W/graph.db --root benchmark --llm anthropic --out $W/ac0101 $CP --build-check
echo "종료 코드 $?"     # 0 통과 · 1 검증 실패(시도를 다 씀) · 2 검증은 통과했는데 생성 폴더 mvn test 실패
```

선택 인자(기본값): `--llm-model claude-opus-5-5` · `--llm-effort high`(low~max) · `--llm-max-tokens 64000` ·
`--max-attempts 3` · `--llm-fallbacks on`(사내 게이트웨이·Bedrock·Vertex 면 `off`). 주소 변경은 `ANTHROPIC_BASE_URL`.

## 2. 나머지 두 거래 (데모와 같은 인자, `--generated` 자리만 `--llm anthropic`)

```bash
$S modernize ria:/screens/TR/TR0201.xml --tx TR0201 --legacy-prop notice.sender=smsNoticeSender \
  --db $W/graph.db --root benchmark --llm anthropic --out $W/tr0201 $CP --build-check        # 이체(쓰기·SMS 포트)
$S modernize xscr:/xscreens/ACC/ACC0102.xml \
  --db $W/graph.db --root benchmark --llm anthropic --out $W/bnkacc0102 $CP --build-check    # 개설(MCI·실명확인)
```

셋 다 통과하면 데모 ④⑤ 를 그대로 이을 수 있다: `$S assemble --from "$W/ac0101,$W/tr0201,$W/bnkacc0102" --out $W/app --artifact bank-modern`,
어댑터는 `run.sh` 의 `adapt` 줄에서 `--generated …` 를 `--llm anthropic` 으로 바꾼다(과금 추가).

## 3. 결과 보기 (`$W/<거래>/` 안)

| 볼 것 | 파일 |
| --- | --- |
| 통과 여부·시도별 같은 케이스 수·피드백 | `report.md` (화면에도 같은 내용이 찍힌다) |
| 시도별 검증 세부 | `attempt-n/verify.json` |
| JUnit 특성 테스트(원본 결과를 기대값으로 고정) | `report.md` "JUnit 특성 테스트" 절 · `attempt-n/junit/junit.log` · 코드 `attempt-n/generated/src/test/` |
| 생성 프로젝트 단독 빌드 | `report.md` "빌드 확인" 절 · `attempt-n/build-check.log` |
| 모델 응답 원문·토큰 | `llm/attempt-n.response.md` · `llm/attempt-n.usage.json`(model·stopReason·inputTokens·cacheReadTokens·outputTokens) |

```bash
# 토큰 합과 대략 금액(Opus 5.5 단가). outputTokens 에는 사고(thinking) 토큰도 들어 있다
python3 -c "import json,glob,sys;u=[json.load(open(f)) for f in glob.glob(sys.argv[1]+'/*/llm/*.usage.json')];
i,r,o=(sum(x[k] for x in u) for k in('inputTokens','cacheReadTokens','outputTokens'));print(f'호출 {len(u)} 입력 {i} 캐시읽기 {r} 출력 {o} ≈ \${(i*4+r*0.2+o*20)/1e6:.2f}')" $W
```

⚠ `usage.json` 에는 **캐시 쓰기 토큰이 없다**(SDK `cache_creation_input_tokens` 를 아직 안 남김). 첫 시도의 브리프가 여기 해당해 거래당 몇 센트가 빠진다.
정확한 금액은 Console 의 Usage·Cost 화면이 기준이다. 다시 돌리기(과금 없음): 같은 명령에서 `--llm anthropic` 을 `--generated $W/ac0101/llm` 로.

## 4. 예상 비용 (추정)

**단가(공식, 2026-11-29 확인 — [pricing](https://platform.claude.com/docs/en/about-claude/pricing)):** 기본 모델 `claude-opus-5-5`
입력 $4 · 5분 캐시 쓰기 $5 · 캐시 읽기 $0.20 · 출력 $20 (/백만 토큰). 사고 토큰은 출력으로 과금.

**한 거래의 모양(리포에서 실측·추정):** 시도 1 = 시스템 지시 + 브리프, 시도 2·3 = 같은 대화에 피드백만 이어 붙임(앞부분은 캐시 읽기).
브리프 실측 AC0101 1.5만 자 · BNKACC0102 2.9만 자 · TR0201 3.9만 자 → **약 5K · 11K · 15K 토큰**(글자 수로 어림).
응답 코드 3.5~6.3KB(녹화 기준) ≈ 2K 토큰 + 사고(effort high) **3K~25K 토큰(가장 불확실)** → 시도당 출력 5K~27K.
입력은 거래당 $0.03~0.15 로 작고, **비용의 대부분은 출력**이다.

| 경우 | 한 거래 | 거래 셋 |
| --- | --- | --- |
| 1번에 통과, 짧게 생각 | $0.1~0.3 | $0.5~0.8 |
| **2번 시도(녹화가 보인 흔한 경우)** | **$0.5~1.0** | **$1.5~3** |
| 3번 다 씀, 길게 생각 | $1.2~1.8 | $4~5.5 |
| 설정상 상한(3회 × 출력 64K 꽉 참) | 약 $4 | 약 $12 |

환율 1,400원 가정 시 거래 셋 흔한 경우 **약 2,000~4,200원**, 상한 약 17,000원. 줄이려면 `--llm-effort medium`(사고가 줄어 출력이 준다 — 통과율은 직접 재 볼 것).

## 5. 흔한 실패와 대처

| 증상 | 원인·대처 |
| --- | --- |
| `Anthropic 인증 실패 — ANTHROPIC_API_KEY…` | 키 누락·오타. 같은 셸에서 `export` 했는지 확인 |
| `Anthropic API 오류 400 … credit balance` | Console 결제·크레딧 |
| `Anthropic API 오류 429` / `529` | 요청 한도·혼잡. 잠시 뒤 다시(SDK 가 기본 2번 재시도) |
| `Anthropic 호출 실패(키·네트워크·ANTHROPIC_BASE_URL 확인)` | 사내 프록시·방화벽. `api.anthropic.com` 443 허용, 게이트웨이면 `ANTHROPIC_BASE_URL` + `--llm-fallbacks off` |
| `없음: …/legacy.cp — 먼저 ./gradlew …` / `--legacy-cp 가 필요하다` | 0단계 `./gradlew :agent:harnessClasspath :app:installDist` 를 다시 |
| `설치된 어댑터 없음` | `app/build.gradle.kts` 에서 `llm-anthropic` 을 뺀 빌드(폐쇄망용). 되돌리고 다시 빌드 |
| 종료 1, `report.md` 에 다른 케이스가 남음 | 모델이 3번 안에 못 맞춤 — 그 자체가 결과다. 피드백 절을 보고 `--max-attempts 5` 로 다시(비용 늘어남) |
| 종료 2 | 검증은 통과, 생성 폴더 `mvn test` 실패 — `attempt-n/build-check.log`. Maven Central 429 면 다시 |
| 노트에 "출력 상한에 걸려 잘림" | `--llm-max-tokens` 를 올린다(최대 128000) |
| `stopReason` 이 `refusal` | 안전 판단 거절 — 그 시도는 빈 결과. 기본으로 서버 측 대체 모델이 켜져 있어 드물다 |

## 6. OpenRouter 로 다른 모델 고르기 (무료 모델 포함, D-092)

OpenRouter 키 하나로 여러 공급자 모델을 `--llm-model` 만 바꿔 가며 쓴다. 어댑터는 의존성이 없다(JDK HttpClient). 위 1~3절과 **같은 명령**에서
`--llm anthropic` 자리만 `--llm openrouter --llm-model <모델 id>` 로 바꾼다. 결과·녹화(`llm/attempt-n.usage.json`) 모양도 같다.

```bash
git checkout main && git pull                         # 이 기능은 D-092 이후 main 에 있다
./gradlew :agent:harnessClasspath :app:installDist    # 다시 빌드해야 openrouter 어댑터가 들어간다
export OPENROUTER_API_KEY=sk-or-...                   # https://openrouter.ai/keys — 코드·파일에 두지 않는다

# 연결만 확인(짧은 요청 한 번, 무료 모델이면 과금 없음)
SYSMRI_LIVE_LLM=1 SYSMRI_OPENROUTER_MODEL=qwen/qwen3-coder:free ./gradlew :llm-openrouter:test --tests '*Live*'

S=app/build/install/sysmri/bin/sysmri; H=agent/build/harness; W=build/live-or
CP="--legacy-cp @$H/legacy.cp --target-cp @$H/target.cp --junit-cp @$H/junit.cp"
$S analyze benchmark --out $W/graph.db
$S modernize jsp:/WEB-INF/jsp/account/accountList.jsp --db $W/graph.db --root benchmark \
  --llm openrouter --llm-model qwen/qwen3-coder:free --out $W/ac0101 $CP --build-check
```

- **모델 id:** 무료는 끝이 `:free`. 목록이 자주 바뀌니 [openrouter.ai/models?q=free](https://openrouter.ai/models?q=free) 에서 코딩 잘하고
  맥락이 긴(브리프 최대 약 15K 토큰 + 응답) 것을 고른다. `qwen/qwen3-coder:free` 는 예시일 뿐이다. 유료 모델(예 `anthropic/claude-opus-5-5`)은 크레딧 필요.
- **선택 인자:** `--llm-max-tokens`(기본은 안 보냄 = 모델 기본, 잘리면 올린다) · `--llm-effort`(`low`·`medium`·`high` 등 추론 모델만,
  기본은 안 보냄). `--llm-fallbacks` 는 Anthropic 전용이라 거절한다. 주소 변경 `OPENROUTER_BASE_URL`(사내 OpenAI 호환 게이트웨이 `/v1` 도 된다).
- **OpenAI 형식 서버(D-135):** `--llm openai --llm-model <모델명>` + `OPENAI_BASE_URL=<서버>/v1`·`OPENAI_API_KEY`(내부 서버면 생략). OpenRouter 전용 `X-Title`·`reasoning` 대신 표준 `reasoning_effort` 를 보낸다.
  `OPENAI_BASE_URL` 이 없으면 `OPENROUTER_BASE_URL`·키를 짝으로 넘겨받는다(OpenRouter 키를 api.openai.com 으로 보내지 않는다).
- **⚠ 호출 제한:** 무료 모델은 분당 약 20번, 하루 약 50번(크레딧 $10 이상 산 계정은 약 1000번) — 바뀔 수 있어 [limits 문서](https://openrouter.ai/docs/api-reference/limits)가
  기준. 거래 하나가 최대 `--max-attempts`(기본 3)번 부르므로 거래 셋 = 최대 9번. 429·5xx·연결 끊김(스트림 *안*에 온 과부하 오류·받는 도중 끊김 포함)이면 어댑터가
  `Retry-After` 또는 10·20·40초를 기다려 3번까지 다시 보내고, 그래도면 `OpenRouter 호출 제한(429)…` 등으로 멈춘다 → 잠시 뒤 다시 하거나 다른 모델.
  무료 모델은 붐비는 시간에 느리거나 끊기고, `upstream rate-limited`(공급자 한 곳뿐인 Google AI Studio 무료판) 는 수십 분 이어지기도 한다.
  모델 비교(2026-12-02, 무료 6종 + Opus 5.5 직접 응답 `opus/`)는 프로젝트 폴더 `sys-mri/model-compare-v1/`.
- **⚠ 데이터:** 무료 엔드포인트 공급자는 입력을 기록·학습에 쓸 수 있다(OpenRouter 계정 Settings → Privacy 에서 허용해야 쓰이는 모델도 있다).
  **실제 은행 소스·사내 코드·고객 데이터는 절대 보내지 않는다 — 가상 벤치마크(`benchmark/`)만.** 실제 소스는 사내 승인된 경로로만.
- **비용:** 무료 모델은 $0. 토큰 합은 3절 python 한 줄을 그대로 쓴다(금액 식은 Opus 단가라 무시). 통과율은 모델마다 크게 다르니 `report.md` 로 비교한다.

| 증상 | 원인·대처 |
| --- | --- |
| `OPENROUTER_API_KEY 가 없다` / `OpenRouter 인증 실패` | 키 누락·오타. 같은 셸에서 `export` |
| `--llm openrouter 는 --llm-model … 가 필요하다` | 모델 id 를 준다 |
| `OpenRouter 모델·경로를 못 찾음` (404) | id 오타 또는 무료판이 내려감 → 목록에서 다시 고른다. Privacy 설정 때문에 쓸 공급자가 없을 때도 404 |
| `OpenRouter 크레딧 부족` (402) | 유료 모델이다 — `:free` 를 고르거나 크레딧 |
| `OpenRouter 응답 중 오류 …` | 공급자 쪽 끊김. 다시 하거나 다른 모델 |
| `OpenRouter 호출 실패(네트워크·프록시…)` | 사내 프록시면 `export JAVA_OPTS="-Dhttps.proxyHost=… -Dhttps.proxyPort=…"`, `openrouter.ai` 443 허용 |

관련: 흐름 [agent-demo.md](agent-demo.md) · 생성기 세부·키 없는 시험 [llm-generator.md](llm-generator.md) · 빌드 확인 [generated-build.md](generated-build.md)
