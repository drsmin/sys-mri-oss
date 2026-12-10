package io.github.drsmin.sysmri.agent.sqlfix;

/**
 * 개선 SQL 이 원래 SQL 과 같은 결과를 내는지 시험 DB(H2)에서 본 결과(D-104). 시험 DB 는 DDL·시드와 지어낸 행이라 <b>같음도 증명이 아니다</b>
 * — 다름·실패를 걸러 내는 그물이다.
 *
 * @param status 결과
 * @param detail 사람이 읽을 한 줄(비교한 회수·행 수·다른 곳)
 * @param runs 돌린 회수(바인드 값 묶음 수)
 * @param rows 원래 SQL 이 낸 행(변경문은 바뀐 행) 합계
 */
public record SqlCheck(Status status, String detail, int runs, long rows) {

  /** 결과 종류. */
  public enum Status {
    /** 모든 회차에서 결과가 같고 비교한 행이 있다. */
    SAME("같음"),
    /** 같지만 비교한 행이 0이라 약하다. */
    WEAK("같음(빈 결과만)"),
    /** 결과가 다르다. */
    DIFFERENT("다름"),
    /** 개선 SQL 이 시험 DB 에서 돌지 않는다(원래 SQL 은 돈다). */
    FAILED("개선 SQL 오류"),
    /** 개선 SQL 이 원래와 같은 문장이다(인덱스만 제안) — 견줄 것이 없다. */
    UNCHANGED("SQL 그대로"),
    /** 확인하지 못했다(시험 DB 없음·원래 SQL 도 안 돎·문자열 치환 등). */
    SKIPPED("확인 못함");

    private final String label;

    Status(String label) {
      this.label = label;
    }

    public String label() {
      return label;
    }
  }

  static SqlCheck skipped(String why) {
    return new SqlCheck(Status.SKIPPED, why, 0, 0);
  }

  /** 다시 써 달라고 할 만한가(다름·오류). */
  public boolean retry() {
    return status == Status.DIFFERENT || status == Status.FAILED;
  }

  /** 표에 싣는 한 줄. */
  public String label() {
    return status.label() + (detail.isEmpty() ? "" : " — " + detail);
  }
}
