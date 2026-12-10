// 현대화 에이전트의 LLM 생성기 어댑터 — OpenRouter(OpenAI 호환 chat completions, D-092). 외부 라이브러리 없이 JDK
// HttpClient 로 붙는다. 주소를 바꾸면(OPENROUTER_BASE_URL) 사내 OpenAI 호환 게이트웨이에도 그대로 쓴다.
dependencies {
    api(project(":agent"))
}
