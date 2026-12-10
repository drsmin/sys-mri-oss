# 정답셋 (사람이 만든 엣지 목록)

AC-1~3 의 기준. 분석기 출력과 비교하는 테스트의 입력이고, `BenchmarkFixtureTest` 가 정합성을 검사한다.

| 파일 | 내용 | 쓰는 곳 |
| --- | --- | --- |
| `nodes.tsv` | 노드 id·kind·선언 위치 | 위치(location) 검사 |
| `edges.tsv` | 엣지 from·kind·to·근거 위치 | AC-1 재현율·정밀도 |
| `not-edges.tsv` | 만들면 오탐인 엣지 | AC-1 정밀도 |
| `paths.tsv` | 화면 → 테이블 경로 | AC-2 |
| `impact.tsv` | 테이블별 영향 화면 (`paths.tsv` 에서 유도) | AC-3 |
| `not-impact.tsv` | 영향 결과에 나오면 오탐인 화면 | AC-3 정밀도 |
| `pattern-defs.tsv` | 이 앱의 기대 패턴 4개(단계 순서) | AC-12 |
| `patterns.tsv` | 진입점별 기대 패턴·일치(FULL/PARTIAL/NONE)·검토 여부 | AC-12 |
| `stack.tsv` | 기술 스택과 근거 위치 | AC-13 |
| `change-impact.tsv` | 변경 시나리오 4건(잔액 컬럼·서비스 메서드·MCI 전문 레이아웃·컬럼 정밀도)의 영향 Y/N | AC-14 |
| `difficulty-order.tsv` | 난이도 상대 순서쌍(정형 < 비정형·MCI) | AC-15 |
| `vulns.tsv` | 샘플 취약점 번들(`../vuln-sample`)로 나와야 할 CVE·근거와 오탐 | AC-36 |
| `mri-diff.tsv` | 지난 판(`../mri-prev/edits.tsv` 를 건 사본) 대비 결과서 "지난 분석 대비" 변화(분야·구분·항목·지난·이번) | AC-40 |

## id 규칙 (`docs/architecture.md` 의 `<언어>:<정규 이름>`, 화면·SQL 접두어는 잠정)

- Java 메서드 `java:<FQCN>#<메서드>` — 이 앱에는 오버로드가 없어 시그니처를 붙이지 않는다
- JSP `jsp:<웹앱 기준 경로>`, RIA 화면 `ria:`, XML 화면 B형 `xscr:` (모두 웹앱 기준 경로, ENTRYPOINT)
- SQL `sqlmap:<네임스페이스>.<문장 id>`, JSP 안 SQL `jspsql:<JSP 경로>#<파일 안 순번>` (둘 다 QUERY), 테이블 `table:<이름>`

## 무엇을 엣지로 세나

- **CALLS** 는 벤치마크 소스 안의 메서드끼리만. 라이브러리(Spring·iBATIS·JDK) 호출, 생성자,
  단순 접근자(get/set) 호출은 정답셋에도 없고 채점에서도 뺀다. 같은 쌍은 한 줄(근거 = 첫 호출 지점)
- **ROUTES_TO** 는 ① JSP 의 폼 action·Ajax URL → 채널 컨트롤러 메서드, ② 채널 호출 지점(Java 메서드 또는
  RIA 화면) → 거래코드·MCI 인터페이스 ID 가 가리키는 백엔드 서비스 구현 메서드. 게이트웨이·MCI 어댑터는 거치지 않는다
- **EXECUTES** 는 SQL id 문자열 리터럴을 가진 메서드(하위 DAO) → QUERY. 공통 `BaseDao` 가 아니다
- **READS / WRITES** 는 QUERY → TABLE. `<include>` 조각은 노드가 아니라 쓰는 문장에 풀린다
- 경로(`paths.tsv`)는 CALLS 중 `DAO → BaseDao` 를 건너뛰고 EXECUTES 로 바로 SQL 에 닿는다
- **다형성(D-018)**: 인터페이스로 부르면 인터페이스 메서드와 함께 **부른 메서드 → 구현 메서드** CALLS 도 센다(인터페이스 → 구현
  엣지는 오탐). 주입 근거가 있으면 그 구현 하나, 없으면 후보 전부
- **DEPENDS_ON** 은 MCI 전문 레이아웃 파일(`file:<경로>`, CONTAINER)로: 박힌 길이로 전문을 만드는 채널 메서드, 필드 이름을 쓰는 백엔드 메서드
- `change-impact.tsv` 의 crud 는 **그 화면·거래가 변경 지점을 거쳐 하는 일**이다(D-019): 컬럼 변경이면 그 컬럼을 쓰는 SQL 의 작업,
  메서드·파일 변경이면 그 지점에서 앞으로 닿는 테이블 작업 전부
- `edges.tsv` note 의 `@키=값`(공백 구분)은 그 엣지에 있어야 할 속성이다 — 채점기가 검사하고 다르면 "위치 다름" 목록에 나온다

## 채점

`bash scripts/score-benchmark.sh` (`--full` 은 목록까지) — 분석기를 `benchmark/` 에 돌려 이 정답셋과 비교한다.
엣지 종류별 재현율·정밀도·근거 위치 일치, `not-edges.tsv` 함정, 경로(`paths.tsv` 홉이 모두 엣지인가)·영향(테이블에서
흐름 엣지를 거꾸로 따라 닿는 화면 vs `impact.tsv`, `not-impact.tsv` 함정). 채점 범위 밖 종류가 생기면 "미구현" 행.
같은 검사가 `./gradlew check` 의 `JavaBenchmarkScoreTest` 로 돌아 기준(95%) 미달이면 check 가 실패한다.
단순 접근자(`java.accessor`)·생성자로 가는 CALLS 는 위 규칙대로 세지 않고 보고서에 따로 보인다.

## 고치는 법

소스를 바꿔 줄이 밀리면 테스트가 "snippet 이 그 줄에 없다" 로 실패한다. 해당 행의 `line` 을 고친다.
엣지를 더하면 `paths.tsv`·`impact.tsv` 도 함께 맞춘다(테스트가 서로 어긋남을 잡는다).
