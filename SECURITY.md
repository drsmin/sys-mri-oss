# Security Policy / 보안 정책

## Reporting a vulnerability / 취약점 신고

Please **do not open a public issue** for security problems.
Use GitHub's private reporting: **Security → Report a vulnerability** on this repository.

보안 문제는 **공개 이슈로 올리지 마세요.** 이 저장소의 **Security → Report a vulnerability** 로 비공개 신고해 주세요.

Include the version or commit, steps to reproduce with made-up data, and the impact you expect.
This is a personal open-source project: expect a first reply within about a week, best effort.

## Scope / 범위

In scope: the SYS-MRI CLI, web server (`serve`, `server`), MCP server (stdio and HTTP), and the offline bundle scripts.

Out of scope:
- Code under `benchmark/`, `benchmark-*` and test fixtures — they **intentionally** contain vulnerable code and fake secrets
  so the analyzers have something to find.
- Findings that SYS-MRI reports about *your* code. Those are product output, not vulnerabilities in SYS-MRI.

## Running safely / 안전하게 쓰기

- `serve` and `server` bind to `127.0.0.1` by default. When binding elsewhere, set `SYSMRI_MCP_TOKEN` and use the
  user file (`sysmri users`) — see `docs/decisions/D-088.md` to `D-090.md`.
- LLM features (`--llm …`) send source snippets to the configured model endpoint. Do not point them at external
  services when analyzing code you are not allowed to share.
