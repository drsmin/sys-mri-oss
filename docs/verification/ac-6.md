# AC-6 수동 시나리오 — Claude Code + sysmri MCP, 질문 5개

> 기준(requirements AC-6): Claude Code 에 MCP 를 붙여 질문 5개에 **3회 이내 도구 호출로 정답**.
> 다시 돌리기: `bash scripts/verify-ac6.sh` (질문별 호출·응답 크기·답을 `build/ac6/q*.md` 로 남긴다).

## 재측정 — Q5, 패턴 도구 뒤 (2026-11-27, D-021)

| # | 답에 닿은 호출 | 전체 호출(4회 실행) | 정답셋 대비 | 판정 |
| --- | --- | --- | --- | --- |
| Q5 | `list_review_queue` 1 | 5 · 5 · 2 · 2 | patterns.tsv 의 검토 Y 3개(branchList 미분류 50%·balance SERVICE 누락 86%·mainWidget CH_CONTROLLER 누락 86%)와 같고, 정형 4개를 패턴(P01~P04)과 함께 정형으로 말함 | ✅ |

- 첫 두 번은 대기열로 답을 얻은 뒤 거래마다 `get_transaction` 으로 위치·테이블을 더 물었다 → 대기열 항목에 단계별 파일:줄(`steps`)·끝점
  CRUD(`tables`)를 붙이고 도구 설명에 "이미 있다"고 적자 2회(대기열 + 패턴 통계)로 줄었다. 최대 응답 2,578자.
- 이로써 **5/5 통과**. Q1~Q4 는 이번에 바뀐 도구가 아니라 다시 판정하지 않았다(같은 실행에서 호출 3·3·6·2회).

## 결과 — 4/5 통과 (2026-11-27)

