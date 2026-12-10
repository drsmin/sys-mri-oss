// JavaScript·TypeScript 언어 플러그인(D-111): React·Next.js 앱을 core 그래프로 바꾼다.
// 파서는 손으로 쓴 토크나이저(JSX·템플릿 문자열 포함) — 외부 Node 설치 없이 폐쇄망에서 돈다.
dependencies {
    api(project(":core"))
    implementation(libs.jsqlparser)
    testImplementation(testFixtures(project(":core")))
}
