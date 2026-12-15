# Contributing to SYS-MRI / 기여 안내

Thanks for your interest! Issues and pull requests are welcome in Korean or English.
이슈와 PR 은 한국어·영어 모두 환영합니다.

## Ground rules / 먼저 지킬 것

- **Never paste real company code, customer data or credentials** into issues, PRs or test fixtures.
  Use a minimal made-up example (see `benchmark/` for the virtual bank app).
  **실제 회사 코드·고객 데이터·비밀값은 절대 올리지 않습니다.** 재현은 지어낸 최소 예제로 합니다.
- Security problems go to [SECURITY.md](SECURITY.md), not public issues. 보안 문제는 공개 이슈 대신 SECURITY.md 로.
- Be kind — see the [Code of Conduct](CODE_OF_CONDUCT.md).

## Build and test / 빌드와 시험

Requirements: JDK 21. Node is downloaded by Gradle for the web UI.

```bash
bash scripts/check.sh          # format · static analysis · tests · architecture rules (must pass)
bash scripts/install-hooks.sh  # optional pre-commit docs-budget hook
./gradlew spotlessApply        # fix formatting
```

`scripts/check.sh` passing is the definition of done. Do not skip or disable tests to make it pass.
If Maven Central rate-limits you (HTTP 429), run `bash scripts/env/use-maven-mirror.sh`.

## Where things live / 구조

- Module boundaries (`core ← lang-*`, `core ← mcp·web`) are in [docs/architecture.md](docs/architecture.md)
  and enforced by `archtest`.
- Design decisions are short ADRs in `docs/decisions/D-NNN.md`, indexed in [docs/decisions.md](docs/decisions.md).
  A change that alters a module rule or the graph schema should add one.

## Good first contributions / 기여하기 좋은 곳

- **A new language analyzer**: add a `lang-<language>` module implementing the `LanguageAnalyzer` SPI
  (`core/.../spi/LanguageAnalyzer.java`), registered in `META-INF/services`. The checklist is in
  [.claude/skills/add-language-analyzer/SKILL.md](.claude/skills/add-language-analyzer/SKILL.md).
- **A new graph query** exposed to MCP and the web UI: see
  [.claude/skills/add-graph-query/SKILL.md](.claude/skills/add-graph-query/SKILL.md).
- **Rules and catalogs** that need no Java: pattern rules (`META-INF/sysmri/patterns.rules`),
  tech-stack catalog and EOL list (`lang-java/src/main/resources/META-INF/sysmri/stack-*.tsv`),
  report wording (`*.voice`, `default.criteria`).
- False positives / negatives with a minimal reproducer.

## Pull requests

- One topic per PR, with a test that fails before and passes after (characterization tests for legacy behaviour).
- Fill in the PR template. Commits are squashed on merge.
- By submitting a contribution you agree it is licensed under the [Apache License 2.0](LICENSE)
  (inbound = outbound, Apache-2.0 §5). Sign off your commits (`git commit -s`, DCO) if you can.

## Versions and releases / 판과 릴리스

SemVer `v0.MINOR.PATCH` before 1.0. Note user-visible changes under `## [Unreleased]` in [CHANGELOG.md](CHANGELOG.md).
Maintainers publish releases by tagging `vX.Y.Z` — see [docs/releasing.md](docs/releasing.md).

## Developing with Claude Code

This repository was built with [Claude Code](https://claude.com/claude-code). `CLAUDE.md`, `.claude/` and
`scripts/session-brief.sh` form the harness (see [docs/harness.md](docs/harness.md)). You don't need them to contribute.
