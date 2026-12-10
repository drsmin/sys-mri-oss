package io.github.drsmin.sysmri.agent;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * 에이전트 실행 옵션.
 *
 * @param entry 현대화할 진입점 id. null 이면 난이도 순서에서 "빠른 성과" 후보 중 다룰 수 있는 첫 거래(FR-113)
 * @param out 산출물 폴더(브리프·특성 케이스·시도별 코드·보고서)
 * @param legacyClasspath 원본 실행 라이브러리(원본 빌드 선언과 같게 + H2)
 * @param targetClasspath 새 코드 실행 라이브러리(Spring Boot 3 + H2)
 * @param seed 시드 데이터 스크립트. null 이면 테이블 선언 스크립트 옆 {@code seed.sql}
 * @param targetPackage 새 코드 base 패키지. null 이면 원본 최상위 두 단계 + {@code .modern.} + 거래코드 소문자
 * @param maxAttempts 생성 → 검증 시도 상한(FR-51: 3)
 * @param txCode 화면이 거래코드 여럿을 부를 때 고를 거래코드. null 이면 하나뿐일 때 그것
 * @param cases 사람이 쓴 업무 케이스 파일({@link CaseFile}). null 이면 테이블 선언 스크립트 옆 {@code cases/<거래코드>.tsv} 가
 *     있으면 그것
 * @param legacyProperties 원본 빈 구성의 자리표시자 값(실행 환경 설정, 예 {@code notice.sender=smsNoticeSender})
 * @param channelClasspath MCI HTTP 채널 라이브러리(채널 빌드 선언과 같게, D-031). 비면 채널 클래스 판정은 근사(D-030)
 * @param junitClasspath JUnit 콘솔 런처(D-035). 주면 통과한 생성 프로젝트에 넣은 특성 테스트를 컴파일·실행해 본다. 비면 쓰기만 한다
 * @param portRules 외부 연동 포트 판정 덮어쓰기(D-039): 인터페이스 이름(단순 이름 또는 FQCN) → true 면 포트, false 면 업무 로직. 자동
 *     판정(D-034·036)이 틀린 곳만 적는다
 * @param buildCheck 통과한 생성 프로젝트에서 돌릴 빌드 명령(D-039, 예 {@code mvn -B test}). 비면 돌리지 않는다
 * @param settings 시스템 공통 에이전트 설정 파일(D-041: 포트 판정·원본 자리표시자 값). null 이면 테이블 선언 스크립트 옆 {@value
 *     AgentSettings#FILE_NAME}(있을 때만). 명령행 값({@code portRules}·{@code legacyProperties})이 앞선다
 */
public record AgentOptions(
    String entry,
    Path out,
    List<Path> legacyClasspath,
    List<Path> targetClasspath,
    Path seed,
    String targetPackage,
    int maxAttempts,
    String txCode,
    Path cases,
    Map<String, String> legacyProperties,
    List<Path> channelClasspath,
    List<Path> junitClasspath,
    Map<String, Boolean> portRules,
    List<String> buildCheck,
    AgentSettings settings) {

  /** FR-51 의 수정 루프 상한. */
  public static final int DEFAULT_MAX_ATTEMPTS = 3;

  public AgentOptions {
    legacyClasspath = List.copyOf(legacyClasspath);
    legacyProperties = Map.copyOf(legacyProperties);
    targetClasspath = List.copyOf(targetClasspath);
    channelClasspath = channelClasspath == null ? List.of() : List.copyOf(channelClasspath);
    junitClasspath = junitClasspath == null ? List.of() : List.copyOf(junitClasspath);
    portRules = portRules == null ? Map.of() : Map.copyOf(portRules);
    buildCheck = buildCheck == null ? List.of() : List.copyOf(buildCheck);
    if (maxAttempts < 1) {
      throw new IllegalArgumentException("maxAttempts 는 1 이상: " + maxAttempts);
    }
  }

  /** 설정 파일을 반영한 옵션(실행 때 한 번): 자리표시자 값은 파일 위에 명령행을 겹치고, 파일의 포트 판정은 {@link #settings} 에 남긴다. */
  AgentOptions withSettings(AgentSettings s) {
    return new AgentOptions(
        entry,
        out,
        legacyClasspath,
        targetClasspath,
        seed,
        targetPackage,
        maxAttempts,
        txCode,
        cases,
        s.legacyWith(legacyProperties),
        channelClasspath,
        junitClasspath,
        portRules,
        buildCheck,
        s);
  }

  /** 설정 파일(없으면 {@link AgentSettings#NONE}). */
  AgentSettings settingsOrNone() {
    return settings == null ? AgentSettings.NONE : settings;
  }
}
