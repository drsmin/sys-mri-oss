# 아키텍처

SYS-MRI 는 소스 코드를 **언어 독립 코드 그래프**로 바꾸고, 그 그래프를 사람(시각화)과
LLM·에이전트(MCP)에게 같은 모델로 내보낸다. 첫 언어는 Java(JSP·MyBatis/iBATIS XML 포함)이고,
다른 언어는 플러그인으로 더한다. 구조를 바꾸면 이 문서와 ADR(`docs/decisions/`)을 같이 고친다.

## 모듈과 의존 방향

```
            ┌──────────── core ─────────────┐
            │ 그래프 스키마 · SPI · 영향도    │
            └───────▲───────────────▲───────┘
                    │               │
   언어 플러그인     │               │  소비자
   lang-java ───────┘               ├── mcp   (LLM·에이전트용 MCP 서버)
   lang-python ─────┘ (D-107)        ├── web   (사람용 시각화 API·UI)
   lang-js ─────────┘ (D-111)        │
   lang-php ────────┘ (D-142)        │
                                    └── agent (7주차, 현대화 에이전트) ← llm-anthropic · llm-openrouter (LLM 어댑터)
   app = 조립: ServiceLoader 로 lang-* 를 찾아 소비자에 연결
```

| 모듈 | 하는 일 | 알아도 되는 것 |
| --- | --- | --- |
| `core` | 노드·엣지 스키마, `LanguageAnalyzer` SPI, 영향도 질의 | JDK 만 |
| `lang-java` | Java·JSP·매퍼 XML → core 그래프 | core, JavaParser, JSqlParser |
| `lang-python` | `.py`(손으로 쓴 토크나이저)·의존성 파일 → core 그래프: Flask/FastAPI/Django 진입점·raw SQL·PyPI 좌표 (D-107) | core, JSqlParser |
| `lang-php` | `.php`(손으로 쓴 토크나이저)·composer.json/lock → core 그래프: Laravel·Symfony·Slim·관례·스크립트 진입점·콘솔 명령·SQL(PDO·mysqli)·Eloquent·Doctrine·Packagist 좌표 (D-142) | core, JSqlParser |
| `lang-js` | `.js·.ts·.jsx·.tsx`(손으로 쓴 렉서)·package.json·잠금 파일 → core 그래프: Next.js·React Router 화면·API 라우트·서버 액션·HTTP 호출·SQL·Prisma·npm 좌표 (D-111) | core, JSqlParser |
| `store-sqlite` | `GraphStore` SPI 구현: 스냅샷 저장·읽기, FTS5 trigram 검색 (D-010·D-015) | core, sqlite-jdbc |
| `store-jdbc` | 서버 모드 PostgreSQL·Oracle (D-011, 13주 이후) | core, JDBC 드라이버 |
| `mcp` | 그래프 질의를 MCP 도구로 노출 | core (store-* 는 모름, URL 로 고른다) |
| `web` | 시각화 API(Spring Boot)·UI(React, `web/frontend` → jar `static/`) | core |
| `agent` | 현대화 에이전트(D-026): 거래 선정·분석 묶음·원본/새 코드 차등 검증·수정 루프. 원본·새 코드는 실행 때 받은 클래스패스로 별도 클래스로더 | core (+ JDK 컴파일러) |
| `llm-anthropic` | 현대화 에이전트 LLM 생성기 어댑터(D-027): agent `ChatModelProvider` 구현, Anthropic Java SDK. 폐쇄망 배포는 뺀다 | agent, anthropic-java |
| `llm-openrouter` | LLM 생성기 어댑터(D-092): OpenRouter·OpenAI 호환 chat completions(SSE), JDK HttpClient. 주소를 바꾸면 사내 게이트웨이 | agent |
| `app` | 조립·CLI 진입점 | 전부 (lang-* 는 runtime 만) |
| `archtest` | 아래 규칙을 ArchUnit 으로 검사 | 전부 (테스트 전용) |

**규칙(archtest 가 막는다):** ① core 는 JDK 밖을 모른다 ② mcp·web·agent 는 `lang.*`·`store.*` 를 직접
모른다 ③ 언어 플러그인끼리, 저장소 구현끼리 서로 모르고 store 는 lang 을 모른다 ④ 패키지 순환 없음.
⑤ core·소비자·agent 는 `llm.*`(LLM 어댑터)를 모르고 `ChatModelProvider` 로만 고른다(D-027).
이 규칙들이 지켜지면 새 언어를 붙여도 MCP·시각화 코드는 한 줄도 바뀌지 않는다.

## 그래프 스키마 (D-004)

