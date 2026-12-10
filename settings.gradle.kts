rootProject.name = "sys-mri"

// 의존 방향(docs/architecture.md, D-004):
//   core  ←  lang-java · lang-python · lang-js · lang-php (언어 플러그인, D-107·D-111·D-142)
//   core  ←  store-sqlite (저장소 구현, GraphStoreProvider 로 발견 — D-010·D-011)
//   core  ←  mcp / web (소비자: 어떤 언어 플러그인·저장소 구현도 직접 모른다)
//   core  ←  agent (현대화 에이전트, D-026: 원본·새 코드 실행용 클래스패스는 실행 때 받는다)
//   agent ←  llm-anthropic (LLM 생성기 어댑터, D-027: ChatModelProvider 로 발견, 폐쇄망이면 뺀다)
//   agent ←  llm-openrouter (OpenRouter·OpenAI 호환 어댑터, D-092: 의존성 없음, 같은 SPI)
//   core  ←  report-pdf (결과서 PDF 어댑터, D-063: PdfRenderer 로 발견, 빼면 HTML 인쇄·xlsx 만)
//   app   =  조립(플러그인 + 소비자 연결).
include("core", "lang-java", "lang-python", "lang-js", "lang-php", "store-sqlite", "mcp", "web", "agent", "llm-anthropic", "llm-openrouter", "report-pdf", "app", "archtest")
