package io.github.drsmin.sysmri.core.model;

import java.util.Map;
import java.util.Objects;

/**
 * 그래프 노드.
 *
 * @param id 저장소 안에서 유일하고 실행마다 같은 값(예: {@code java:com.bank.AccountService#transfer})
 * @param kind 언어 독립 종류
 * @param language 노드를 만든 언어 플러그인 id(예: {@code java}, {@code sql})
 * @param name 사람이 읽는 이름
 * @param location 원본 위치(파일:줄). LLM 이 원문을 다시 찾아갈 수 있게 반드시 채운다
 * @param attributes 언어별 추가 정보. 키는 소문자 점 표기
 */
public record CodeNode(
    String id,
    NodeKind kind,
    String language,
    String name,
    String location,
    Map<String, String> attributes) {

  public CodeNode {
    Objects.requireNonNull(id, "id");
    Objects.requireNonNull(kind, "kind");
    Objects.requireNonNull(language, "language");
    Objects.requireNonNull(name, "name");
    Objects.requireNonNull(location, "location");
    attributes = Map.copyOf(attributes);
  }
}
