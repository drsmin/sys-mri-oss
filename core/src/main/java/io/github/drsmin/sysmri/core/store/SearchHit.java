package io.github.drsmin.sysmri.core.store;

import io.github.drsmin.sysmri.core.model.CodeNode;
import java.util.Objects;

/**
 * 전문검색 한 건. 노드와, 어느 필드에서 맞았는지({@link SearchFields}).
 *
 * @param node 맞은 노드(location 으로 원문에 돌아간다)
 * @param field 맞은 필드 이름(예 {@code name}, {@code text.sql})
 */
public record SearchHit(CodeNode node, String field) {

  public SearchHit {
    Objects.requireNonNull(node, "node");
    Objects.requireNonNull(field, "field");
  }
}
