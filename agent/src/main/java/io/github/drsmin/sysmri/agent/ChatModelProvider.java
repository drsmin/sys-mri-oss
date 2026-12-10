package io.github.drsmin.sysmri.agent;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.ServiceLoader;

/**
 * LLM 어댑터 발견 SPI(D-027). 구현 모듈이 {@code META-INF/services} 에 이름을 올리면 CLI {@code --llm <id>} 로 고른다.
 * 어댑터 모듈을 빼고 빌드하면(폐쇄망) 목록이 비고, 에이전트는 폴더 생성기로만 돈다.
 */
public interface ChatModelProvider {

  /** CLI 에서 고르는 이름(예 {@code anthropic}). */
  String id();

  /**
   * @param settings 어댑터 설정({@code model}·{@code effort}·{@code max-tokens} 등, 없으면 어댑터 기본값). 비밀값(키)은
   *     넣지 않는다 — 어댑터가 환경에서 읽는다
   */
  ChatModel create(Map<String, String> settings);

  /** 클래스패스에 있는 어댑터. */
  static List<ChatModelProvider> installed() {
    List<ChatModelProvider> out = new ArrayList<>();
    ServiceLoader.load(ChatModelProvider.class).forEach(out::add);
    return out;
  }

  /**
   * @throws IllegalArgumentException 그 이름의 어댑터가 없다(설치된 이름을 알려 준다)
   */
  static ChatModel open(String id, Map<String, String> settings) {
    List<ChatModelProvider> all = installed();
    return all.stream()
        .filter(p -> p.id().equals(id))
        .findFirst()
        .orElseThrow(
            () ->
                new IllegalArgumentException(
                    "LLM 어댑터 '"
                        + id
                        + "' 가 없다. 설치된 것: "
                        + (all.isEmpty()
                            ? "(없음 — 폐쇄망 빌드면 --generated 폴더 생성기를 쓴다)"
                            : all.stream().map(ChatModelProvider::id).toList())))
        .create(settings);
  }
}
