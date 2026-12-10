package io.github.drsmin.sysmri.core.store;

import io.github.drsmin.sysmri.core.model.CodeNode;
import java.util.Map;
import java.util.TreeMap;

/**
 * 전문검색(FR-28)에 넣는 필드 규칙. 모든 저장소 구현이 이 규칙을 그대로 쓴다 — 그래야 계약 테스트가 같은 답을 기대할 수 있다.
 *
 * <ul>
 *   <li>{@code id}, {@code name} — 모든 노드
 *   <li>{@code text.*} attributes — 언어 플러그인이 검색용 본문을 넣는 자리(예 {@code text.sql} SQL 본문, {@code
 *       text.literals} 문자열 리터럴, {@code text.comment} 주석)
 * </ul>
 *
 * <p>검색어는 공백으로 나눈 낱말이고, 모든 낱말이 <b>한 필드 안에</b> 부분 문자열로(대소문자 무시) 들어 있으면 맞는다. 이름 중간의 {@code Transfer}
 * 도, 한국어 낱말도 찾는다.
 */
public final class SearchFields {

  /** 검색 본문 attributes 의 접두어. */
  public static final String TEXT_PREFIX = "text.";

  private SearchFields() {}

  /** 노드의 검색 필드 이름 → 값. 필드 이름 순. */
  public static Map<String, String> of(CodeNode node) {
    Map<String, String> fields = new TreeMap<>();
    fields.put("id", node.id());
    fields.put("name", node.name());
    node.attributes()
        .forEach(
            (k, v) -> {
              if (k.startsWith(TEXT_PREFIX)) {
                fields.put(k, v);
              }
            });
    return fields;
  }
}
