# OpenRewrite 검토 (FR-52, D-040)

**물음:** 원본을 OpenRewrite 로 먼저 기계 변환하면 현대화 에이전트(LLM)의 몫이 줄어드는가.

## 돌려 본 것 (2026-11-27)

벤치 `bank-core` 사본(원본 pom 의존성 그대로, `maven.compiler.release` 8)에 `rewrite-maven-plugin` 6.46.1 `dryRun`,
레시피 `rewrite-migrate-java` 3.42.1 의 `UpgradeToJava21` + `jakarta.JavaxMigrationToJakarta`. 결과 패치 211줄, 파일 11개:

| 바뀐 것 | 파일 | 에이전트에 쓸모 |
| --- | --- | --- |
| `javax.annotation`·`javax.servlet` → `jakarta.*`, web.xml 5.0, servlet-api → jakarta 5.0.0(scope 가 `provided`→`compile` 로 바뀜) | 게이트웨이·MCI 수신부·web.xml·pom | 없음 — 게이트웨이·채널은 옮기지 않는다(교살자). 게다가 Spring 4.3 은 그대로라 jakarta 로 바꾼 원본은 **빌드되지 않는다** |
| `new Long(x)` → `Long.valueOf(x)` | 이체 서비스·DAO | 작다 — LLM 이 새로 쓰는 코드라 원래 안 나온다 |
| `@Serial` 추가, `instanceof Map m` 패턴 | VO·예외·수신부 | 작다 — VO 는 record 로 새로 쓴다 |
| release 8 → 21 | pom | 원본 빌드 기준이 바뀌어 골든(원본 실행, D-026)과 어긋난다 |

**안 바뀐 것:** iBATIS 2 `SqlMapClient`·SQL Map XML, Spring XML 빈(setter 주입)·`tx:advice`, raw 타입(`Map`·`List`), 거래코드 게이트웨이.
에이전트가 실제로 하는 일(iBATIS → JdbcClient, XML 빈 → 생성자 주입 `@Service`, Map → record, 트랜잭션 선언 옮기기)은 레시피가 없다.

## 판단

- **지금은 에이전트 루프에 넣지 않는다.** 백엔드 거래 슬라이스는 새로 쓰므로 기계 변환이 줄여 주는 LLM 몫이 거의 없고, 원본을 바꾸면 차등 검증의
  기준(원본 그대로 실행)이 흔들린다.
- **쓸 자리는 "남는 쪽"이다:** 교살자로 한동안 남는 채널·게이트웨이·공통 모듈을 Boot 3 로 올릴 때. 다만 Spring 4 → 6 을 함께 올리는
  `org.openrewrite.java.spring.boot3.UpgradeSpringBoot_3_x`(`rewrite-spring`) 가 필요하고, XML 빈 구성은 손이 간다 — 별도 작업 단위.
- 공통 모듈(StringUtil·코드 상수)을 새 프로젝트로 **복사**할 때는 Java 21 레시피만(`UpgradeToJava21`) 돌리는 것이 안전하다(jakarta 대상 없음).

## 다시 돌리는 법

`rewrite-maven-plugin` 을 원본 pom 의 build 에 넣고(`activeRecipes` 위 둘, 의존성 `org.openrewrite.recipe:rewrite-migrate-java`)
`mvn -B org.openrewrite.maven:rewrite-maven-plugin:<버전>:dryRun` → `target/rewrite/rewrite.patch`. JDK 17+ 는 `source 1.6` 을 거부하니
`maven.compiler.release` 8 로 둔다. Maven Central 429 면 잠시 뒤 다시.
