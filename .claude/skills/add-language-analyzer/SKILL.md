---
name: add-language-analyzer
description: SYS-MRI 에 새 언어 플러그인(lang-<언어> 모듈)을 추가하거나 기존 플러그인에 새 파일 종류(JSP, 매퍼 XML 등)를 더할 때 쓴다.
---

# 언어 플러그인 추가

근거: D-004, `docs/architecture.md`. core 와 소비자(mcp·web)는 **고치지 않는 것**이 성공 조건이다.

1. `settings.gradle.kts` 에 `lang-<언어>` 를 include. `build.gradle.kts` 는 `api(project(":core"))` +
   그 언어의 파서 라이브러리만.
2. `io.github.drsmin.sysmri.lang.<언어>` 패키지에 `LanguageAnalyzer` 구현. `id()` 는 노드 id 접두. `pipeline()` 의
   `parse` 는 파일 하나만 보고(병렬 호출, 공유 상태 금지) `link` 가 파일 간 참조를 푼다(D-016).
3. `src/main/resources/META-INF/services/io.github.drsmin.sysmri.core.spi.LanguageAnalyzer` 에 등록.
4. `app/build.gradle.kts` 에 `runtimeOnly(project(":lang-<언어>"))`, `archtest` 에 testImplementation.
5. 테스트(test-writer 방식): ServiceLoader 로 찾히는지 + 작은 입력 조각 → 기대 노드·엣지.
6. 새 개념이 기존 NodeKind 로 안 맞으면 `attributes` 로 붙인다. 정말 새 kind 가 필요하면 멈추고 ADR 초안부터.
7. 정답셋이 있으면 `ScoreScope` 로 범위를 정해 `Scorecard` 채점 테스트를 붙인다(`JavaBenchmarkScoreTest` 참고).
8. `bash scripts/check.sh` 초록 → `docs/architecture.md` 모듈 표에 한 줄.
