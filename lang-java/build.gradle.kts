// Java 언어 플러그인: Java 소스·JSP·MyBatis/iBATIS XML 을 core 그래프로 바꾼다.
dependencies {
    api(project(":core"))
    implementation(libs.javaparser)
    // javaparser 가 끌어오는 Guava 33.3.1 의 CVE-2026-102554(D-136)
    constraints { implementation(libs.guava) { because("CVE-2026-102554") } }
    implementation(libs.jsqlparser)
    testImplementation(testFixtures(project(":core")))
}

// 벤치마크 정합성 테스트(BenchmarkFixtureTest)가 읽는다. 입력으로 선언해야 고친 뒤 다시 돈다.
tasks.named<Test>("test") {
    inputs.dir(rootProject.file("benchmark")).withPropertyName("benchmark")
}

// 채점 보고서만 다시 만든다: bash scripts/score-benchmark.sh (보고서 build/reports/benchmark/score.md)
tasks.register<Test>("benchmarkScore") {
    description = "벤치마크 정답셋 채점(AC-1). check 에서는 test 가 같은 테스트를 돈다."
    group = "verification"
    testClassesDirs = sourceSets["test"].output.classesDirs
    classpath = sourceSets["test"].runtimeClasspath
    useJUnitPlatform()
    filter { includeTestsMatching("*JavaBenchmarkScoreTest") }
    inputs.dir(rootProject.file("benchmark")).withPropertyName("benchmark")
    outputs.upToDateWhen { false }
}
