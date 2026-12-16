# SYS-MRI

코드를 **언어 독립 그래프**로 바꿔, 사람은 브라우저·PDF 결과서로 보고 LLM·에이전트는 MCP 로 질의하는 레거시 시스템 분석 도구.
화면(JSP·React) → Controller → Service → DAO → SQL(MyBatis/iBATIS XML) → 테이블까지 흐름과 영향도를 근거 위치(파일:줄)와 함께 추적한다.
폐쇄망(인터넷 없는 PC·서버)에서 그대로 돌도록 만들었다.

> **English summary.** SYS-MRI turns source code into a language-neutral graph (screen → controller → service → DAO → SQL → table)
> so people can explore it in a browser or a PDF "system MRI" report, and LLM agents can query it over MCP.
> It targets legacy enterprise systems (Java/Spring, JSP, MyBatis) and runs fully offline. Docs are mostly in Korean for now.
> The web UI switches between Korean and English, and `sysmri mri-report --lang en` writes the report in English
> (e.g. `sysmri mri-report --src ./my-app --out report.html --lang en`). Add `--lang en` (or set `SYSMRI_LANG=en`) to any
> command for English usage, errors and table files — start with `sysmri help --lang en`.

## 할 수 있는 것

| 분야 | 내용 |
| --- | --- |
| 구조·흐름 | 거래(화면·URL·API) 흐름, 테이블·컬럼 영향도, CRUD 매트릭스, 거래 패턴 분류와 사람 검토 |
| 결과서 | 시스템 분석 결과서 PDF·HTML·xlsx (종합 소견·기술 스택·난이도·현대화 단계), 회차 비교·추이 |
| 점검 | 라이브러리 CVE(오프라인 OSV 번들), 코드 보안(SAST), 개인정보 흐름·마스킹, SQL 튜닝, 배치·스케줄, 인프라·설정, 코드 품질·테스트, 담당자·지식 분포, 시스템 규모 |
| LLM 에이전트 앱 | LangChain·LangGraph·CrewAI·OpenAI Agents SDK·AutoGen·LlamaIndex 구조, 비용·가드레일·RAG 점검 |
| 쓰는 길 | CLI · 웹 화면(`serve`/`server`) · MCP 서버(stdio·HTTP) · 명령어 없이 쓰는 실행 화면(`sysmri ui`) |
| 현대화 실험 | AS-IS 기록 → TO-BE 검증 시험 생성, 거래 단위 현대화 에이전트(실험 기능) |

지원 언어: **Java**(JSP·Spring·MyBatis/iBATIS·WAS 설정) · **JavaScript/TypeScript**(React·Next.js·Express·Nest) · **Python** · **PHP**(Laravel·Symfony).

## 빠른 시작 (5분)