| # | 질문 | 답에 닿은 호출 | 전체 호출(3회 실행) | 정답셋 대비 | 판정 |
| --- | --- | --- | --- | --- | --- |
| Q1 | TB_ACCOUNT.BALANCE 를 바꾸면 영향받는 화면·거래코드와 CRUD | `change_impact` 1 | 1 · 1 · 4 | C1 Y 화면 5·거래 4·CRUD 모두 일치, N(transferHistList·branchList·BNKTRH0301) 없음 | ✅ |
| Q2 | 이체 화면(TR0201)에서 테이블까지 흐름 | `find_nodes` → `trace_flow` 2 | 3 · 2 · 10 | paths.tsv TR0201 6행(4테이블, AC0101·TR0201 두 거래) 일치 | ✅ |
| Q3 | MCI 전문 ACC0102 레이아웃 변경 시 함께 고칠 코드·화면 | `search` (→ `find_nodes`) → `change_impact` 2~3 | 9 · 7 · 7 | C3 CODE 2(AccountOpenController#open·AccountServiceImpl#openAccount)·화면·BNKACC0102·테이블 C/R 일치 | ✅ |
| Q4 | LAST_TRN_DTM 을 쓰는 SQL 과 화면 | `search` → `impact_of(column)` 2 | 2 · 2 · 2 | C4 SQL 2·화면 2(balance R·TR0201 U) 일치, accountList·ACC0102 없음 | ✅ |
| Q5 | 표준 흐름에서 벗어난 비정형 거래·화면 | 없음 — 화면마다 `trace_flow` | 28 · 20 · 24 | patterns.tsv 의 3개(balance·mainWidget·branchList) 찾음. 1회차는 TR0201(P02 FULL)도 비정형이라 함 | ❌ 호출 수 |

- "답에 닿은 호출" = 정답이 든 응답까지의 sysmri 호출. 그 뒤 `get_source` 는 Claude 가 스스로 원문 확인을 더한 것이라 따로 센다.
- 근거·신뢰도: 모든 답이 파일:줄 근거와 high/low 를 인용했다. low 2건(NoticeSender 구현 2개)은 Q2·Q5 에서 "후보"로 따로 말했다.
- 크기 상한(12,000자): 최대 응답 11,730자(Q5 의 큰 trace_flow), 잘림은 1회차 `search feePolicy` 1건(truncated 표시 정상).
- Q5 는 패턴 분류 도구(`list_patterns`, D-012 규칙)가 없어 3회 이내가 불가능하다 → todo. 도구가 생기면 다시 잰다.

## 이번에 고친 것 (1회차에서 드러남)

| 증상 | 고침 |
| --- | --- |
| 화면 목록을 보려고 `find_nodes(query:"")` → "query 필요" 오류, `"/"` 로 우회 | query 를 선택으로. 비우면 kind·language 로만 거른다(설명에 예시) |
| `search "tx.do"` 결과 0 — 설명은 "문자열 리터럴·주석"을 찾는다 했지만 색인에 없었다 | 화면(JSP·XML) ENTRYPOINT 에 URL·거래코드 문자열을 `text.literals` 로 넣음. 설명을 실제 색인 범위로 고침 |
| `search` 가 한 노드를 id·name 필드로 두 번 돌려줌, next 는 늘 get_node | 노드당 한 번. next 를 종류별로(화면 → trace_flow, 테이블·SQL → impact_of, 파일 → change_impact) |
| Q5 에서 패턴 정의 없이 RIA 직결(TR0201)을 비정형이라 단정 | 서버 안내에 "패턴 도구 없음, 추정임을 밝힌다" 추가 → 3회차는 TR0201 을 정형으로 봄 |

## 남은 것 (todo)

- ~~`list_patterns` — Q5 를 한 번에~~ → D-021 로 해결(위 재측정).
- `change_impact` 근거가 항목당 경로 1개뿐: TR0201 은 crud RU 인데 근거는 R(selectAccountForUpdate)만 → Q1 3회차가 U 근거를 찾느라 3번 더 불렀다. CRUD 글자마다 근거 1개씩.
- `change_impact` 한 컬럼에 10,891자 — 화면 7개 벤치마크에서 이미 상한의 90%. 실제 규모에선 잘린다 → 근거 압축(공통 꼬리 생략 등).
- Java 메서드 안 문자열·주석 색인(`text.literals`·`text.comment`) — Q3 답이 "BNKACC0102 를 박아 둔 다른 호출처는 grep 하라"고 한계를 밝혔다.
- `trace_flow` 는 테이블에 닿지 않는 SQL(시퀀스 `FROM DUAL`)을 보여주지 않아 Q2·Q5 가 "분석 누락인가"를 따로 확인했다.

## 방법과 한계

- 클라이언트: 이 클라우드 환경의 **실제 Claude Code CLI**(`claude -p`, 헤드리스). `--mcp-config` 로 `sysmri mcp --db … --root benchmark` 를
  붙이고 `--allowedTools mcp__sysmri__*`, Bash·Read·Grep 등은 금지 — 소스를 직접 읽어 맞히지 못하게 했다.
- 같은 질문을 3회(고치기 전 1회 + 고친 뒤 2회) 돌렸다. LLM 답은 회차마다 달라 호출 수가 흔들린다(Q2 2 → 10).
- 대화형 `claude mcp add` · `/mcp` 화면, 사용자 PC 의 기본 모델·설정은 확인하지 않았다.

## 사용자 PC 에서 다시 하기

```bash
bash scripts/verify-ac6.sh                       # 자동: 5개 질문, build/ac6/q1.md … q5.md
# 대화형으로 보려면
./gradlew :app:installDist && S=$PWD/app/build/install/sysmri/bin/sysmri
$S analyze benchmark --out bank.sysmri.db --system bank
claude mcp add sysmri -- $S mcp --db $PWD/bank.sysmri.db --system bank --root $PWD/benchmark
claude   # → /mcp 로 sysmri 연결 확인 후 위 표의 질문을 그대로 묻는다
```
판정은 위 표의 "정답셋 대비" 열(근거: `benchmark/expected/change-impact.tsv`·`paths.tsv`·`patterns.tsv`)과 비교한다.