- **노드** `CodeNode(id, kind, language, name, location, attributes)`
  - `kind`: CONTAINER · TYPE · FUNCTION · ENTRYPOINT · QUERY · TABLE
  - `id` 는 실행마다 같다: `<언어>:<정규 이름>` (예 `java:com.bank.AccountService#transfer`)
  - `location` 은 반드시 채운다 — LLM 이 그래프에서 원문으로 되돌아가는 길이다
- **엣지** `CodeEdge(from, to, kind, origin, attributes)`: CONTAINS · CALLS · DEPENDS_ON · ROUTES_TO · EXECUTES · READS · WRITES
  - `(from, kind, to)` 가 그래프 안에서 유일, `origin` = STATIC·RUNTIME (D-015)
- **저장소** `GraphStore`(core SPI) ← `GraphStores.open(--store URL)` ← ServiceLoader `GraphStoreProvider`.
  키는 `SnapshotRef(systemId, snapshotId)`. SQLite 표: `snapshots`·`nodes`·`node_attributes`·`edges`·`edge_attributes`
  + FTS `search_text`(스크립트 `store-sqlite/…/schema/V1__init.sql`). 새 구현은 `GraphStoreContract` 를 상속해 통과
- 언어별 개념은 새 kind 대신 `attributes` 로 붙인다. kind 를 늘리려면 ADR.
- **분석 흐름(D-016)** `ProjectAnalyzer.analyze(root)` → 플러그인별 `Pipeline.parse`(파일 하나, 가상 스레드 병렬)
  → `Pipeline.link`(전체, 파일 간 참조 풀이) → 병합(끝점 없는 엣지는 버리고 개수만). Java id 는 `file:<경로>`·
  `java:<FQCN>`·`java:<FQCN>#<메서드>`(오버로드면 `(<단순 타입>,…)`). lang-java 는 JSP·XML·SQL 도 읽어 화면·SQL·테이블과
  ROUTES_TO·EXECUTES·READS·WRITES 를 `WebLinker` 로 잇는다(D-017: URL 은 같은 모듈, 코드값은 표 키 일치). 인터페이스 호출은
  `Dispatcher` 가 부른 메서드 → 구현 CALLS 에 `java.dispatch`·`confidence`(high·medium·low)를, MCI 전문 레이아웃은
  `file:` CONTAINER 로의 DEPENDS_ON(`change.together`)을 더한다(D-018)
- **질의(D-019)** `core.query.GraphQuery`(impactOf·impactOfColumn·traceFrom·pathsBetween)·`ChangeImpactQuery`. 흐름 엣지만,
  신뢰도(`confidence`, 없으면 high)는 단계별로 넓혀 근거 경로(`Hop` 위치·거래코드)와 `candidate` 를 준다. SQL 엣지 속성
  `crud`·`sql.columns` 를 읽는다. CLI 는 app `SysmriCli`(`./gradlew :app:installDist`)
- **리포트(D-024)** `core.report`: `ChangeRequests`(변경요청)·`GitDiff`(줄 → 노드)·`ImpactReports`(패턴·MCI·테스트 대상) 가
  `ChangeImpactQuery` 위에 얹히고, `ReportSheets` → `SheetWriters`(md·html·xlsx·csv). `core.query.CrudMatrix`. MCP·웹은 `snapshot.SnapshotReports`
- **난이도(D-025)** `core.difficulty.DifficultyScorer` 가 분류·스택·그래프로 거래 점수(항목 `min(개수×단위, 상한)`)와 모듈 가중 평균을
  내고, 가중치는 core 자원 `default.weights` 위에 `--weights`. 모양 `DifficultyMaps`, MCP·웹은 `SnapshotReports.difficulty`
- **현대화 에이전트(D-026)** `agent.ModernizationAgent`: 난이도 순서로 거래 선정 → `SliceBuilder`(흐름·SQL 원문·모듈·스키마) →
  `LegacyHarness`(원본 컴파일 + `LegacyTxProbe`) 로 골든 → `Brief` → `CodeGenerator` → `TargetAttempts`(컴파일 + `TargetTxProbe`, 차등 비교).
  생성기는 `DirectoryGenerator`(폴더·녹화) 또는 `LlmGenerator`(`ChatModel` SPI, D-027 — 실행 방법 `docs/verification/llm-generator.md`)
  경계는 `Boundary`(거래코드·MCI HTTP·MCI TCP, 엣지 속성으로 구분), TCP 는 `Telegram` 이 레이아웃 노드로 입력을 조립·수신한다(D-029).
  응답은 `MciReply`(TCP 응답 레이아웃 필드, HTTP 는 `ChannelLoader` 채널 모듈 빌드로 역직렬화, D-030·031)
- **패턴(D-021)** `core.pattern.PatternClassifier` 가 진입점 경로를 역할 단계로 바꿔 규칙 파일(`PatternRules`, 기본 묶음은
  언어 플러그인의 `META-INF/sysmri/patterns.rules`)의 패턴에 정렬한다. 검토 결정은 `RulesWriter` 로 규칙 파일에 덧붙인다
