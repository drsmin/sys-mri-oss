// 언어 독립 코어: 코드 그래프 스키마(노드·엣지), 언어 플러그인 SPI, 저장소 SPI, 영향도 질의.
// 외부 라이브러리에 기대지 않는다 — 어떤 언어·소비자도 이 모듈만 알면 된다.
// testFixtures = 모든 store 구현이 상속하는 저장소 계약 테스트(FR-78)와 예제 그래프.
plugins {
    `java-test-fixtures`
}

dependencies {
    testFixturesApi(platform(libs.junit.bom))
    testFixturesApi(libs.junit.jupiter)
    testFixturesApi(libs.assertj)
}
