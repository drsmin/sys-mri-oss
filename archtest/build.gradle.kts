// 아키텍처 규칙만 담는 모듈. 모든 모듈의 클래스를 읽어 ArchUnit 으로 검사한다.
dependencies {
    testImplementation(project(":core"))
    testImplementation(project(":lang-java"))
    testImplementation(project(":lang-python"))
    testImplementation(project(":lang-js"))
    testImplementation(project(":lang-php"))
    testImplementation(project(":store-sqlite"))
    testImplementation(project(":mcp"))
    testImplementation(project(":web"))
    testImplementation(project(":agent"))
    testImplementation(project(":llm-anthropic"))
    testImplementation(project(":llm-openrouter"))
    testImplementation(project(":report-pdf"))
    testImplementation(project(":app"))
    testImplementation(libs.archunit)
}