- **기술 스택(D-022)** 언어 플러그인이 근거마다 `CONTAINER` 스택 노드(`stack.*`)를 내고(lang-java: 빌드 파일·jar·설정·SQL 방언,
  판정 목록 `META-INF/sysmri/stack-catalog.tsv`), `core.stack.TechStack` 이 묶어 `EolTable`(`stack-eol.tsv`)로 EOL 을 물을 때 판정한다.
  CVE 는 `core.vuln`(OSV → `VulnBundle` 텍스트 번들, D-066)을 `EolTable.withVulns` 로 붙여 근거의 `stack.coord` 와 맞추고 `stack.VulnQuery` 로 찾는다.
  jar 는 `stack.sha1` 을 `JarHashes` 대응표로 좌표·버전으로 바꾸고(D-069), `VulnExceptions` 예외 목록이 맞은 공지를 가린다(D-070)
- **에이전트(D-108)** 언어 플러그인이 에이전트를 속성으로 싣는다: ENTRYPOINT `agent:`(`entry.type=agent`·`agent.kind|nodes|edges|tools|
  limit|trim|hitl|messages|checkpointer`, ROUTES_TO `agent.node|router|tool`), CONTAINER `llm:`(`llm.*`)·`prompt:`(`prompt.*`), 함수 `agent.tool*`·
  `agent.loop.llm|invoke`·`agent.parse`, 파일 `secret.found`. `core.agent.AgentTuning` 이 규칙(기준 `agent.*`)으로 소견을 낸다. 실행 트레이스(D-109)는 그래프 밖 입력 — `AgentTraces` 가 노드 이름·모델 이름으로 겹친다. 비용(D-114)은 겹친 실행 × 단가표 `agent-prices.txt`(기준 `agent.price.*` 우선) — `AgentCost`
  평가 회귀(D-116): 같은 트레이스 파일에서 `AgentEvalIo` 가 루트 입력·답을 따로 읽어 `AgentEvalSet`(sysmri-eval/1)·`AgentEval`(견주기, LLM 판정은 `AgentEval.Judge` 를 app 이 꽂음)
  프레임워크(D-117): CrewAI·OpenAI SDK·AutoGen·LlamaIndex(`PyKits`·`PyAgentKits`·`PyAgentTeams`)·LangChain.js(`JsAgentScan`·`JsAgents`)도 같은 속성, `agent.looping`·`agent.howto.*`
  보안(D-115): 도구 함수 `agent.tool.exec|effect|input`·함수 `agent.untrusted`·에이전트 `agent.guard|mcp|mcp.all`·CONTAINER `mcp:`(`mcp.*`) → `AgentGuardChecks`
  RAG(D-118): CONTAINER `rag:`(`rag.kind`=splitter·embedding·store·retriever·reranker, `rag.owner`·`rag.*` 값) → `AgentRag`·`AgentRagChecks`, 트레이스 검색 런 문서 수 `Span.docs`
- **채점** core testFixtures `bench.Scorecard` 가 그래프를 `benchmark/expected/` 와 비교. 범위(`ScoreScope`) 밖
  종류는 미구현 행, 경로(AC-2)·영향(AC-3)·변경 영향(AC-14)·패턴(AC-12)·기술 스택(AC-13)은 위 질의로 매긴다. 게이트는 `JavaBenchmarkScoreTest`, 보고서는 `bash scripts/score-benchmark.sh`

## 흐름 예 (1~6주차 목표)

`list.jsp`(ENTRYPOINT) —ROUTES_TO→ `AccountController#list` —CALLS→ `AccountService#find`
—CALLS→ `AccountDao#select` —EXECUTES→ `AccountMapper.selectList`(QUERY) —READS→ `TB_ACCOUNT`(TABLE).
`impactOf("TB_ACCOUNT")` 는 이 길을 거꾸로 따라 화면까지 돌려준다.

## LLM 친화 출력 (D-005)

MCP 도구는 그래프를 통째로 주지 않고 **질문 단위로 잘라** 준다: 노드 찾기, 이웃 n단계,
영향도, 경로, 원문 조각(`location`). 응답은 작은 JSON + 원문 위치라서 LLM 이 필요할 때만
파일을 연다. 같은 질의를 web 이 화면으로 그린다 — 두 소비자는 core `snapshot`(스냅샷 문맥·결과 모양·원문 창)을
함께 써서 답이 같다(FR-45, D-023).
구현된 질의(core): `impactOf`·`impactOfColumn`·`traceFrom`·`pathsBetween`·`ChangeImpactQuery.run` — 결과마다 `confidence`·`candidate`·홉 `location`.
