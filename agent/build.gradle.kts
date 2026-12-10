// 현대화 에이전트(FR-50~52, D-026): 거래 하나를 골라 분석 묶음 → 브리프 → 새 코드 생성 → 컴파일 → 원본과 차등 검증 → 수정 루프.
// core 만 안다. 원본(레거시)·새 코드를 돌릴 라이브러리는 실행 때 클래스패스로 받아 별도 클래스로더에서 돌린다 —
// 그래서 Spring 4·iBATIS 2 와 Spring Boot 3 이 이 모듈의 의존성에 섞이지 않는다.
dependencies {
    api(project(":core"))
    testRuntimeOnly(project(":lang-java"))
    // LLM 개선 SQL 결과 비교(D-104)는 JDBC 만 쓴다 — H2 드라이버는 실행 때(app) 싣는다
    testRuntimeOnly("com.h2database:h2:2.3.232")
}

// 차등 검증 하네스 클래스패스. 원본은 벤치마크 bank-core/pom.xml 의 선언을 그대로 옮기고(H2 는 검증용 DB),
// 새 코드는 web 모듈과 같은 Spring Boot BOM 을 쓴다. CLI 용 목록은 :agent:harnessClasspath 가 파일로 쓴다.
val legacyHarness: Configuration by configurations.creating { isCanBeConsumed = false }
val targetHarness: Configuration by configurations.creating { isCanBeConsumed = false }
// MCI HTTP 채널이 응답을 역직렬화하는 클래스패스(D-031) = 벤치마크 bank-channel/pom.xml 선언 그대로
val channelHarness: Configuration by configurations.creating { isCanBeConsumed = false }
// 생성 프로젝트에 넣는 JUnit 특성 테스트(D-035)를 컴파일·실행하는 JUnit 콘솔 런처
val junitHarness: Configuration by configurations.creating { isCanBeConsumed = false }
// 사람이 짠 TO-BE 에 넣는 AS-IS 기준 테스트(D-096)를 돌리는 Boot 3 테스트 라이브러리(spring-boot-starter-test: @SpringBootTest·MockMvc)
val tobeTestHarness: Configuration by configurations.creating {
    isCanBeConsumed = false
    extendsFrom(targetHarness)
}
// 화면 없는 REST 백엔드 API 현대화(D-095): 원본 = Spring Boot 2.2 + MyBatis 3 관행(Boot 2.2.2 BOM 이 고르는 버전 그대로 적었다),
// 새 코드 = targetHarness + MockMvc(spring-test). 원본은 Boot 자동 구성 없이 MockMvc 로 핸들러를 부른다.
val apiLegacyHarness: Configuration by configurations.creating { isCanBeConsumed = false }
val apiTargetHarness: Configuration by configurations.creating {
    isCanBeConsumed = false
    extendsFrom(targetHarness)
}

dependencies {
    legacyHarness("org.springframework:spring-webmvc:4.3.30.RELEASE")
    legacyHarness("org.springframework:spring-jdbc:4.3.30.RELEASE")
    legacyHarness("org.springframework:spring-aspects:4.3.30.RELEASE")
    legacyHarness("org.apache.ibatis:ibatis-sqlmap:2.3.4.726")
    legacyHarness("commons-dbcp:commons-dbcp:1.4")
    legacyHarness("javax.servlet:servlet-api:2.5")
    legacyHarness("com.h2database:h2:2.3.232")
    channelHarness("org.springframework:spring-webmvc:4.3.30.RELEASE")
    channelHarness("com.fasterxml.jackson.core:jackson-databind:2.6.7")
    channelHarness("javax.servlet:jstl:1.2")
    channelHarness("javax.servlet:servlet-api:2.5")
    targetHarness(platform(libs.spring.boot.bom))
    targetHarness(libs.spring.boot.starter.web)
    targetHarness("org.springframework.boot:spring-boot-starter-jdbc")
    targetHarness("com.h2database:h2")
    apiLegacyHarness("org.springframework:spring-webmvc:5.2.2.RELEASE")
    apiLegacyHarness("org.springframework:spring-jdbc:5.2.2.RELEASE")
    apiLegacyHarness("org.springframework:spring-test:5.2.2.RELEASE")
    apiLegacyHarness("org.springframework.boot:spring-boot-autoconfigure:2.2.2.RELEASE")
    apiLegacyHarness("org.aspectj:aspectjweaver:1.9.5")
    apiLegacyHarness("org.mybatis:mybatis:3.5.3")
    apiLegacyHarness("org.mybatis:mybatis-spring:2.0.3")
    apiLegacyHarness("com.fasterxml.jackson.core:jackson-databind:2.10.1")
    apiLegacyHarness("javax.servlet:javax.servlet-api:4.0.1")
    apiLegacyHarness("javax.annotation:javax.annotation-api:1.3.2")
    apiLegacyHarness("org.yaml:snakeyaml:1.25")
    apiLegacyHarness("org.slf4j:slf4j-api:1.7.29")
    // 원본 컴파일 때 @Getter·@Slf4j 를 푸는 주석 처리기(JDK 21 에서 도는 판)
    apiLegacyHarness("org.projectlombok:lombok:1.18.36")
    apiLegacyHarness("com.h2database:h2:2.3.232")
    apiTargetHarness("org.springframework:spring-test")
    // Spring Boot 3.5.16 BOM 의 JUnit 5.12.2 와 짝(콘솔 런처는 BOM 이 관리하지 않는다)
    junitHarness("org.junit.platform:junit-platform-console-standalone:1.12.2")
    // 지금(AS-IS) 모듈에 넣는 회귀 테스트(D-098)는 레거시 관행대로 JUnit 4 일 수 있다 — 콘솔 런처의 vintage 엔진이 돌린다
    junitHarness("junit:junit:4.13.2")
    tobeTestHarness("org.springframework.boot:spring-boot-starter-test")
}

