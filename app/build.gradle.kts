// 조립 모듈: 언어 플러그인을 ServiceLoader 로 찾아 소비자(mcp·web·cli)에 연결한다.
// CLI: ./gradlew :app:installDist → app/build/install/sysmri/bin/sysmri (FR-60·63)
plugins {
    application
}

application {
    mainClass.set("io.github.drsmin.sysmri.app.cli.SysmriCli")
    applicationName = "sysmri"
}

dependencies {
    implementation(project(":core"))
    implementation(project(":mcp"))
    implementation(project(":web"))
    implementation(project(":agent"))
    runtimeOnly(project(":lang-java"))
    runtimeOnly(project(":lang-python"))
    runtimeOnly(project(":lang-js"))
    runtimeOnly(project(":lang-php"))
    runtimeOnly(project(":store-sqlite"))
    // LLM 생성기 어댑터(D-027). 폐쇄망 배포는 이 줄을 빼도 modernize --generated 는 그대로 돈다.
    // 내부망 반입본(-Psysmri.offline=true, D-133)은 뺀다 — 외부 API 전용이고 jar 가 반입본의 절반(약 50MB)이다.
    if (!providers.gradleProperty("sysmri.offline").map { it.toBoolean() }.getOrElse(false)) {
        runtimeOnly(project(":llm-anthropic"))
    }
    runtimeOnly(project(":llm-openrouter"))
    // 결과서 PDF 어댑터(D-063). 빼면 sysmri mri-report 는 html·xlsx·md 만 낸다.
    runtimeOnly(project(":report-pdf"))
    // LLM 개선 SQL 의 결과 비교 시험 DB(D-104). 빼면 sql-tuning --llm 은 비교를 "확인 못함" 으로 남긴다.
    runtimeOnly("com.h2database:h2:2.3.232")
    testImplementation(testFixtures(project(":core")))
}
