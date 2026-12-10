# 현대화 에이전트 전 과정 데모 (D-060)

처음 보는 사람이 **분석 → 생성 → 검증 → assemble → adapt → channel-upgrade** 흐름을 한 번에 따라가게 하는 데모다.
벤치 앱(가상 은행 `benchmark/`: bank-core 백엔드 Spring 4.3·iBATIS, bank-channel 채널 JSP·MCI)을 한 명령으로 끝까지 돌리고,
단계별 산출물과 판정 요약(`SUMMARY.md`)을 남긴다. 생성은 **녹화 재생**이라 API 키가 없어도 되고 몇 번 돌려도 같다.

```bash
./gradlew :agent:harnessClasspath :app:installDist        # sysmri 명령·원본/대상 클래스패스
bash docs/verification/agent-demo/run.sh build/agent-demo  # → build/agent-demo/SUMMARY.md (받을 것이 캐시에 있으면 약 2분)
SKIP_CHANNEL=1 bash docs/verification/agent-demo/run.sh build/agent-demo   # ⑥ 빼고
```

필요: JDK 21, Maven(Central 접근). 벤치 원본은 건드리지 않는다. 2026-11-27 실행 결과 사본은 [`agent-demo/sample/`](agent-demo/sample/SUMMARY.md)
(`SAMPLE=docs/verification/agent-demo/sample` 로 돌리면 다시 만든다).

## 단계와 산출물

| 단계 | 명령 | 하는 일 | 볼 것(작업 폴더 안) |
| --- | --- | --- | --- |
| ① 분석 | `sysmri analyze` · `patterns` · `difficulty` · `trace` | 소스를 그래프(SQLite)로. 거래 패턴·현대화 난이도 순서·화면→테이블 경로 | `01-analyze/graph.db`·`difficulty.md`·`trace-ac0101.txt` |
| ② 생성 | `sysmri modernize --db graph.db --generated <녹화>` | 거래를 골라 원본을 H2 에서 실제로 돌려 골든을 남기고, 생성기에 브리프를 준다. 녹화 생성기는 `attempt-n/` 을 차례로 낸다 | `02-generate/<거래>/brief.md`·`golden.json` |
| ③ 검증 | (같은 명령, `--junit-cp --build-check`) | 시도마다 컴파일·같은 입력·같은 DB 로 원본과 비교(응답·테이블 차이·외부 호출). 다르면 차이를 피드백으로 다음 시도. 통과하면 JUnit 특성 테스트·pom 을 붙이고 `mvn test` | `02-generate/<거래>/report.md`·`attempt-n/verify.json` |
| ④ assemble | `sysmri assemble --from …` | 통과한 거래들을 Spring Boot 프로젝트 하나로(실행 클래스·pom·운영 설정·호환 입구 하나) | `04-assemble/app`·`sysmri/project.properties` |
| ⑤ adapt | `sysmri adapt <포트>` + `mvn test` | 거래가 기록용으로만 부르던 외부 연동 포트(실명확인·SMS)에 원본 어댑터를 옮겨 원본 구현과 견준 뒤 붙인다. 모은 프로젝트 전체 테스트 | `05-adapt/<포트>/report.md`·`mvn-test.log` |
| ⑥ channel-upgrade | OpenRewrite + `sysmri channel-upgrade` + `channel-requests` | 교살자로 남는 채널을 Boot 3 war 로. 그래프에서 뽑은 요청을 전(Tomcat 9)·후(Boot 3)에 보내 응답·백엔드 수신을 견준다 | `06-channel/compare.txt`·`06-channel/boot/SYSMRI-UPGRADE.md` |

옮기는 거래는 셋 — 계좌 조회 AC0101(조회, 빠른 성과 1순위), 계좌 이체 TR0201(쓰기·트랜잭션·SMS 알림 포트),
계좌 개설 BNKACC0102(MCI TCP 전문·실명확인 조회형 포트). 패턴·경계가 서로 달라 에이전트가 잡는 실수 종류가 다 드러난다.

## 녹화가 보여 주는 것 (시도 1 이 왜 틀렸나)

| 거래 | 시도 1 | 잡은 것 | 통과 |
| --- | --- | --- | --- |
| AC0101 | `custNo` trim 누락 | 앞뒤 공백 케이스 응답 차이 | 시도 2 |
| TR0201 | `@Transactional` 없음 → 시도 2 알림 누락 | 실패 뒤 테이블이 남음(쓰기 비교, D-028) → `NoticeSender` 호출 차이(D-034) | 시도 3 |
| BNKACC0102 | "안 보낸 값 = null" 가정 → 시도 2 실명확인 안 부름 | 빈 문자열 케이스 → 조회형 포트 호출 차이(D-036) | 시도 3 |
| RealNameVerifier 어댑터 | 빈 값 처리 누락 | 문자열 경계 케이스 7/9 | 시도 2 |

녹화는 사람이 쓴 "흔한 실수" 코드다(각 녹화 폴더 README). 실제 모델로 돌리려면 ②⑤의 `--generated <녹화>` 를
`--llm anthropic` 으로 바꾸고 `ANTHROPIC_API_KEY` 를 둔다(사용자 PC, [llm-generator.md](llm-generator.md)).
명령·결과 보기·예상 비용 한 장 안내는 [agent-live-run.md](agent-live-run.md).

## 함께 보면 좋은 것

단계 ③ 세부 [generated-build.md](generated-build.md) · ⑥ 세부 [channel-boot3.md](channel-boot3.md) ·
옛 채널을 그대로 둔 채 새 백엔드로 바꿔 끼우는 판정(호환 입구) [compat-tx.md](compat-tx.md) · 외부 WAS [war-tomcat10.md](war-tomcat10.md)