빌드 없이 쓰려면 [Releases](https://github.com/drsmin/sys-mri-oss/releases) 의 반입본(JRE 포함 윈도우 zip·리눅스 tar.gz)을 풀어 실행한다.
판마다 바뀐 점은 [CHANGELOG.md](CHANGELOG.md), 판 번호 규칙은 [docs/releasing.md](docs/releasing.md).

```bash
java -version                        # 21 이상
./gradlew :app:installDist           # → app/build/install/sysmri/bin/sysmri
SYSMRI=$PWD/app/build/install/sysmri/bin/sysmri

$SYSMRI analyze benchmark --out demo.sysmri.db --system demo     # 들어 있는 가상 은행 앱으로 시험
$SYSMRI serve --web --db $PWD/demo.sysmri.db --system demo --root $PWD/benchmark
# → http://127.0.0.1:7300/
$SYSMRI mri-report --db demo.sysmri.db --system demo --out demo.html   # PDF 는 한글 글꼴: --font NanumGothic.ttf … --out demo.pdf
```

인터넷이 없는 PC 용 반입본(JRE·CVE 데이터·글꼴 포함)은 `bash scripts/offline-bundle.sh` 로 만든다([D-133](docs/decisions/D-133.md)).

> `benchmark/` 의 가상 은행 앱과 시험 코드에는 분석기를 시험하려고 **일부러 넣은 취약 코드와 가짜 비밀값**이 있다.
> 실제 은행·회사 코드와 무관하며, 운영에 쓰지 않는다.

## 개발

```bash
bash scripts/check.sh         # 포맷·정적 분석·테스트·아키텍처 규칙 (완료 기준)
bash scripts/install-hooks.sh # 문서 예산 pre-commit (클론마다 1회)
```

기여 방법은 [CONTRIBUTING.md](CONTRIBUTING.md), 보안 문제 신고는 [SECURITY.md](SECURITY.md).
구조는 [`docs/architecture.md`](docs/architecture.md), 설계 결정 기록은 [`docs/decisions.md`](docs/decisions.md).

## 현대화 에이전트 전 과정 데모

```bash
./gradlew :agent:harnessClasspath :app:installDist
bash docs/verification/agent-demo/run.sh build/agent-demo   # 분석→생성(녹화)→검증→assemble→adapt→channel-upgrade → SUMMARY.md
```

흐름 설명과 실행 결과 사본은 [`docs/verification/agent-demo.md`](docs/verification/agent-demo.md).

## Claude Code 에 MCP 로 붙이기

```bash
./gradlew :app:installDist                       # → app/build/install/sysmri/bin/sysmri
SYSMRI=$PWD/app/build/install/sysmri/bin/sysmri
$SYSMRI analyze <소스 루트> --out bank.sysmri.db --system bank   # 스냅샷 한 번 만들기(선택)

# 스냅샷으로(빠름). --root 가 있어야 get_source 로 원문을 본다
claude mcp add sysmri -- $SYSMRI mcp --db $PWD/bank.sysmri.db --system bank --root <소스 루트>
# 또는 띄울 때마다 분석(작은 저장소)
claude mcp add sysmri -- $SYSMRI mcp --src <소스 루트>
```

Claude Code 에서 `/mcp` 로 연결을 확인하고 "TB_ACCOUNT.BALANCE 를 바꾸면 영향받는 화면은?"처럼 묻는다.
도구: `find_nodes`·`search`·`get_node`·`neighbors`·`impact_of`·`trace_flow`·`find_paths`·`change_impact`·`get_source`·
`analysis_status`·`list_patterns`·`get_transaction`·`list_review_queue`·`tech_stack`·`crud_matrix`. 응답은 근거 위치(파일:줄)·신뢰도(`candidate` = 확인 필요 후보)를 달고, 약 4,000 토큰을 넘으면 잘라
`truncated` 로 알린다(`--max-chars` 로 조절). 자세한 결정은 [D-020](docs/decisions/D-020.md).

## 변경 영향도 리포트 · CRUD 매트릭스 (변경 심의)

```bash
# 변경요청 목록(한 줄에 하나): column:TB.COL · table:TB · Class#method · url:/a.do · tx:AC0101 · file:<경로>
$SYSMRI impact-report column:TB_ACCOUNT.BALANCE tx:TR0201 --db $PWD/bank.sysmri.db --system bank
$SYSMRI impact-report --changes 변경목록.txt --db … --format xlsx --out 심의.xlsx    # md · html · json 도
# 두 커밋의 git diff (그래프는 head 시점 분석이어야 줄이 맞는다)
$SYSMRI impact-report --base main --head feature/x --src <저장소 안 소스 루트> --format html --out 심의.html
$SYSMRI crud-matrix --db … --format xlsx --out crud.xlsx                           # 화면·거래 × 테이블 + 컬럼
```

테스트 대상은 위험도 순(화면 수·데이터 변경·비정형 거래·MCI, 점수 구성 공개). 결정은 [D-024](docs/decisions/D-024.md).

## 시스템 분석(MRI) 결과서 (PDF)

```bash
# 표지·목차·종합 소견(지표·주요 소견·현대화 단계)·기술 스택·구조·거래 흐름·패턴·CRUD·난이도·부록
$SYSMRI mri-report --db bank.sysmri.db --system bank --org "OO은행 IT본부" --out 결과서.pdf \
  --font C:/Windows/Fonts/malgun.ttf,C:/Windows/Fonts/malgunbd.ttf   # 없으면 SYSMRI_FONT·기본 위치
$SYSMRI mri-report --db … --out 결과서.html    # 브라우저 인쇄용 · .xlsx·.md 는 자르지 않은 전체 표
$SYSMRI mri-report --db … --out report.pdf --lang en   # 영어 결과서(D-148)
```

큰 시스템(거래 30건 초과)은 기본으로 간추린다(D-100): 종합 소견에 업무 묶음 집계·어려운/빠른 거래 상위 10, 기술 스택은 손볼 것과 라이브러리별 CVE,
거래별 목록·CRUD 매트릭스는 xlsx·md 에만. `--detail summary`(임원 보고용 몇 쪽)·`standard`·`full`(전부)로 바꾼다.

묶음 이름은 폴더 이름(set·clss)이다. 업무명으로 보려면 대응표를 준다(D-101) — 추정 없이 표 그대로 바꾸고, 표에 없는 묶음은 폴더 이름.
`$SYSMRI group-names-draft --src <원문> --out 업무명.groups` 가 근거 주석이 달린 초안(`status = 초안`)을 만들고, 사람이 고친 뒤
`mri-report … --group-names 업무명.groups`(serve·server·mcp 도). 은행 표준단어사전은 `--dict 표준단어.csv` 로 초안에 겹친다.

웹 요약 화면에도 "결과서 PDF" 버튼이 있다(`serve --web --font …`). 결정은 [D-063](docs/decisions/D-063.md).

## 브라우저로 보기 (시각화)

```bash
$SYSMRI serve --web --db $PWD/bank.sysmri.db --system bank --root <소스 루트>   # 또는 --src <소스 루트>
# → http://127.0.0.1:7300/  (Node·인터넷 불필요, 화면은 jar 안에 있다. --port · --host 로 바꾼다)
```

화면: 시스템 요약(규모·기술 스택 EOL·거래 패턴 분포) · 업무 흐름 맵(화면 → 메서드 → SQL → 테이블, 홉마다 근거) ·
영향도(테이블·컬럼 → 영향 화면·메서드, 신뢰도·후보 표시, CSV) · 변경 영향 리포트 · CRUD 매트릭스(컬럼 드릴다운) · 패턴 검토 대기열(기대 대 관측 단계) · 검색 · 원문 보기.
API(`/api/*`)는 MCP 도구와 같은 core 질의·같은 결과 모양이다 — [D-023](docs/decisions/D-023.md).

웹과 MCP 를 한 프로세스·한 포트로 띄우려면(사내 공유 서버, [D-089](docs/decisions/D-089.md)):

```bash
SYSMRI_MCP_TOKEN=… $SYSMRI server --db $PWD/bank.sysmri.db --system bank --root <소스 루트> --host 0.0.0.0
# → 웹 http://<host>:7300/ · MCP http://<host>:7300/mcp (Bearer 토큰, 루프백 밖은 필수 · --cache 4 = 비교용 스냅샷 LRU)
```

여러 시스템을 한 서버에서 골라 열려면 시스템 목록 파일을 준다([D-091](docs/decisions/D-091.md)) — 웹은 상단 고르개·`?system=`, MCP 는 도구 인자 `system`·`list_systems`:

```bash
cat > systems.txt <<'TXT'
# format = sysmri-systems/1
deposit  deposit.sysmri.db  root=/src/deposit  name=수신계
loan     loan.sysmri.db     root=/src/loan     name=여신계
TXT
$SYSMRI server --systems systems.txt --users users.txt   # 계정 파일 넷째 칸 = 볼 시스템(users add --systems loan)
```

## 거래 패턴 분류와 검토

```bash
$SYSMRI patterns     --db bank.sysmri.db --system bank          # 패턴별 거래 수·일치율·비정형 비율
$SYSMRI review-queue --db bank.sysmri.db --system bank          # 미분류·필수 단계 누락·저일치 거래
$SYSMRI transaction balance.jsp --db bank.sysmri.db --system bank   # 단계·어긋남·판정 근거
# 사람 검토 — 결정은 규칙 파일에 누가·언제·왜와 함께 쌓이고, 다시 분석하지 않아도 다음 분류부터 반영된다
$SYSMRI review approve balance.jsp --rules-out bank.rules --why "단순 조회라 서비스 생략 허용" --db … --system bank
$SYSMRI review except branchList.jsp --rules-out bank.rules --why "의도된 직접 조회" --db … --system bank
$SYSMRI review register P07 --stages "SCREEN_JSP > {TX} > SERVICE > DAO > QUERY > TABLE" --rules-out bank.rules --why … --db …
```

규칙은 lang-java 기본 묶음(`lang-java/src/main/resources/META-INF/sysmri/patterns.rules`) 위에 `--rules 공통.rules,시스템.rules`
를 겹친다. MCP 서버에도 같은 `--rules` 를 준다. 형식·판정 규칙은 [D-021](docs/decisions/D-021.md).

## 기술 스택

```bash
$SYSMRI stack --db bank.sysmri.db --system bank                  # 언어·프레임워크·DBMS·MCI·화면·라이브러리 + 근거 파일:줄 + EOL·취약
$SYSMRI stack --db … --category DBMS --json                       # 분류 하나, MCP tech_stack 과 같은 JSON
$SYSMRI stack --db … --eol 은행-eol.tsv                           # 은행 EOL 목록을 기본 목록 앞에 겹친다
```

판정 목록은 `lang-java/src/main/resources/META-INF/sysmri/stack-catalog.tsv`(라이브러리·설정 키·화면 제품), EOL 목록은 같은 폴더
`stack-eol.tsv`(오프라인, 기준일 표시). 형식은 [D-022](docs/decisions/D-022.md).

## 모듈

| 모듈 | 역할 |
| --- | --- |
| `core` | 그래프 스키마 · 언어 플러그인 SPI · 저장소 SPI · 영향도 질의 · 점검 규칙 |
| `lang-java` · `lang-js` · `lang-python` · `lang-php` | 언어 분석 플러그인 |
| `store-sqlite` | 스냅샷 저장소(SQLite 파일 하나 + FTS5 전문검색) |
| `mcp` | LLM 용 MCP 서버(stdio·Streamable HTTP, 의존 없음) |
| `web` | 시각화: Spring Boot REST + React 화면(jar 내장) |
| `report-pdf` | 결과서 PDF 렌더러 |
| `agent` · `llm-anthropic` · `llm-openrouter` | 현대화 에이전트(실험)와 LLM 어댑터 |
| `app` | 조립 · CLI |

Claude Code 로 개발한다. 하네스 구성은 [`docs/harness.md`](docs/harness.md).

## 라이선스

[Apache License 2.0](LICENSE). 제3자 구성물과 데이터 출처는 [NOTICE](NOTICE).
