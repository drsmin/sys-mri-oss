# CLAUDE.md

SYS-MRI — 코드를 그래프로 바꿔 사람(시각화)과 LLM(MCP)이 함께 쓰는 분석 플랫폼. 첫 언어는 Java.
**규칙 원본은 각 문서에 있고 여기서는 위치만 가리킨다.**

> ⚠️ 이 파일은 매 세션 자동으로 컨텍스트에 들어간다. 새 규칙은 줄을 *추가*하지 말고 기존 줄을
> 교체하거나 `docs/` 로 밀어낸다. 변경 이력·근거·예시는 여기 두지 않는다.
>
> **상한 계약(가드가 이 줄을 파싱한다):** 전체 `4000자` · 전체 `80줄` · 한 줄 `240자` · 섹션 `25줄`
>
> 위반 시 **상한을 늘리지 말고** 내용을 `docs/` 로 옮긴다. 예산 정책: `docs/context-budget.md`

## 세션 시작 시 — 읽는 양을 스크립트가 고정한다 (이력이 길어져도 늘지 않는다)
**SessionStart 훅이 `scripts/session-brief.sh --compact` 를 주입한다. 그것이 세션 시작 읽기의 전부다.**
`docs/` 기록 파일을 직접 열지 않는다. 필요한 `D-번호`·과거 세션만 그때 **범위를 지정해** 펼친다(D-002).
**세션 시작에 읽지 않는 것:** `docs/architecture.md`(구조를 바꿀 때만) · `docs/archive/`
환경이 비어 있으면 이것보다 먼저 `docs/recovery.md`. Maven 429 → 재시도 말고 `scripts/env/use-maven-mirror.sh`.

## 작업 규칙 (항상 적용)
- 완료한 일 → `docs/session-log.md` 최상단, **항목당 15줄 이내**
- 설계 결정 → `docs/decisions/D-NNN.md`(본문 20줄 이내) + `docs/decisions.md` 인덱스 맨 위 한 줄
- 진행 상태 → `docs/todo.md` · `docs/current-task.md`(진입점 **1개**)
- **완료 = `bash scripts/check.sh` 통과.** 실패를 끈 채(테스트 skip·규칙 완화) 완료라 하지 않는다
- 모듈 경계(core ← lang-* / core ← mcp·web)는 `docs/architecture.md`. 어기면 archtest 가 막는다
- 큰 소스는 범위로 읽고, 레거시 대형 파일은 `rg` 로 위치부터 찾는다
- 작업 끝에 하네스 지표 한 줄 → `docs/harness-metrics.md`

## 컨텍스트 예산
`bash scripts/check-docs-budget.sh` — pre-commit 에서 자동. 회전 절차 `docs/context-budget.md`.
**세션 안:** 게이트는 `bash scripts/check.sh` · 긴 출력은 꼬리만 · 마일스톤마다 `/clear` 를 권한다

## 위치 인덱스
| 종류 | 위치 |
| --- | --- |
| 요구사항(FR·NFR·MCP 도구·수용 기준) | `docs/requirements.md` |
| 모듈 구조·그래프 스키마·의존 규칙 | `docs/architecture.md` (저장소 검토 `storage-options.md`) |
| 설계 결정 (D-001~) | `docs/decisions.md` |
| 이력 / 현재 작업 / 할 일 | `docs/session-log.md` / `current-task.md` / `todo.md` |
| 하네스 지표 | `docs/harness-metrics.md` |
| 환경 복구 | `docs/recovery.md` |
| 서브에이전트·스킬·훅·권한 | `.claude/` (설명은 `docs/harness.md`) |

## 커밋 규칙
- 커밋·push 는 사용자가 요청할 때. 커밋 직전 훅이 `./gradlew check` 를 돌려 실패하면 막는다.
- 커밋 메시지 말미에 Co-Authored-By 트레일러(그 세션의 모델 값).
- 민감정보·사내 코드·사내 데이터는 커밋에 절대 남기지 않는다(벤치마크는 가상 앱만).
