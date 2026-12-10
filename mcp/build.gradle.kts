// 다른 LLM·에이전트가 코드 그래프를 질의하는 MCP 서버. core 만 안다(D-005).
// stdio JSON-RPC 를 직접 구현해 외부 의존이 없다(D-020). Streamable HTTP(FR-46)도 JDK httpserver 로 의존 없이(D-088).
dependencies {
    api(project(":core"))
}
