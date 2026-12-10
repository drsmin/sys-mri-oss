package io.github.drsmin.sysmri.core.query;

import java.util.Objects;

/**
 * 변경 하나(FR-100): 노드(메서드·파일·SQL·테이블) 또는 테이블의 컬럼.
 *
 * @param nodeId 바뀐 노드 id. 컬럼이면 테이블 노드
 * @param column 컬럼 이름(대문자). 노드 변경이면 null
 */
public record Change(String nodeId, String column) {

  public Change {
    Objects.requireNonNull(nodeId, "nodeId");
  }

  /**
   * 사람·도구 입력을 읽는다: {@code column:TB_ACCOUNT.BALANCE} → 컬럼, {@code method:<id>}·{@code node:<id>} →
   * 그 노드, 나머지는 노드 id 그대로({@code file:…}·{@code table:…}·{@code java:…}).
   */
  public static Change parse(String spec) {
    String s = spec.trim();
    if (s.startsWith("column:")) {
      String body = s.substring("column:".length());
      if (body.startsWith("table:")) {
        body = body.substring("table:".length());
      }
      int dot = body.lastIndexOf('.');
      if (dot <= 0 || dot == body.length() - 1) {
        throw new IllegalArgumentException("컬럼은 column:<테이블>.<컬럼> 형식: " + spec);
      }
      return new Change("table:" + body.substring(0, dot), body.substring(dot + 1));
    }
    for (String prefix : new String[] {"method:", "node:"}) {
      if (s.startsWith(prefix)) {
        return new Change(s.substring(prefix.length()), null);
      }
    }
    return new Change(s, null);
  }

  /** 입력 형식으로 되돌린 이름. */
  public String label() {
    return column == null
        ? nodeId
        : "column:" + nodeId.substring(nodeId.indexOf(':') + 1) + "." + column;
  }
}
