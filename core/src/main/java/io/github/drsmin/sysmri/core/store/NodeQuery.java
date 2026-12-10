package io.github.drsmin.sysmri.core.store;

import io.github.drsmin.sysmri.core.model.NodeKind;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 조건 검색(FR-29). 모든 조건은 AND, 빈 조건은 "제한 없음". 결과는 노드 id 순.
 *
 * @param kinds 노드 종류 중 하나
 * @param languages 언어 플러그인 id 중 하나
 * @param locationPrefix {@code location} 이 이것으로 시작(파일 경로 필터). null 이면 제한 없음
 * @param attributes 키 = 값이 모두 일치(예 {@code sql.type=UPDATE})
 * @param limit 최대 개수(1 이상)
 */
public record NodeQuery(
    Set<NodeKind> kinds,
    Set<String> languages,
    String locationPrefix,
    Map<String, String> attributes,
    int limit) {

  /** 상한 기본값. */
  public static final int DEFAULT_LIMIT = 100;

  public NodeQuery {
    kinds = Set.copyOf(kinds);
    languages = Set.copyOf(languages);
    attributes = Map.copyOf(attributes);
    if (limit < 1) {
      throw new IllegalArgumentException("limit 은 1 이상: " + limit);
    }
  }

  /** 조건 없는 질의. */
  public static NodeQuery all() {
    return new NodeQuery(Set.of(), Set.of(), null, Map.of(), DEFAULT_LIMIT);
  }

  public NodeQuery withKinds(NodeKind... value) {
    return new NodeQuery(Set.of(value), languages, locationPrefix, attributes, limit);
  }

  public NodeQuery withLanguages(String... value) {
    return new NodeQuery(kinds, Set.of(value), locationPrefix, attributes, limit);
  }

  public NodeQuery withLocationPrefix(String value) {
    return new NodeQuery(kinds, languages, Objects.requireNonNull(value), attributes, limit);
  }

  public NodeQuery withAttributes(Map<String, String> value) {
    return new NodeQuery(kinds, languages, locationPrefix, value, limit);
  }

  public NodeQuery withLimit(int value) {
    return new NodeQuery(kinds, languages, locationPrefix, attributes, value);
  }
}
