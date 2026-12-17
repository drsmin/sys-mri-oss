# Design Decisions

설계·방향 결정 기록. 각 결정은 무엇을·왜. 되돌리기 어려운 작업도 여기 남긴다.
(Each decision records the *what* and the *why*; irreversible actions belong here too.)

**세션 시작 시에는 아래 인덱스 표만 읽는다.** 본문은 `docs/decisions/<ID>.md` 에 하나씩 있다 —
필요한 ID 의 **그 파일만** 연다. 새 결정은 파일을 만들고(본문 20줄 이내) 표 **맨 위**에 한 줄.
이 기록은 아카이브로 회전하지 않는다 — 근거를 잃으면 다음 세션이 같은 논쟁을 반복한다.
정책: `docs/context-budget.md` §5.

## 인덱스 (최신이 위)

| D | 결정 | 상태 |
| --- | --- | --- |
| D-157 | 큰 빌드 결과물 트리 분석 메모리 상한: jar 흘려 읽기·바이너리 안 싣기·동시 처리 묶기·48MB 넘는 글 파일·빌드 폴더 건너뛰고 알림·SYSMRI_JAVA_OPTS | 채택 |
| D-156 | 거래별 Boot 3 현대화 브리프(modern-brief·MCP modern_brief)·웹 "현대화 브리프" 탭 | 채택 |
| D-155 | 작업 단위 프롬프트 묶음(agent-prompts·MCP agent_prompts): 거래별(경로 소견 전부·AS-IS 회귀 테스트로 동작 고정)·소견별 md, zip, 웹 "프롬프트 묶음" 탭 | 채택 |
| D-154 | AI 도우미 기여는 사람 몫을 깎지 않고 도구별로 따로(contrib.ai.tools) · GitLab 머지 제목 브랜치 이름으로 찾기 | 채택 |
| D-153 | 스쿼시 머지 기여 되살리기: PR·MR 번호·남은 브랜치·같은 내용·여러 번 머지 합산·Co-authored-by, 나눈 몫은 "추정" | 채택 |
| D-152 | 코드 에이전트 지침 파일 AGENTS.md·CLAUDE.md(agent-guide·MCP agent_guide)와 웹 "에이전트 작업" 화면(지침·작업 지시서 카드·프롬프트·판단 쓰기·해소 비교) | 채택 |
| D-151 | 영어 판 마무리: 모든 CLI 글 출력·오류·fix-plan 본문·웹 /api 메모·오류·실행 화면 영어, 원문에 없는 한글을 막는 훑기 시험 | 채택 |
| D-150 | 영어 판 끝손질: 점검 표 확인 수준·범위 메모·요약 줄·글로 찍는 CLI 명령 줄 단위 영어(CliLang.Lines)·괄호 속 개인정보 종류 | 채택 |
| D-149 | 영어 판 마저: 대비·추이·에이전트·기여도 장·근거 틀·지원 종료 메모·패턴 이름·웹/CLI 내보내기 `lang=en`·CLI 사용법·오류(`--lang en`·`SYSMRI_LANG`) | 확정 |
| D-148 | 영어 결과서 `--lang en`·웹 `?lang=en`·실행 화면: 한국어로 만든 뒤 사전(`text/en`, 열쇠=한국어)으로 영어 사본 | 확정 |
| D-147 | 영어 화면 서버 소견 문구: 점검 6종 규칙 제목·근거·조치·법령·확인 수준 설명 영어 판 `rules-en.properties`·`/api` `?lang=`/Accept-Language(MCP·파일은 한국어) | 확정 |
| D-146 | 웹 디자인 다듬기: 메뉴 묶음(구조·점검·현대화·이력)·빈 상태 틀 `EmptyState`·다크 대비 `--on-accent`·글자 5단계·`--mono`·소견 표 바닥 폭·`PathTail` | 확정 |
| D-145 | 판 번호 SemVer `v0.MINOR.PATCH`·`CHANGELOG.md`(판 절 없으면 릴리스 멈춤·절이 Release 본문)·태그는 공개 저장소만·첫 공개판 v0.1.0·`docs/releasing.md` | 확정 |
| D-144 | 외부 정적 분석 합치기: SARIF·SonarQube JSON·CSV → 코드 보안 소견(CWE 대응·겹침 묶기) · SpotBugs+FindSecBugs `--spotbugs` | 확정 |
| D-143 | 태그 릴리스: `v*` 태그 push → 풀버전 반입본·서버 묶음·SHA256SUMS·LICENSES·NOTICE 를 GitHub Release 로(`release.yml`) | 확정 |
| D-142 | PHP 플러그인 `lang-php`: 자체 토크나이저 · Laravel·Symfony·스크립트 진입점 · Eloquent·Doctrine·PDO · Packagist | 확정 |
| D-141 | 결과서 담당자 장은 요약 분량에도(부록 앞, 못 모으면 까닭) · 실행 화면 결과서에 이력 넘김 · 반입본 JRE 따로 묶음·실행기 옆 `sysmri-jre` 찾기·작업 폴더 `..\sysmri-work` | 확정 |
| D-140 | MR 스쿼시 머지로 승인자에게 몰린 작성자 되살리기: refs/merge-requests 트리 맞추기 자동 · `gitlab-authors`→`--commit-authors` · 머지는 "머지한 MR" 로 따로 | 확정 |
| D-139 | 실행 화면 `sysmri ui`: 웹 "새 분석"(#/run)·빈 시스템 시작·단계는 `sysmri` 따로 띄움·루프백만·`start.cmd` 인자 없이 | 확정 |
| D-138 | 사람별 기여 요약(사후 평가 참고): 기간 `--period`·웹 from/to 로 다시 셈(git 안 부름)·남은 줄·주 업무·별칭 그 자리 합치기 · 지식 분포는 그대로 | 확정 |
| D-137 | 서버·mcp 는 `--src` 가 git 작업 트리면 형상 이력 자동 · git 실패는 까닭만(`notes`) · `SYSMRI_GIT`·`safe.directory=*` · `--no-git` | 확정 |
| D-136 | 운영 런타임 Boot 3.4.5→3.5.16 + Tomcat·Jackson·log4j 보안판 고정(CVE 73 해소) · 반입본 `SERVER=0`·윈도우만 망 끊고 시험 · BOM 표에 3.5.16·4.0·4.1 | 확정 |
| D-135 | `--llm openai`: 같은 어댑터를 OpenAI 형식 서버 이름으로 · `OPENAI_BASE_URL`/`OPENAI_API_KEY` | 확정 |
| D-134 | 자체 점검에서 나온 분석기 빈틈: Java 21 문법 재시도·Gradle 버전 카탈로그·SAST 바인드 자리표·시험 속 배치·OTel/InetAddress·상대 URL 시험 연결 | 확정 |
| D-133 | 내부망 반입본 `scripts/offline-bundle.sh`: 풀면 바로 도는 PC 묶음(JRE·CVE 번들·BOM 표·글꼴·샘플·실행기)·망 끊고 실행 검증·서버용 앱/의존 jar 나눔 | 확정 |
| D-132 | 웹 화면 한/영 전환·다크 모드: 한국어 원문이 열쇠인 사전 `tr()`·시험이 빠짐을 막음, 색은 CSS 변수·그래프·히트맵 다시 칠함. 서버 문구 영어 판은 설계만 | 확정 |
| D-131 | 웹 "점검" 묶음 메뉴: SAST·개인정보·SQL 튜닝·배치·인프라·품질 소견을 공통 소견 목록 틀 하나로(거르기·원문·엑셀) | 확정 |
| D-130 | 웹에서 브랜치 골라 분석 `--branch-analysis`: 임시 인덱스로 꺼내 `git-…` 스냅샷·`<시스템>@<스냅샷>` 열기 | 확정 |
| D-129 | 웹 "시스템 규모"·"기여도·담당" 탭: 규모 지표·FP 표·처리 단위 거르기, 기여도는 버스 팩터·위험 소견 먼저·사람 표 이름순(순위 아님) | 확정 |
| D-128 | 시스템 규모 `sysmri size`: 언어·모듈별 줄 수·기능 수·기능점수 간이법 근사·MCP `system_size` | 확정 |
| D-127 | 담당자·지식 분포 `sysmri contrib`: git 커밋·blame → 묶음·거래 주 담당·버스 팩터·떠난 코드 6종(순위 아님)·MCP `code_ownership` | 확정 |
| D-126 | trial-e 점검: 목록·반복문 LangGraph·코드 문자열 프롬프트 오인·직접 만든 LLM 클라이언트·NiceGUI·CLI 인자·vendor | 확정 |
| D-125 | 코드 에이전트용 작업 지시서 `sysmri fix-plan`: 소견 = 작업(안정 ID)·md + JSON·`--prev` 해소 루프·판단 파일 `--decisions`·MCP `fix_plan` | 확정 |
| D-124 | trial-d 점검: URL 만드는 함수 틀 `{#}`·앱 여럿 같은 경로·비밀값 오탐·node --test 시험 파일 | 확정 |
| D-123 | 코드 품질·테스트: `quality:` 사실 · 크기·복잡도·중복·거래별 시험 연결·커버리지 실측 규칙 10종 · 결과서 장·`sysmri quality`·MCP `code_quality` | 확정 |
| D-122 | 인프라·설정: `infra:` 사실 · Dockerfile·compose·K8s·풀·시간 제한 규칙 15종 · 결과서 장·`sysmri infra`·MCP `infra_config` | 확정 |
| D-121 | 배치·스케줄 분석: `sched:` 사실 · 시각표·선후 관계 · 규칙 9종 · 실행 이력 CSV 확정(실측) · 결과서 장·`sysmri batch`·MCP `batch_schedule` | 확정 |
| D-120 | 개인정보 흐름·마스킹: 이름·주석 사전 11종 · 규칙 7종 · SQL 컬럼 → 호출 그래프 → 진입점 · 확정(문장)/추정 · 결과서 장·`sysmri privacy`·MCP `privacy_flow` | 확정 |
| D-119 | 코드 보안 점검(SAST): `sast:` 노드 · 규칙 17종(CWE) · 파일 안 오염 추적 · 확정(문장)/추정 · 결과서 장·`sysmri sast`·MCP `code_security` | 확정 |
| D-118 | 에이전트 RAG 파이프라인 분석: CONTAINER `rag:`(청크·임베딩·저장소·검색·리랭커) · 규칙 rag.* 8종 · 트레이스 검색 단계 문서 수·p95 실측 · 결과서 절·MCP `agent_rag` | 확정 |
| D-117 | 에이전트 분석 넓히기: CrewAI·OpenAI Agents SDK·AutoGen·LlamaIndex·LangChain.js 를 같은 속성으로 | 확정 |
| D-116 | 에이전트 평가 회귀 세트: 트레이스 → `sysmri-eval/1` 케이스, 다시 돌린 실행과 답·도구·실패·비용·지연 견주기 · `agent-eval`·MCP `agent_eval` | 확정 |
| D-115 | 에이전트 보안·가드레일 점검: guard.injection·tool.exec·output.guard·mcp.server + tool.hitl 몸체 근거(effect) · 결과서 점검표·종합 소견 AI 보안 | 확정 |
| D-114 | 에이전트 비용·지연 추정: 트레이스 토큰 × 오프라인 단가표(`agent.price.*` 우선)·실행당 비용·구간 시간/비용 비중·프롬프트 캐시·싼 모델 절감 어림 · MCP `agent_cost` | 확정 |
| D-113 | JS ORM(TypeORM·Mongoose·Drizzle·Sequelize) 모델·조작 → 테이블 CRUD · NestJS 생성자 주입 호출 잇기 · JS05 SERVICE? 단계 | 확정 |
| D-112 | Node 서버 라우트(Express·Koa·Fastify·NestJS) 진입점 · 프런트 소견 3종(번들 비밀값·반복문 API 호출·큰 클라이언트 컴포넌트) · 패턴을 묶음 언어로 거르기(PY03 버그) | 확정 |
| D-111 | JS·TS 플러그인 lang-js(React·Next.js 라우트·API·서버 액션·SQL·Prisma·npm) · core HttpLinks 화면 HTTP → 다른 언어 API · 언어 묶인 패턴 거르기 | 확정 |
| D-110 | 결과서 말투: core 중립 바탕 + 플러그인 report.voice 프로필 · --criteria 우선 | 확정 |
| D-109 | 에이전트 실행 트레이스(LangSmith·OTLP·Jaeger) 겹치기 `--agent-trace` · 소견 확정(실측) · 실측 규칙 `trace.*` 4종 · MCP `agent_trace` | 확정 |
| D-108 | LLM 에이전트(LangChain·LangGraph) 구조 추출 · 튜닝 규칙 16종 · 결과서 장·CLI `agent-tuning`·MCP | 확정 |
| D-107 | Python 플러그인 `lang-python`: 손으로 쓴 토크나이저 · Flask/FastAPI/Django 진입점 · raw SQL · PyPI CVE · core 언어 중립 손질 | 확정 |
| D-106 | 결과서 SQL 튜닝 장을 기본으로(SQL 없는 시스템은 없음) · 끄기는 `--no-sql-tuning` | 확정 |
| D-105 | 화면 주도여도 안 불린 `@RestController` 는 API · 이어 붙인 SQL id · 한 폴더 묶음은 클래스로 | 확정 |
| D-104 | LLM 개선 SQL 제안 `sql-tuning --llm`: 늘 "제안(검증 전)" · H2 시험 DB 로 원래 SQL 과 결과 비교 · 다르면 다시 부르기 | 확정 |
| D-103 | SQL 실측 변환기(AWR·EXPLAIN·성능 뷰 CSV → `--sql-stats`·`sql-stats`) · `--ddl` 조건 컬럼 인덱스 확인 | 확정 |
| D-102 | SQL 튜닝 포인트: 수집한 SQL 에 정적 규칙 21종 · 확정(실측)·확정(문장)·추정 · 실측(`--sql-stats` TSV·슬로우 로그) 선택 · 기준 파일 `sql.*` | 확정 |
| D-101 | 업무 묶음에 업무명: 사람이 쓴 대응표 `--group-names` 를 그대로 · 초안 명령 `group-names-draft` 는 근거 주석 + `status = 초안` · 기준 해시 밖 | 확정 |
| D-100 | 큰 시스템 결과서 간추리기 `--detail`: 업무 묶음 집계·상위 10을 앞에, 거래별 목록은 xlsx·md 에만 · auto = 거래 30건 초과면 standard | 확정 |
| D-099 | 통짜 `spring.jar`(1·2.x)는 품은 모듈 CVE 도 대조 · `.class` 만이면 analyze 경고 | 확정 |
| D-098 | 지금(AS-IS) 코드에 회귀 JUnit: `asis-tests` · 기록이 기대값 · 같은 원본 실행기·비교 규칙(Java 8)을 레거시 `src/test` 에 · JUnit 4/5 · LIKE·범위 자동 입력 | 확정 |
| D-097 | REST API AS-IS 기록 → TO-BE 검증: HTTP 응답 그대로 · 봉투 추정 `asis.error/data` · 본문 전체 / 오류 코드·data 로 줄인 비교 · 시각만 든 값 가림 | 확정 |
| D-096 | AS-IS 기준 TO-BE 검증: `asis-record`·매핑 한 장·`tobe-tests`·`tobe-replay`·`asis-openapi` (LLM 없음) | 확정 |
| D-095 | 화면 없는 REST 백엔드 = HTTP 핸들러 단위 현대화 `ApiAgent` · 원본 Boot 2 + MyBatis 3 를 자동 구성 없이 MockMvc · `@Mapper` EXECUTES | 확정 |
| D-094 | Boot 부모·BOM 관리 버전 표 `sysmri-bom/1` · `bom-bundle`·`--boms` · 버전 없는 의존성 채움·스타터 끌어옴 CVE 대조 · pom 주석·범위·Gradle 버전 없는 좌표 | 확정 |
| D-093 | 화면 없는 REST 백엔드 핸들러 = API 진입점 `api:` · Quartz·태스클릿 = `batch:` · 패턴 P07~P09 · Spring Cloud 판정 | 확정 |
| D-092 | OpenRouter 어댑터 `llm-openrouter`: `--llm openrouter --llm-model <id>` · OpenAI 호환 SSE · 의존성 없음 · `LlmJson` | 확정 |
| D-091 | 여러 시스템 골라 열기: `--systems` · `?system=` · MCP `system`·`list_systems` · 계정별 시스템 | 확정 |
| D-090 | 웹 로그인: 내장 계정 파일(PBKDF2)·HttpOnly 세션·viewer/editor · 신뢰 프록시 SSO 머리 · `sysmri users` | 확정 |
| D-089 | 한 프로세스 서버 `sysmri server`(웹·/api·/mcp 한 포트) · 스냅샷 LRU `--cache` · `McpHttpHandler`·`RawEndpoint` | 확정 |
| D-088 | 웹 스냅샷 비교 화면(= diff_snapshots) · MCP Streamable HTTP `mcp --http` | 확정 |
| D-087 | 취약점 절·부록 등급 문장 `text.*` · impact-report "CRUD 근거" 열 · MCP `diff_snapshots` | 확정 |
| D-086 | 본 장 문장 `text.*`(18키, 기본 = 지금 문장) · change_impact `crudBy`(글자마다 SQL) | 확정 |
| D-085 | 끊긴 곳 `list_unresolved`(5갈래, MCP=웹) · 웹 흐름 화면 테이블 없는 SQL | 확정 |
| D-084 | 잔손질 3: trace_flow `sqlWithoutTables` · change_impact `evidence`(기본 compact) · 문법 경고 결과서·웹 | 확정 |
| D-083 | 지난 분석 대비·분석 추이 장 본문 문장 = 기준 `text.*`(기본 = 지금 문장, 해시 밖) | 확정 |
| D-082 | 소스 문법 > 빌드 대상 Java 경고 = 스택 `warnings`(CLI·MCP), 판정 목록은 그대로 | 확정 |
| D-081 | 잔손질 1: 예외 모듈 `*` · shaded·fat jar 안 jar · JNDI `+` 상수 식 | 확정 |
| D-080 | 모듈 단위 CVE 예외 `[모듈]` · 만료 임박 `vuln.expiring.days` · `--fail-on-expiring` 코드 3 | 유효 |
| D-079 | 거래별 난이도 추이(요지 판 그대로) · 지표 카드 설명·지난 분석 대비·추이 소견도 `--criteria` · 새 키 기본값은 해시에서 뺌 | 유효 |
| D-078 | 예외 목록 웹 쓰기: 파일이 원본·기본 읽기 전용·판 해시 충돌 409·같은 출처만·`.history` 이력 | 유효 |
| D-077 | 여러 회차 추이: 요지 3개 이상(`--trend`)·작성일 순·값은 요지 그대로·규칙 판 바뀐 회차 표시 · 결과서 장·작은 추이 그림·MCP `mri_trend` | 유효 |
| D-076 | 결과서 기준 파일 `--criteria`(소견 문구·중요도·등급·단계) · 파일:줄 거절 · 판·해시를 부록·요지에 | 유효 |
| D-075 | 결과서 요지 파일(이름·지표·소견·규칙 판) · `--prev` 가 받음 · 규칙 판 다르면 밝힘 · MCP `mri_diff` | 유효 |
| D-074 | 지난 분석 대비: 지난 그래프를 이번 규칙으로 재계산·이름 열쇠로 추가·삭제·변경 · 결과서 3장 · `--prev` | 유효 |
| D-073 | 결과서 구조도: core 가 좌표까지 정한 좁은 어휘 SVG(모듈 의존·거래 흐름 지도) · PDF 는 자체 그리개(Batik 없음) · 큰 시스템 접기·선 상한 | 유효 |
| D-072 | 모듈 밖 WAS 설정 `was.config`·`--was-config` · Tomcat 전역 자원 · JEUS cluster-ds | 유효 |
| D-071 | 코드 `lookup("…")` 도 조회 · 원본 안 JEUS·WebLogic 데이터소스 풀 값을 이름 대응으로 찾아 D-065 규칙 · 접속 값 안 읽음 | 유효 |
| D-070 | 은행 예외 목록(공지·대상·만료일·승인자·사유) · 유효하면 "예외 처리됨" 따로 · 만료되면 다시 | 유효 |
| D-069 | pom 없는 jar = SHA-1 을 남기고 반입한 대응표(사내 저장소·Central)로 좌표·버전 교체 · `--jar-hashes` | 유효 |
| D-068 | 번들 두 판 비교 = 같은 그래프를 지난·이번 번들로 맞춰 근거마다 새로 걸림·바뀜·해소(사유) · `--vuln-prev` · `vuln-diff`·범위 `changes`·결과서 표 | 유효 |
| D-067 | 원본 JNDI 데이터소스면 운영 `jndi-name=${SYSMRI_DB_JNDI:이름}` 켬(false 면 접속 값) · Tomcat context.xml 틀 · 못 고르면 검토 | 유효 |
| D-066 | 오프라인 CVE = OSV 덤프 → 텍스트 번들 `sysmri-vuln/1` 반입 · 스택 근거 패키지 좌표·버전을 메모리에서 맞춤 · CLI·MCP·웹·결과서 같은 `VulnQuery`, 데이터 기준일 표시 | 유효 |
| D-065 | 운영 datasource 풀 값은 원본 commons-dbcp 빈에서 뜻이 같은 것만 Hikari 로(자리표시자는 원본 속성 파일로) · 나머지는 기본값 + `# 검토` 주석 · 접속 값은 안 옮김 | 유효 |
| D-064 | 모은 프로젝트의 거래 테스트 지원 파일 다섯은 `<공통>.characterization` 하나로 · 테스트 클래스는 제자리, import 만 · 원문 다른 판은 거래 안에 | 유효 |
| D-063 | 시스템 분석(MRI) 결과서 = core `mri` 모델 → 인쇄용 XHTML, PDF 는 `report-pdf`(PdfRenderer SPI) · 소견·단계는 규칙만 · 글꼴은 `--font` | 유효 |
| D-062 | 생성 때 이미 모은 공통 타입을 브리프로(`modernize --common`) · 생성 코드는 import, 원문은 에이전트가 넣고 모을 때 사용자로 붙인다 | 유효 |
| D-061 | 모은 프로젝트에서 거래마다 똑같이 생성된 DAO·VO 는 `<공통>.common` 하나로(원문 그대로·닫힌 의존·접근 범위·상태 빈 제외) | 유효 |
| D-060 | 전 과정 데모는 녹화 재생 거래 셋·어댑터 둘, ⑥ 은 channel-boot3 재사용, 결과 사본 `sample/` | 유효 |
| D-059 | 이어 붙인 상수 접기·다른 클래스 도우미 뷰·등록된 커스텀 인자 리졸버·리터럴 조각 식 | 유효 |
| D-058 | 변수 뷰 이름·JSP·Thymeleaf 조각·Boot 리졸버 설정·컬렉션 속성·@InitBinder 를 판정 요청에 | 유효 |
| D-057 | 폼 객체 요청 값은 setter 속성으로 `http.params` · 타일즈 정의·Thymeleaf 템플릿도 뷰 화면으로 | 유효 |
| D-056 | 같은 war 로 java -jar·외부 WAS(Tomcat 10.1) · 생성 프로젝트는 `-Pwar` 프로필·`ServletInitializer` 따로 | 유효 |
| D-055 | WEB-INF 화면은 뷰 리졸버로 그리는 요청에(`web.views`) · 게이트웨이 사례는 거래 표에서 `gateway-cases` | 유효 |
| D-054 | 게이트웨이 Boot 3 도 `channel-upgrade` 그대로 · 판정은 차례로 띄운 전후 차등 | 유효 |
| D-053 | 판정 요청 목록을 그래프에서 `channel-requests` · 쌍둥이는 도우미째 | 유효 |
| D-052 | 채널 보정 루프 `--check` · 직접 직렬화 쌍둥이는 원본 메서드째·바이트 확인 · 단일 거래 호환 입구 | 유효 |
| D-051 | 모은 프로젝트에서 거래 빼기 `--drop`·갈아 끼우기 `--replace` — 거래 파일·상태만, 어댑터 붙은 포트는 거절 | 유효 |
| D-050 | 옛 MCI 호환 입구 — HTTP `/mci.do`·TCP 고정길이 전문을 원본 수신부 규칙 그대로, 안 옮긴 인터페이스는 원본으로 넘김 | 유효 |
| D-049 | 채널 업그레이드 손 보정은 `sysmri channel-upgrade` — web.xml·pom·XML 에서 Boot pom·실행 클래스·설정·JSON charset 을 결정적으로 쓴다 | 유효 |
| D-048 | 옛 채널 호환 입구 `/tx.do` — 원본 응답의 직렬화 모양(원본 클래스 쌍둥이·값 타입)을 기록해 그대로, 안 옮긴 거래는 원본으로 넘김 | 유효 |
| D-047 | 남는 채널 Boot 3 업그레이드 = OpenRewrite 기계 변환 + 손 보정 4단위(빌드·진입·응답), 판정은 같은 흉내 백엔드에 붙인 전후 응답 차등 | 유효 |
| D-046 | 에이전트가 쓰는 실행 클래스에 업무 오류 응답 `TxErrors` — 원본 게이트웨이의 errCode·errMsg 를 HTTP 422 로, 코드 없는 예외는 500 그대로 | 유효 |
| D-045 | 모은 프로젝트에 상태 파일 `sysmri/`, 거래 더하기 `assemble --into` 는 거래 파일·공통 포트·상태·README 만 쓴다 | 유효 |
| D-044 | 운영 어댑터는 원본 구현 클래스 하나 단위로 `sysmri adapt` — 같은 인자(거래 기록 + 경계값)로 원본 구현과 견준다 | 유효 |
| D-043 | 여러 거래를 한 프로젝트로 `sysmri assemble` — 거래 패키지·테스트는 그대로, 빌드·실행 클래스·운영 설정·같은 원본 포트만 하나로 | 유효 |
| D-042 | 운영 datasource = prod 프로필 `application-prod.properties`(환경 변수) + pom `oracle` 프로필 | 유효 |
| D-041 | 시스템 공통 에이전트 설정 `agent.properties`(스키마 옆 또는 `--agent-config`): `port.*`·`legacy.*`, 명령행이 앞섬 | 유효 |
| D-040 | OpenRewrite 는 에이전트 루프에 넣지 않는다 — 교살자로 남는 채널·게이트웨이 업그레이드용(bank-core 시험 결과) | 유효 |
| D-039 | 포트 판정 덮어쓰기 `--ext-port 이름=port\|logic` · 생성 폴더 빌드 확인 `--build-check`(실패 시 종료 코드 2) | 유효 |
| D-038 | VO 바인딩 거래의 입력 키 = 바인딩 VO 의 단순 타입 속성 중 거래가 읽는 것(getter·넘긴 VO 의 SQL 변수) | 유효 |
| D-037 | 생성 프로젝트 빌드 파일 — 에이전트가 pom.xml(검증한 Boot 버전·Java 21)·실행 클래스·README 를 쓴다 | 유효 |
| D-036 | 값을 돌려받는 외부 연동 — 원본은 진짜 어댑터 `ret` 기록, 새 코드·JUnit 은 같은 순서로 재생 | 유효 |
| D-035 | 생성 프로젝트에 JUnit 특성 테스트 — 기대값은 원본 골든, 하네스와 같은 정규화 원문, `--junit-cp` 면 실행 | 유효 |
| D-034 | 외부 부작용 비교 — 백엔드가 주입받는 void 포트(알림 등)를 기록용 구현으로 바꿔 호출(`ext`)을 비교, 진짜 어댑터는 부르지 않는다 | 유효 |
| D-033 | 채널 응답 자르기(`substring`)를 응답 레이아웃 DEPENDS_ON 으로(본문 시작 추정·끝까지 읽는 필드), 테이블 문자열 컬럼 속 시각도 가림 | 유효 |
| D-032 | 문자열 속 실행 시각은 형식을 남겨 가림, 여러 필드 MCI 응답은 수신부가 응답 레이아웃으로 조립(Map) | 유효 |
| D-031 | MCI 응답 = 응답 레이아웃(`rspLayout`) 필드 비교, `--channel-cp` 면 채널 모듈 빌드로 실제 역직렬화 | 유효 |
| D-030 | 비정형 DAO 직행은 DAO 동작 그대로·서비스로 계층만, 응답 실행 시각 가림, MCI 응답(TCP·HTTP) 비교 | 유효 |
| D-029 | MCI 경유 거래 = 경계 종류는 엣지 속성(tx·mci http·tcp), TCP 는 레이아웃으로 조립·수신한 값을 원본·새 코드에 준다, 케이스 `@base`·거래별 시드 | 유효 |
| D-028 | 쓰기 거래 검증 = 원본 트랜잭션 선언 그대로 실행 + 거래 전후 테이블 차이, 거래코드 `--tx`, 업무 케이스 tsv | 유효 |
| D-027 | LLM 생성기 = agent `ChatModel` SPI + `LlmGenerator`(대화 이어 피드백·녹화), 어댑터 `llm-anthropic` | 유효 |
| D-026 | 현대화 에이전트 = `agent`, 대상 Java 21·Boot 3, 원본 실행 결과와 차등 비교·수정 루프 3회 | 유효 |
| D-025 | 현대화 난이도 = core `difficulty`, 항목 `min(개수×단위, 상한)` 합의 가중 평균, 가중치 설정 파일·모듈 = 빌드 표지 폴더 | 유효 |
| D-024 | 변경 영향도 리포트 = `ChangeImpactQuery` 위 core `report`(변경요청·git diff·테스트 대상 위험도), 표 하나로 md·html·xlsx, `CrudMatrix` | 유효 |
| D-023 | 웹 = core `snapshot` 을 MCP 와 공유하는 GET REST + jar 내장 React·Cytoscape 화면 | 유효 |
| D-022 | 기술 스택 = 근거마다 `CONTAINER` 스택 노드(판정 목록 tsv), core `stack` 이 묶고 EOL 은 물을 때 판정 | 유효 |
| D-021 | 패턴 분류 = core `pattern` + 줄 단위 `*.rules`(기본 묶음은 언어 플러그인), LCS 일치율, 검토는 CLI | 유효 |
| D-020 | MCP = SDK 없는 stdio JSON-RPC, 도구는 core 질의만 감싸고 결과 모양은 core `ResultMaps` | 유효 |
| D-019 | 질의 = core `GraphQuery`·`ChangeImpactQuery`, 신뢰도 단계별 탐색·낮음은 후보 표시, SQL 엣지에 crud·컬럼 | 유효 |
| D-018 | 다형성: 부른 메서드 → 구현 CALLS + 신뢰도(주입·단일·후보), 고정길이 전문은 레이아웃 파일 DEPENDS_ON | 유효 |
| D-017 | Java 웹앱 연결: lang-java 가 JSP·XML·SQL 도 읽고, URL 은 같은 모듈·코드값은 표 키 일치로 잇는다 | 유효 |
| D-016 | 플러그인 SPI = parse(파일 단위·병렬) → link(전체), Java CALLS 는 정적 타입 이름 풀이 | 유효 |
| D-015 | 저장소 계약: 엣지 키(from·kind·to)·trigram 검색 규칙·user_version 스키마·메모리 기준 구현 | 유효 |
| D-014 | 웹 UI = Spring Boot 3 API + React/TS/Vite + Cytoscape.js, jar 내장 | 유효 |
| D-013 | v1 에 변경 영향도 리포트·현대화 난이도 점수, 4개 기능은 백로그 | 유효 |
| D-012 | 제품 중심 = 거래 패턴 분류 + 사람 검토로 정식 패턴 등록 | 유효 |
| D-011 | 저장소는 설정으로 선택: 경량 SQLite ↔ PostgreSQL·Oracle | 유효 |
| D-010 | 스냅샷·검색 = SQLite 단일 파일 + FTS5, 탐색은 메모리 그래프 | 유효 |
| D-009 | 채널→백엔드는 거래코드·MCI ID 를 풀어 ROUTES_TO 로 바로 잇는다 | 유효 |
| D-008 | 배포물은 JRE 21 포함(jlink), 실행 PC 의 JDK 무관 | 유효 |
| D-007 | v1 그래프 저장소 = 메모리 + 파일 스냅샷(DB 없음) | 일부 대체(→D-010) |
| D-006 | Claude Code 하네스 구성 — 훅·서브에이전트·스킬·권한 커밋 | 유효 |
| D-005 | 그래프를 MCP 서버로 노출, 시각화와 같은 질의 | 유효 |
| D-004 | 언어 독립 core + 언어 플러그인(SPI) | 유효 |
| D-003 | 검증 루프는 `./gradlew check` 하나 | 유효 |
| D-002 | 컨텍스트 예산 안전장치 — 브리핑 스크립트 + 캡 + 회전 | 유효 |
| D-001 | 문서 기반 작업 규율 채택 | 유효 |

> 번호는 재사용하지 않는다. 뒤집힌 결정은 지우지 않고 상태를 `폐기(→D-0NN)` 로 바꾼다.