class HarnessPaths(
    @get:org.gradle.api.tasks.Classpath val legacy: FileCollection,
    @get:org.gradle.api.tasks.Classpath val target: FileCollection,
    @get:org.gradle.api.tasks.Classpath val channel: FileCollection,
    @get:org.gradle.api.tasks.Classpath val junit: FileCollection,
    @get:org.gradle.api.tasks.Classpath val apiLegacy: FileCollection,
    @get:org.gradle.api.tasks.Classpath val apiTarget: FileCollection,
    @get:org.gradle.api.tasks.Classpath val tobeTest: FileCollection,
) : CommandLineArgumentProvider {
    override fun asArguments() =
        listOf(
            "-Dsysmri.legacy.cp=${legacy.asPath}",
            "-Dsysmri.target.cp=${target.asPath}",
            "-Dsysmri.channel.cp=${channel.asPath}",
            "-Dsysmri.junit.cp=${junit.asPath}",
            "-Dsysmri.api.legacy.cp=${apiLegacy.asPath}",
            "-Dsysmri.api.target.cp=${apiTarget.asPath}",
            "-Dsysmri.tobe.test.cp=${tobeTest.asPath}",
        )
}

tasks.named<Test>("test") {
    jvmArgumentProviders.add(HarnessPaths(legacyHarness, targetHarness, channelHarness, junitHarness, apiLegacyHarness, apiTargetHarness, tobeTestHarness))
    inputs.dir(rootProject.file("benchmark")).withPropertyName("benchmark")
    // 벤치 거래마다 원본·새 코드 Spring 컨텍스트를 별도 클래스로더로 띄운다 — 기본 512m 로는 거래 여럿을 모으는 테스트(D-043)까지 못 버틴다.
    // 거래 넷을 모으는 벤치 테스트가 늘어(D-050·051) 한 JVM 에 1g 로는 모자랐다 → 벤치 클래스 몇 개마다 새 JVM 으로
    maxHeapSize = "1536m"
    forkEvery = 8
}

tasks.register("harnessClasspath") {
    description = "CLI sysmri modernize 의 --legacy-cp·--target-cp·--channel-cp·--junit-cp 로 넘길 클래스패스 파일을 쓴다(build/harness/*.cp, API 현대화는 api-*.cp, TO-BE 검증 테스트는 tobe-test.cp)"
    group = "build"
    val out = layout.buildDirectory.dir("harness")
    inputs.files(legacyHarness, targetHarness, channelHarness, junitHarness, apiLegacyHarness, apiTargetHarness, tobeTestHarness)
    outputs.dir(out)
    doLast {
        val dir = out.get().asFile
        dir.mkdirs()
        dir.resolve("legacy.cp").writeText(legacyHarness.asPath)
        dir.resolve("target.cp").writeText(targetHarness.asPath)
        dir.resolve("channel.cp").writeText(channelHarness.asPath)
        dir.resolve("junit.cp").writeText(junitHarness.asPath)
        dir.resolve("api-legacy.cp").writeText(apiLegacyHarness.asPath)
        dir.resolve("api-target.cp").writeText(apiTargetHarness.asPath)
        dir.resolve("tobe-test.cp").writeText(tobeTestHarness.asPath)
    }
}

// 생성 프로젝트의 JUnit 특성 테스트(D-035)가 쓰는 비교 정규화 원문. 사본을 따로 두지 않고 에이전트 소스를 그대로 싣는다 —
// 하네스와 테스트가 같은 규칙(숫자·null·실행 시각 가림·테이블 차이)으로 비교한다.
tasks.named<ProcessResources>("processResources") {
    from("src/main/java/io/github/drsmin/sysmri/agent") {
        include("Canonical.java", "DbState.java", "TimeText.java", "AgentJson.java", "JsonText.java", "ToBeMapping.java")
        into("io/github/drsmin/sysmri/agent/kit")
        rename { "$it.txt" }
    }
}
