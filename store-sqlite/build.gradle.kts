// 경량 저장소: SQLite 파일 하나 + FTS5 전문검색(D-010). core 의 GraphStore SPI 구현이고,
// app 이 runtimeOnly 로 넣는다. 소비자(mcp·web)는 이 모듈을 모른다.
dependencies {
    api(project(":core"))
    implementation(libs.sqlite.jdbc)
    testImplementation(testFixtures(project(":core")))
}
