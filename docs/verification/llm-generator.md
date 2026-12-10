# LLM 생성기 실행·검증 (D-027)

현대화 에이전트(`sysmri modernize`)가 Claude 로 새 코드를 만들게 하는 방법. 통과 판정은 늘 에이전트의 차등 검증이 한다.

## 키 없이 (기본 — CI·폐쇄망)

`bash scripts/check.sh` 에 다 들어 있다. 과금·네트워크 없음.

| 시험 | 보는 것 |
| --- | --- |
| `agent` `FileBlocksTest` | `<file path>` 블록 풀기, 코드 울타리 벗기기, 프로젝트 밖 경로 거절 |
| `agent` `LlmGeneratorTest` | 피드백을 같은 대화에 잇기, 바뀐 파일만 덮어 쓰기, 녹화 → `DirectoryGenerator` 재실행이 같은 파일, 거절·잘림 |
| `agent` `ModernizationAgentBenchmarkTest` (LLM 케이스) | 가짜 모델로 AC0101 전 과정: 1차 trim 누락 → 피드백이 모델에 감 → 서비스 파일 하나만 고쳐 2차 통과 |
| `llm-anthropic` `AnthropicChatModelTest` | 로컬 가짜 Messages API(SSE)로 요청 모양(model·effort·fallbacks·cache_control·대화 순서)과 응답 모으기, 401 안내 |
| `llm-openrouter` `OpenRouterChatModelTest` | 로컬 가짜 chat completions(SSE)로 요청 모양(system 첫 메시지·stream·include_usage·줄 때만 max_tokens/reasoning)·응답 모으기·토큰·멈춤 이유 변환·401/429 안내·429 재시도·중간 오류 (D-092) |

## 키가 있을 때 — 실제 모델로 한 바퀴

거래 셋을 데모와 같은 인자로 돌리는 명령·예상 비용은 [agent-live-run.md](agent-live-run.md).

```bash
export ANTHROPIC_API_KEY=sk-ant-...           # 또는 ant auth login (SDK 가 프로필을 읽는다)
./gradlew :agent:harnessClasspath :app:installDist
app/build/install/sysmri/bin/sysmri modernize --src benchmark --llm anthropic --out build/modernize-llm \
  --legacy-cp @agent/build/harness/legacy.cp --target-cp @agent/build/harness/target.cp \
  --channel-cp @agent/build/harness/channel.cp --junit-cp @agent/build/harness/junit.cp
```

- 선택: `--llm-model claude-opus-5-5`(기본) · `--llm-effort high`(기본, `low`~`max`) · `--llm-max-tokens 64000` ·
  `--llm-fallbacks on|off`(서버 측 대체 모델 베타 — 사내 게이트웨이·Bedrock·Vertex 면 `off`). 주소를 바꾸려면 `ANTHROPIC_BASE_URL`.
- 산출물: `build/modernize-llm/report.md`(통과 여부·시도별 케이스)·`brief.md`·`attempt-n/verify.json`,
  녹화 `llm/attempt-n/`·`llm/attempt-n.response.md`·`llm/attempt-n.usage.json`(토큰·캐시 읽기·멈춘 이유).
- 다시 돌리기(LLM·과금 없이 같은 코드): `--generated build/modernize-llm/llm` 으로 바꿔 실행.
- 쓰기 거래(이체, D-028): 진입점과 거래코드, 원본 실행 환경 값을 준다 —
  `modernize ria:/screens/TR/TR0201.xml --tx TR0201 --legacy-prop notice.sender=smsNoticeSender …`(나머지 인자는 위와 같다).
  업무 케이스는 `benchmark/bank-core/db/cases/TR0201.tsv` 를 저절로 읽는다. 원본의 출금 알림(`NoticeSender.send`)은 기록용 구현이
  받아 `ext` 로 비교한다(D-034) — 모델이 알림을 빠뜨리면 성공 케이스가 떨어진다.
- 통과하면 `attempt-n/generated/src/test/` 에 원본 결과를 기대값으로 고정한 JUnit 특성 테스트가 생긴다(D-035). `--junit-cp` 를 주면
  에이전트가 그 테스트를 돌려 `report.md` 에 통과 수를 싣는다(로그 `attempt-n/junit/junit.log`).
- 연결만 확인(짧은 요청 한 번, 과금): `SYSMRI_LIVE_LLM=1 ./gradlew :llm-anthropic:test --tests '*Live*'`.
- OpenRouter(D-092): `--llm openrouter --llm-model <id>` · 키 `OPENROUTER_API_KEY` · 실행 안내는 [agent-live-run.md](agent-live-run.md) 6절.

## 폐쇄망

`app/build.gradle.kts` 의 `runtimeOnly(project(":llm-anthropic"))` 를 빼고 빌드하면 SDK 가 배포물에 들어가지 않는다.
`--llm` 은 "설치된 어댑터 없음"으로 멈추고 `--generated` 는 그대로 돈다. 사내 LLM 은 `ChatModelProvider` 를 구현한 모듈 하나로 붙인다.
사내 게이트웨이·vLLM·Ollama 가 OpenAI 형식이면 `--llm openai --llm-model <모델명>` + `OPENAI_BASE_URL=<서버>/v1`(키 `OPENAI_API_KEY`, 없어도 됨) — 같은 `llm-openrouter` 모듈이 OpenRouter 전용 머리·필드 없이 보낸다(D-135).
