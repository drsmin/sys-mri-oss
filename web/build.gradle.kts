// 사람용 시각화: Spring Boot 3 REST API(core 질의만 감싼다, FR-45) + React/TS/Vite 화면(D-014·D-023).
// 프론트 빌드물은 jar 의 static/ 에 넣는다 — 실행 시 Node 가 필요 없다.
// Node 는 고정 버전을 내려받는다. 이미 설치된 node 를 쓰려면 -Psysmri.node.download=false (폐쇄망 빌드).
import com.github.gradle.node.npm.task.NpmTask

plugins {
    alias(libs.plugins.node.gradle)
}

dependencies {
    api(project(":core"))
    implementation(platform(libs.spring.boot.bom))
    // Boot 3.5 OSS 가 끝나 BOM 판이 멈췄다 — 보안판만 위로(D-136)
    implementation(platform(libs.jackson.bom))
    implementation(platform(libs.log4j.bom))
    constraints {
        listOf(libs.tomcat.embed.core, libs.tomcat.embed.el, libs.tomcat.embed.websocket).forEach {
            implementation(it) { because("Boot 3.5.16 BOM 의 Tomcat 10.1.55 CVE(D-136)") }
        }
    }
    implementation(libs.spring.boot.starter.web)
}

// @RequestParam 이 인자 이름을 읽게 한다.
tasks.withType<JavaCompile>().configureEach { options.compilerArgs.add("-parameters") }

node {
    version.set("22.12.0")
    download.set(providers.gradleProperty("sysmri.node.download").map { it.toBoolean() }.orElse(true))
    npmInstallCommand.set("ci")
    nodeProjectDir.set(file("frontend"))
}

val frontendInputs = listOf("src", "public", "index.html", "package.json", "package-lock.json", "tsconfig.json", "vite.config.ts")

val frontendTest = tasks.register<NpmTask>("frontendTest") {
    description = "프론트 단위 테스트(vitest)·타입 검사"
    group = "verification"
    dependsOn(tasks.named("npmInstall"))
    args.set(listOf("run", "test"))
    inputs.files(frontendInputs.map { "frontend/$it" })
    outputs.file(layout.buildDirectory.file("frontend-test.ok"))
    doLast { layout.buildDirectory.file("frontend-test.ok").get().asFile.writeText("ok\n") }
}

val frontendBuild = tasks.register<NpmTask>("frontendBuild") {
    description = "React 화면을 빌드해 frontend/dist 에 둔다"
    group = "build"
    dependsOn(tasks.named("npmInstall"))
    args.set(listOf("run", "build"))
    inputs.files(frontendInputs.map { "frontend/$it" })
    outputs.dir("frontend/dist")
}

tasks.named<ProcessResources>("processResources") {
    from(frontendBuild) { into("static") }
}

tasks.named("check") { dependsOn(frontendTest) }
