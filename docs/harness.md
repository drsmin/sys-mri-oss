# 하네스 구성

Claude Code 가 이 저장소에서 안정적으로 일하게 하는 장치 목록. 근거는 D-002·D-003·D-006.

| 장치 | 위치 | 하는 일 |
| --- | --- | --- |
| 규칙 허브 | `CLAUDE.md` | 위치만 가리킨다. 상한은 가드가 검사 |
| 세션 브리핑 | SessionStart 훅 → `scripts/session-brief.sh --compact` | 세션 시작 읽기를 고정 |
| 커밋 게이트 | PreToolUse(Bash) 훅 → `scripts/hooks/pre-commit-test.sh` | 커밋 전 `./gradlew check`, 실패 시 차단 |
| 큰 파일 가드 | PreToolUse(Read) 훅 → `scripts/hooks/pre-read-size.sh` | 큰 이미지 차단, 큰 텍스트 경고 |
| 문서 예산 | `.git/hooks/pre-commit` → `scripts/check-docs-budget.sh` | 문서 캡·CLAUDE.md 구조 검사 |
| 검증 루프 | `bash scripts/check.sh` | Gradle check + 문서 예산, 성공 한 줄 |
| 코드 리뷰어 | `.claude/agents/code-reviewer.md` | 변경분을 모듈 규칙·테스트 관점으로 검토 |
| 테스트 작성자 | `.claude/agents/test-writer.md` | 특성(characterization) 테스트 먼저 작성 |
| 언어 추가 스킬 | `.claude/skills/add-language-analyzer/` | 새 lang-* 모듈 절차 |
| 질의 추가 스킬 | `.claude/skills/add-graph-query/` | core 질의 + MCP 도구 + web 을 한 번에 |
| 권한 | `.claude/settings.json` `permissions` | gradlew·git 읽기 허용, 파괴적 명령 거부 |
| CI | `.github/workflows/ci.yml` | 같은 `./gradlew check` |
| 이슈 템플릿 | `.github/ISSUE_TEMPLATE/` | Claude 에게 줄 작업을 완료 조건과 함께 적는다 |

**전역 스킬(skmskills — 작성자 개인 스킬 모음, 이 저장소에 없고 없어도 개발에 지장 없음):** `wrap-up-docs-commit`(마무리·커밋) ·
`context-budget-audit`(예산 점검) · `debug-report`(실패 분석) · `remote-control-service`(원격 실행).

**MCP:** 개발 중 쓰는 MCP 는 개인 설정에 둔다(저장소에 토큰을 남기지 않는다). 이 프로젝트가
*만드는* MCP 서버는 `mcp` 모듈이다(D-005).

**매주 회고 15분:** `docs/harness-metrics.md` 를 보고 막힌 곳 하나를 훅·스킬·규칙으로 옮긴다.
