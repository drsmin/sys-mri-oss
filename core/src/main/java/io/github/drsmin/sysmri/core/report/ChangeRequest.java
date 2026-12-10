package io.github.drsmin.sysmri.core.report;

import io.github.drsmin.sysmri.core.query.Change;
import java.util.List;

/**
 * 변경요청 하나(FR-100)와 그것을 풀어 낸 그래프 변경. 사람이 적은 형식(컬럼·테이블·메서드·URL·거래코드·파일)이나 Git diff 의 파일 하나가 들어오고, 그래프
 * 노드 변경 여러 개가 나온다. 풀지 못하면 {@code changes} 가 비고 {@code note} 에 까닭이 있다(추적 불가 경고).
 *
 * @param spec 입력 그대로
 * @param kind 종류
 * @param changes 풀어 낸 변경(비면 추적 불가)
 * @param note 어떻게 풀었나 / 왜 못 풀었나
 */
public record ChangeRequest(String spec, Kind kind, List<Change> changes, String note) {

  public ChangeRequest {
    changes = List.copyOf(changes);
  }

  /** 변경요청 종류. */
  public enum Kind {
    COLUMN("컬럼"),
    TABLE("테이블"),
    METHOD("메서드"),
    URL("URL"),
    TRANSACTION("거래코드"),
    FILE("파일"),
    DIFF("Git diff"),
    NODE("노드");

    private final String label;

    Kind(String label) {
      this.label = label;
    }

    public String label() {
      return label;
    }
  }

  public boolean resolved() {
    return !changes.isEmpty();
  }
}
