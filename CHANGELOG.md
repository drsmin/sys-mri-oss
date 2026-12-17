# Changelog

이 프로젝트의 눈에 띄는 변경을 판마다 적는다. 형식은 [Keep a Changelog](https://keepachangelog.com/ko/1.1.0/),
판 번호는 [Semantic Versioning](https://semver.org/lang/ko/) 을 따른다(1.0 전에는 `0.MINOR.PATCH`).
판 붙이는 규칙과 릴리스 절차는 [docs/releasing.md](docs/releasing.md).
All notable changes are listed here per release, following Keep a Changelog and SemVer (`0.MINOR.PATCH` before 1.0).

## [Unreleased]

## [0.3.2] - 2026-12-17

큰 빌드 결과물(jar·zip·덤프)이 든 프로젝트를 분석할 때 메모리가 모자라던 문제를 고친 패치. / Patch: analyzing trees with large build artifacts no longer runs out of memory.

### Fixed
- **큰 빌드 결과물이 든 프로젝트 분석의 메모리 부족**: 수백 MB jar·zip·덤프 SQL 이 있으면 첫 단계(스냅샷 만들기)에서 `OutOfMemoryError` 로 실패하던 것을 고쳤다. jar 는 통째로 싣지 않고 필요한 항목만 디스크에서 흘려 읽고(SHA-1 도 흘려 계산, 결과는 같음), 바이너리는 내용을 싣지 않으며, 큰 파일은 하나씩 처리한다. 48MB 넘는 글 파일과 빌드 결과물 폴더(`build`·`target`·`out`·`dist`)는 건너뛰고 무엇을 건너뛰었는지 알린다(폴더까지 보려면 `--include-build-dirs`). 힙은 `SYSMRI_JAVA_OPTS=-Xmx4g` 로 늘리며 실행 화면의 분석에도 넘어간다. 같은 시험 트리가 예전엔 2GB 힙에서도 실패, 이제 256MB 에서 끝난다. / Analyzing a tree with large build artifacts no longer runs out of memory: jars are streamed from disk (hashes too), binaries are not loaded, big files are processed one at a time, text files over 48MB and build output folders are skipped with a note (`--include-build-dirs` to include folders), and `SYSMRI_JAVA_OPTS` raises the heap for the launchers and the run screen.

## [0.3.1] - 2026-12-17

윈도우에서 형상(git) 이력 모으기가 멈추던 문제를 고친 패치. / Patch: fixes git history collection failing on Windows.

### Fixed
- **윈도우 형상(git) 이력 모으기 실패**: 실행 화면·`contrib` 이 `오류: 형상 이력을 모으지 못했다(…): …\Temp\sysmri-git….err: 다른 프로세스가 파일을 사용 중` 으로 멈추던 것을 고쳤다. git 의 표준 오류를 임시 `.err` 파일 대신 파이프로 받아(따로 도는 스레드가 비움) 지울 파일이 없다 — 예전엔 동시에 띄운 blame 자식이 핸들을 물려받거나 백신·DLP 가 검사하느라 잠가 지우기가 실패하고 그 예외가 이력 전체를 멈췄다. blame 건너뛰기 임시 파일도 지우기에 실패하면 잠깐씩 다시 해 보고 끝날 때 지우게 넘기며 분석은 계속한다. blame 못 한 파일 수는 메모로 남긴다. / Windows: collecting git history no longer fails with "file is being used by another process" on a temp `sysmri-git*.err` file — git stderr is now read through a pipe, and temp-file cleanup never aborts the run.

## [0.3.0] - 2026-12-17

코드 에이전트와 함께 일하는 판: 분석 결과로 에이전트 지침·작업 단위 프롬프트·거래별 Boot 3 현대화 브리프를 만들고 웹 "에이전트 작업" 화면에서 본다. 기여도는 스쿼시 머지와 AI 도우미를 따로 다룬다. / Working with coding agents: guideline files, work-unit prompts and per-transaction Boot 3 briefs from the analysis, shown in a web "Agent work" screen; contribution now handles squash merges and AI assistants separately.

### Added
- **거래별 Boot 3 현대화 브리프**: 거래 하나를 Java 21·Spring Boot 3.5 로 옮기는 지침서 — 지금 구조, 바꿀 것(근거 위치), 목표 구조(거래별 패키지·라이브러리 대응), 이 거래 원문으로 만든 전후 예시(서비스·SQL JdbcClient/MyBatis 3·@RestController·record), 옮기는 순서(AS-IS 회귀 테스트로 먼저 고정, 끝에 tobe-tests), 완료 기준. 자동 변환이 아니다. CLI `sysmri modern-brief`(폴더·zip), MCP `modern_brief`, 웹 "에이전트 작업" 네 번째 탭. / Per-transaction Spring Boot 3 modernization briefs (English with `--lang en`).
- **작업 단위 프롬프트 묶음**: 거래별(그 거래 경로의 소견 전부·흐름·관련 파일·AS-IS 회귀 테스트로 동작 고정·완료 기준)·소견별 Markdown 을 하나씩 코드 에이전트에 붙여 넣는다. CLI `sysmri agent-prompts`(폴더·zip), MCP `agent_prompts`, 웹 "에이전트 작업 › 프롬프트 묶음"(미리보기·복사·md·zip). / Work-unit prompt bundle per transaction and per finding (CLI, MCP, web tab).
- **코드 에이전트 지침 파일**: 분석 결과로 `AGENTS.md`·`CLAUDE.md` 를 만든다(빌드·시험 명령, 구조·주요 흐름, 위험 구역, 손대지 말 곳, 열린 높음 작업, 작업 규칙). 손으로 쓴 칸은 다시 만들어도 남는다. CLI `sysmri agent-guide`, MCP `agent_guide`. / Agent guideline files generated from the analysis.
- **웹 "에이전트 작업" 화면**: 지침 파일 미리보기·내려받기, 작업 지시서(fix-plan) 카드 거르기·작업마다 프롬프트 복사·판단 기록(`serve --fix-decisions`)·다시 분석 뒤 해소 목록. / Web "Agent work" screen for guidelines and fix-plan tasks.
- **스쿼시 머지 기여 되살리기(D-153)**: 스쿼시로 합쳐진 커밋을 PR·MR 번호(`refs/pull`·`refs/merge-requests`)·남은 브랜치·같은 내용·`Co-authored-by` 로 원래 작성자에게 돌려준다. 한 브랜치가 여러 번 머지되면 사람별로 합산. 나눈 몫은 "추정 줄"로 따로 보인다(결과서·xlsx·웹·MCP `estimatedLines`). 로컬 git 단서만 쓴다. / Squash-merge credit recovery from PR/MR refs, surviving branches, identical content and Co-authored-by; split shares are marked as estimated.
- **AI 도우미 기여 따로 보기(D-154)**: 커밋 작성자·꼬리말(`Co-authored-by`·`Assisted-by`·`Generated-by` 등)에서 AI 도구를 찾아(기준 키 `contrib.ai.tools`, 바꿀 수 있음) 도구별 커밋·줄·함께 쓴 사람을 따로 센다. 함께 쓴 줄은 사람 몫을 깎지 않는다. 결과서 "AI 도우미 기여" 표·웹·MCP/`/api` `review.ai`. / AI assistant contribution shown per tool (configurable `contrib.ai.tools`) without reducing the human author's share.

### Fixed
- **GitLab 머지 커밋**: `Merge branch 'x' into 'y'` 제목의 브랜치 이름으로 원래 브랜치를 찾고, 시각이 어긋나는 브랜치 커밋을 하나뿐이라는 이유로 통째로 붙이던 대체를 없앴다. / GitLab merge commits: the branch name in the title is used to find the source branch, and a fallback that attached unrelated later branch commits was removed.

## [0.2.0] - 2026-12-16

영어 판(결과서·명령줄·웹 /api)과 웹 화면 다듬기·파비콘. 기본은 한국어 그대로. / English edition (report, CLI, web /api), web UI polish and a favicon; Korean stays the default.

### Added
- **웹 화면 파비콘**: 그래프 노드로 그린 M 모양 아이콘(`favicon.svg`·`favicon.ico` 16/32/48·`apple-touch-icon.png` 180). 밝은/어두운 탭 모두에서 보이게 파란 타일 위에 그렸다.
  웹 jar 의 `static/` 에 들어가 내부망 반입본에도 함께 간다. / Web UI favicon (graph-node "M"): SVG, ICO 16/32/48 and a 180px apple-touch-icon; shipped inside the web jar, so the offline bundle carries it too.
- **영어 결과서(D-148)**: `sysmri mri-report --lang en` 으로 결과서(PDF·html·xlsx·md)를 영어로. 장·표 머리·지표·소견·기준 문장·점검 근거가 영어이고
  거래 이름·경로 같은 원문 값은 그대로. 웹 결과서 내려받기·그림은 영어 화면에서 영어(`?lang=en`), 실행 화면도 화면 말을 따른다. 기본은 한국어이고 한국어 판은 바뀌지 않았다.
  / English report: `sysmri mri-report --lang en` renders the MRI report (PDF, HTML, XLSX, Markdown) in English — chapters, table headers, metrics,
  findings, criteria sentences and check evidence; source values such as transaction names and paths stay as they are. The web download and figures follow
  the English UI (`?lang=en`), and so does the run screen. Korean remains the default and its output is unchanged.
- **영어 판 마저(D-149)**: 영어 결과서에 지난 분석 대비·분석 추이·에이전트·기여도 장과 점검 근거·지원 종료 메모·패턴 이름·원가 줄까지 영어.
  웹 표 내보내기(난이도·CRUD·영향도·소견 6종·규모·기여도)는 영어 화면에서 영어, 명령줄은 `--lang en`(또는 `SYSMRI_LANG=en`)이면
  표 파일·사용법(`sysmri help --lang en`)·오류 문장이 영어. 기본은 한국어 그대로.
  / More English (D-149): the English report now covers the diff, trend, LLM agent and ownership chapters plus check evidence, end-of-support notes,
  pattern names and the cost line. Web table exports follow the English UI, and the CLI gives English table files, usage (`sysmri help --lang en`)
  and error messages with `--lang en` (or `SYSMRI_LANG=en`). Korean stays the default.
- **영어 판 끝손질(D-150)**: 점검 표·내보내기의 확인 수준·범위 메모와 점검 명령 요약 한 줄이 영어. `--lang en` 이면 글로 찍는 명령
  (patterns·review-queue·stack·difficulty·impact·trace 등)도 영어로 찍는다.
  / English polish (D-150): certainty and scope notes in check tables and exports, and the one-line check summaries, are now English.
  With `--lang en`, text-output commands (patterns, review-queue, stack, difficulty, impact, trace and more) print in English too.
- **영어 판 마무리(D-151)**: 영어(`--lang en`·`SYSMRI_LANG=en`·영어 화면)면 남은 한국어가 없다 — 모든 명령의 글 출력·진행 줄·오류,
  fix-plan 작업 지시서 본문(md·json), 웹 /api 메모·근거·오류, 실행 화면 진행 줄. `--level high|medium|info`·`--kind screen|api|transaction|batch` 도 받는다.
  MCP 답·mri-digest·`--json` 은 기계 판독이라 한국어 그대로. 벤치마크 훑기 시험이 사전에 없는 한글을 막는다.
  / English finish (D-151): in English mode nothing Korean is left except source values — every command's text output, progress lines and errors,
  the fix-plan work order (md and json), web /api notes, evidence and errors, and run-screen progress. `--level high|medium|info` and
  `--kind screen|api|transaction|batch` are accepted. MCP answers, mri-digest and `--json` stay Korean (machine-read). A benchmark sweep test blocks untranslated text.

### Changed
- **영어 화면의 소견 문장(D-147)**: 영어로 고른 웹 화면에서 점검 6종(코드 보안·개인정보·SQL 튜닝·배치·인프라·품질) 소견의 제목·근거·조치·관련 법령과
  확인 수준 설명이 영어로 나온다. `/api` 는 `?lang=en`(없으면 Accept-Language)을 듣고, MCP·내보내기 파일·결과서는 한국어 그대로.
  / English findings text: in the English web UI, titles, rationale, advice, related law and certainty notes of the six check areas are now English.
  `/api` honours `?lang=en` (or Accept-Language); MCP, exports and the report stay Korean.
- **웹 화면 다듬기(D-146)**: 상단 메뉴를 요약·구조·점검·현대화·이력·검색으로 묶어 어느 폭에서도 한 줄. 빈 화면은 명령줄 설명 대신 할 일 한 줄과
  (실행 화면이면) "새 분석" 단추, 옵션 설명은 접힌 "자세히". 다크 모드 주 단추 글자 대비(2.5:1 → 짙은 글자), 글자 크기 다섯 단계(최소 12px),
  소견 표가 좁은 폭에서 한 글자 폭으로 줄지 않게, 긴 경로는 앞을 줄여 파일 이름을 남김, 0건 패턴 접기.
  / Web UI polish: grouped top menu (Structure · Checks · Modernize · History) that stays on one line; actionable empty states; dark-mode
  primary button contrast; five font sizes (min 12px); findings tables keep column widths on narrow screens; long paths are truncated from the left.

### Fixed
- **실행 화면 `sysmri ui`**: 형상 이력(기여도) 단계가 실패하면 뒤 결과서(PDF·xlsx·html·md) 단계가 없는 이력 파일을 넘겨받아
  "형상 이력 파일이 없다"로 모두 실패하던 문제. 이제 남은 단계는 `--no-git` 으로 기여도 없이 만든다.
  / `sysmri ui`: when the git-history (contribution) step failed, every report step failed on the missing history file; they now run with `--no-git`.
  기여도 단계는 실패하면 2초 뒤 한 번 더 시도한다. / The contribution step is retried once after a failure.
- **CLI 오류 출력**: 잘못된 입력 때 전체 사용법(약 200줄) 대신 그 명령 부분만 보인다 — 실행 화면 로그(최근 400줄)에서 원인 줄이 밀려 사라지지 않게.
  / On a usage error the CLI prints only that command's usage, so the run screen log keeps the actual error line.
- **윈도우 콘솔 한글 깨짐**: `sast`·`contrib` 등 소견 명령이 `--out` 없이 표준 출력으로 낼 때 UTF-8 바이트를 그대로 써서
  CP949 콘솔에서 글자가 깨지던 문제. 이제 콘솔 인코딩을 따른다. / Finding commands printing to the console now follow the console encoding (no garbled Korean on Windows).

### Docs
- **릴리스 절차·템플릿**: `docs/releasing.md` 와 `.github/RELEASE_TEMPLATE.md`(제목·태그·대상 커밋·영/한 본문). / Release procedure and a bilingual release template.

## [0.1.0] - 2026-12-16

첫 공개판. 설계 결정 기록 D-001~D-144 의 결과를 담는다. / First public release.

### Added
- **코드 그래프 코어**: 언어 독립 그래프 스키마·SQLite 저장소·스냅샷·영향도/경로/이웃 질의, 언어 플러그인 SPI.
- **언어 플러그인**: Java(Spring·MyBatis·JSP·Gradle/Maven), Python(LangChain·LangGraph 등 에이전트 프레임워크),
  JavaScript/TypeScript(React·Next.js·Express·Nest), PHP(Laravel·Symfony·Eloquent·Doctrine).
- **분석 세트**: 의존성 CVE(오프라인 OSV 번들·BOM 관리 버전·예외 목록), SQL 튜닝 포인트(실측 변환기 포함),
  코드 보안(SAST 규칙 17종, 외부 SARIF·SonarQube·CSV·SpotBugs+FindSecBugs 합치기), 개인정보 흐름·마스킹,
  배치·스케줄, 인프라·설정, 코드 품질·테스트 커버리지, 담당자·지식 분포(git), 시스템 규모(기능점수 간이법 근사),
  LLM 에이전트 구조·비용·가드레일·RAG·평가 세트.
- **결과서**: 시스템 분석 결과서 PDF·xlsx·md(구조도 SVG, 지난 분석 대비, 여러 회차 추이, 기준 파일 `--criteria`).
- **MCP 서버**: stdio·Streamable HTTP, 그래프 질의와 각 분석 결과를 LLM 도구로.
- **웹 UI**: 그래프 탐색·점검 소견 화면·스냅샷 비교·브랜치 골라 분석·한/영 전환·다크 모드·로그인(viewer/editor),
  한 프로세스 서버 `sysmri server`, 명령어 없이 쓰는 실행 화면 `sysmri ui`.
- **현대화 도우미**: AS-IS 기준 회귀 JUnit 만들기·TO-BE 검증, 코드 에이전트용 작업 지시서 `sysmri fix-plan`.
- **배포**: 내부망(폐쇄망)용 반입본 `scripts/offline-bundle.sh`(JRE·CVE 번들·글꼴 포함, 망 끊고 검증),
  `v*` 태그로 GitHub Release 자동 게시(SHA256SUMS·LICENSES·NOTICE).

[Unreleased]: https://github.com/drsmin/sys-mri-oss/compare/v0.3.2...HEAD
[0.3.2]: https://github.com/drsmin/sys-mri-oss/compare/v0.3.1...v0.3.2
[0.3.1]: https://github.com/drsmin/sys-mri-oss/compare/v0.3.0...v0.3.1
[0.3.0]: https://github.com/drsmin/sys-mri-oss/compare/v0.2.0...v0.3.0
[0.2.0]: https://github.com/drsmin/sys-mri-oss/compare/v0.1.0...v0.2.0
[0.1.0]: https://github.com/drsmin/sys-mri-oss/releases/tag/v0.1.0
