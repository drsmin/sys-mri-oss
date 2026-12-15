# Changelog

이 프로젝트의 눈에 띄는 변경을 판마다 적는다. 형식은 [Keep a Changelog](https://keepachangelog.com/ko/1.1.0/),
판 번호는 [Semantic Versioning](https://semver.org/lang/ko/) 을 따른다(1.0 전에는 `0.MINOR.PATCH`).
판 붙이는 규칙과 릴리스 절차는 [docs/releasing.md](docs/releasing.md).
All notable changes are listed here per release, following Keep a Changelog and SemVer (`0.MINOR.PATCH` before 1.0).

## [Unreleased]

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

[Unreleased]: https://github.com/drsmin/sys-mri-oss/compare/v0.1.0...HEAD
[0.1.0]: https://github.com/drsmin/sys-mri-oss/releases/tag/v0.1.0
