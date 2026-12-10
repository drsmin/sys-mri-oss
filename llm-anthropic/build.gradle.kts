// 현대화 에이전트의 LLM 생성기 어댑터 — Anthropic Java SDK(FR-54, D-027). agent 의 ChatModel SPI 를 구현하고
// ServiceLoader 로 발견된다. 폐쇄망 빌드는 app 에서 이 모듈을 빼도 agent·CLI(폴더 생성기)가 그대로 돈다.
dependencies {
    api(project(":agent"))
    implementation(libs.anthropic.java)
}
