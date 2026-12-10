// Python 언어 플러그인(D-107): .py·의존성 파일을 core 그래프로 바꾼다. 파서는 손으로 쓴 토크나이저(외부 Python 설치 없이 폐쇄망에서 돈다).
dependencies {
    api(project(":core"))
    implementation(libs.jsqlparser)
    testImplementation(testFixtures(project(":core")))
}
