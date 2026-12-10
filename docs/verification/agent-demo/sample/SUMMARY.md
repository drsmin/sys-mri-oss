# 현대화 에이전트 전 과정 데모 — 판정 요약

벤치 앱(가상 은행, `benchmark/`)을 `docs/verification/agent-demo/run.sh` 한 명령으로 끝까지 돌린 결과다.
생성은 녹화 재생(`agent/src/test/resources/replay/`, LLM 없음)이라 몇 번 돌려도 같은 시도 차례가 나온다.

## 한눈에

| 단계 | 판정 |
| --- | --- |
| ① 분석 | 그래프 저장 |
| ②③ 생성·검증 | 거래 3개 모두 통과 |
| ④ assemble | 완료 |
| ⑤ adapt·mvn test | 어댑터 모두 통과 · mvn test 87개 성공 |
| ⑥ channel-upgrade | 요청 11개 중 같음 11 |

## ① 분석 · 3초

- 파일 70개 분석 → 노드 280 · 엣지 298 (`01-analyze/graph.db`, 이후 단계가 이 그래프를 읽는다)
- 거래 패턴: 거래 7개 · 비정형 43% · 검토 대기 3건 (임계값 80%) (`patterns.txt`)
- 현대화 순서(난이도 낮은 것부터, `difficulty.md`) — 이 데모가 옮기는 거래는 ✔

| 순서 | 화면 | 총점 | 패턴 | 빠른 성과 |
| --- | --- | --- | --- | --- |
| 1 | 계좌 조회 ✔ | 28 | P01 FULL | Y |
| 2 | 이체 내역 조회 | 30 | P03 FULL | Y |
| 3 | 잔액 조회 | 34 | P01 PARTIAL | - |
| 4 | mainWidget.jsp | 40 | P01 PARTIAL | - |
| 5 | 계좌 개설 ✔ | 41 | P04 FULL | - |
| 6 | 지점 안내 | 47 | 미분류 | - |
| 7 | 계좌 이체 ✔ | 51 | P02 FULL | - |

## ②③ 생성(녹화 재생)·검증 · 44초

거래마다 원본(Spring 4.3·iBATIS)을 H2 에서 실제로 돌려 특성 케이스(골든)를 남기고, 생성기가 낸 시도를 차례로 컴파일해
같은 DB·입력으로 비교한다. 다르면 차이를 피드백으로 주고 다음 시도. 통과한 시도엔 JUnit 특성 테스트·pom 을 붙여 `mvn test`.

| 거래 | 결과 | 시도별 원본과 같음 | 처음 걸린 것(시도 1 피드백) | JUnit | 생성 프로젝트 mvn test |
| --- | --- | --- | --- | --- | --- |
| 계좌 조회 (AC0101) | 통과 | 8/9 → 9/9 | c05 custNo 앞뒤 공백 | 통과 9/9 | 성공, 테스트 9/9 |
| 계좌 이체 (TR0201) | 통과 | 22/38 → 23/38 → 38/38 | c38 메모 101자 — 잔액을 바꾼 뒤 내역 저장이 실패한다: 원본은 전부 되돌린다 외 15건 | 통과 38/38 | 성공, 테스트 38/38 |
| 계좌 개설 (BNKACC0102) | 통과 | 3/20 → 3/20 → 20/20 | c10 acctNm 빈 문자열 외 16건 | 통과 20/20 | 성공, 테스트 20/20 |

시도별 차이·피드백 전문은 `02-generate/<거래>/report.md`, 원본 결과는 `golden.json`, 생성기에 준 브리프는 `brief.md`.

## ④ assemble · 1초

- 모은 거래: AC0101, TR0201, BNKACC0102 → `04-assemble/app` (Spring Boot 3.4.5)
- 공통 포트: 없음 · 거래별 실행 클래스·단일 거래 호환 입구는 빼고 프로젝트 하나로
- 파일 47개, 상태 파일 `sysmri/project.properties`
- 운영 커넥션 풀(D-065): 원본 `spring/context-common.xml 빈 dataSource (org.apache.commons.dbcp.BasicDataSource)` 의 maxActive → maximum-pool-size=20, validationQuery → connection-test-query=SELECT 1 FROM DUAL · 검토 0건 (`application-prod.properties`)

## ⑤ adapt + 모은 프로젝트 mvn test · 11초

| 포트 | 결과 | 원본 구현 → 새 어댑터 | 시도별 같은 케이스 | 어댑터 JUnit |
| --- | --- | --- | --- | --- |
| RealNameVerifier | 통과 | KftcRealNameVerifier → `com.bank.modern.adapter.KftcRealNameVerifier` | 7/9 → 9/9 | 9 성공 / 0 실패 |
| NoticeSender | 통과 | SmsNoticeSender → `com.bank.modern.adapter.SmsNoticeSender` | 11/11 | 11 성공 / 0 실패 |

모은 프로젝트 `mvn test`: **성공** — 테스트 87개, 실패 0 · 오류 0 · 건너뜀 0 (`05-adapt/mvn-test.log`)

## ⑥ channel-upgrade · 53초

남는 채널(`bank-channel`, Spring 4.3·JSP)을 OpenRewrite 로 기계 변환한 뒤 `sysmri channel-upgrade` 로 Boot 3 war 를 만들고,
분석 그래프에서 뽑은 요청(`sysmri channel-requests`)을 전(Tomcat 9)·후(Boot 3)에 같은 흉내 백엔드로 보내 견줬다.

| 요청 | 판정 |
| --- | --- |
| `account-balance` | 같음 (200) |
| `account-list` | 같음 (200) |
| `transfer-histForm` | 같음 (200) |
| `transfer-histList.json` | 같음 (404) |
| `xsvc-account-open` | 같음 (200) |
| `screens-TR-TR0201.xml` | 같음 (200) |
| `xscreens-ACC-ACC0102.xml` | 같음 (200) |
| `js-jquery-1.8.3.min.js` | 같음 (404) |
| `js-bank-common.js` | 같음 (200) |
| `xscreens-lib-xcommon.js` | 같음 (200) |
| `not-found` | 같음 (404) |

같음 11 · 다름 0 — 차이 전문은 `06-channel/compare/`
WEB-INF 화면(뷰로만 닿음)은 그리는 요청이 덮었다: `/WEB-INF/jsp/account/accountList.jsp` ← account-list · `/WEB-INF/jsp/account/balance.jsp` ← account-balance · `/WEB-INF/jsp/transfer/transferHistList.jsp` ← transfer-histForm

