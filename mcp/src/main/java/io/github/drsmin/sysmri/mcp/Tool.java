package io.github.drsmin.sysmri.mcp;

import java.util.Map;
import java.util.Objects;

/**
 * MCP 도구 하나. 설명문은 LLM 이 고를 수 있게 "언제 쓰는지"를 적는다(FR-47).
 *
 * @param name 도구 이름(snake_case)
 * @param description 무엇을 · 언제 · 다음에 무엇을
 * @param inputSchema JSON Schema(object)
 * @param handler 인자 → 결과(JSON 으로 쓸 Map). 입력 오류는 {@link IllegalArgumentException}
 */
public record Tool(
    String name, String description, Map<String, Object> inputSchema, Handler handler) {

  public Tool {
    Objects.requireNonNull(name, "name");
    Objects.requireNonNull(description, "description");
    Objects.requireNonNull(handler, "handler");
    inputSchema = Map.copyOf(inputSchema);
  }

  /** 도구 실행. */
  @FunctionalInterface
  public interface Handler {
    Map<String, Object> call(ToolArgs args);
  }
}
