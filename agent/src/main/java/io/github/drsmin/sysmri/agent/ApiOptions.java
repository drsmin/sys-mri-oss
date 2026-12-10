package io.github.drsmin.sysmri.agent;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * REST API 현대화(D-095) 실행 설정.
 *
 * @param entry API 진입점 id({@code api:/a/b}). null 이면 현대화 순서대로 다룰 수 있는 첫 API
 * @param out 결과 폴더
 * @param legacyClasspath 원본(Boot 2·MyBatis 3·lombok…) 라이브러리 — {@code :agent:harnessClasspath} 의
 *     {@code api-legacy.cp} 또는 원본 pom 을 푼 목록
 * @param targetClasspath 새 코드(Boot 3·spring-test) 라이브러리 — {@code api-target.cp}
 * @param junitClasspath 특성 테스트를 돌릴 JUnit 콘솔 런처(비면 테스트를 쓰기만 한다)
 * @param schema 검증 DB 스키마(H2 MySQL 모드). null 이면 모듈·분석 루트의 {@code db/schema.sql}
 * @param seed 시드. null 이면 스키마 옆 {@code seed.sql}(있을 때만)
 * @param cases 업무 케이스 JSON. null 이면 스키마 옆 {@code cases/<slug>.json}(있을 때만)
 * @param targetPackage 새 코드 base 패키지. null 이면 {@code <원본 앞 두 단계>.modern.<slug>}
 * @param maxAttempts 생성 시도 상한
 * @param legacyProperties 원본 {@code @Value} 자리표시자 값(실행 환경 설정)
 */
public record ApiOptions(
    String entry,
    Path out,
    List<Path> legacyClasspath,
    List<Path> targetClasspath,
    List<Path> junitClasspath,
    Path schema,
    Path seed,
    Path cases,
    String targetPackage,
    int maxAttempts,
    Map<String, String> legacyProperties) {

  public ApiOptions {
    legacyClasspath = List.copyOf(legacyClasspath);
    targetClasspath = List.copyOf(targetClasspath);
    junitClasspath = junitClasspath == null ? List.of() : List.copyOf(junitClasspath);
    legacyProperties = legacyProperties == null ? Map.of() : Map.copyOf(legacyProperties);
    if (maxAttempts < 1) {
      throw new IllegalArgumentException("maxAttempts 는 1 이상: " + maxAttempts);
    }
  }
}
