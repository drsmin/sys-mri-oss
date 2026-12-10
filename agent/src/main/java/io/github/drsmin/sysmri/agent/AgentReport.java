package io.github.drsmin.sysmri.agent;

import java.nio.file.Path;
import java.util.List;

/**
 * 에이전트 실행 결과.
 *
 * @param status 통과·실패·생성기가 더 내지 않음
 * @param slice 다룬 거래
 * @param score 난이도 총점(D-025)
 * @param quickWin 빠른 성과 후보였나
 * @param cases 특성 케이스 수
 * @param attempts 시도별 결과(순서대로)
 * @param generator 생성기 이름
 * @param out 산출물 폴더
 * @param tests 통과한 코드에 넣은 JUnit 특성 테스트와 그 실행 결과(D-035). 통과하지 못했으면 null
 * @param build 통과한 코드에 쓴 빌드 파일(D-037). 통과하지 못했으면 null
 * @param buildCheck 생성 폴더에서 돌린 빌드 확인(D-039). 요청하지 않았거나 통과하지 못했으면 null
 */
public record AgentReport(
    Status status,
    TransactionSlice slice,
    int score,
    boolean quickWin,
    int cases,
    List<Attempt> attempts,
    String generator,
    Path out,
    CharacterizationTests.Result tests,
    ProjectBuild.Written build,
    BuildCheck.Result buildCheck) {

  public AgentReport {
    attempts = List.copyOf(attempts);
  }

  /** 최종 상태. */
  public enum Status {
    /** 어느 시도가 모든 특성 케이스에서 원본과 같았다. */
    PASSED,
    /** 상한까지 시도했지만 통과하지 못했다. */
    FAILED,
    /** 통과 전에 생성기가 더 낼 코드가 없다고 했다. */
    NO_MORE_CODE
  }

  /**
   * 시도 하나.
   *
   * @param number 시도 번호
   * @param compiled 컴파일 성공
   * @param passed 원본과 같은 케이스 수
   * @param failedCases 다른 케이스 id
   * @param feedback 다음 시도에 넘긴 피드백(통과면 빈 문자열)
   */
  public record Attempt(
      int number, boolean compiled, int passed, List<String> failedCases, String feedback) {

    public Attempt {
      failedCases = List.copyOf(failedCases);
    }
  }

  /** 통과한 시도. 없으면 null. */
  public Attempt passedAttempt() {
    return status == Status.PASSED ? attempts.get(attempts.size() - 1) : null;
  }
}
