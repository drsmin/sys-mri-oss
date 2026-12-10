package io.github.drsmin.sysmri.mcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** 프로토콜(JSON-RPC·MCP 수명주기)과 응답 상한. 그래프 없는 가짜 도구로 본다. */
class McpServerTest {

  private final PrintStream log =
      new PrintStream(new ByteArrayOutputStream(), true, StandardCharsets.UTF_8);

  private static final Tool ECHO =
      new Tool(
          "echo",
          "인자를 그대로 돌려준다",
          Map.of("type", "object"),
          a -> {
            if (!a.has("text")) {
              throw new IllegalArgumentException("text 가 필요하다");
            }
            return Map.of("text", a.string("text"));
          });

  private static final Tool BIG =
      new Tool(
          "big",
          "큰 목록",
          Map.of("type", "object"),
          a -> {
            List<Object> items = new ArrayList<>();
            for (int i = 0; i < 1000; i++) {
              items.add(Map.of("id", "node-" + i, "location", "src/File" + i + ".java:" + i));
            }
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("truncated", false);
            m.put("items", items);
            return m;
          });

  private final McpServer server =
      new McpServer(List.of(ECHO, BIG), new ResponseBudget(2_000), "안내", "0.0.1");

  @SuppressWarnings("unchecked")
  private Map<String, Object> send(String line) {
    return (Map<String, Object>) Json.parse(server.handle(line, log));
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> result(Map<String, Object> reply) {
    return (Map<String, Object>) reply.get("result");
  }

  @SuppressWarnings("unchecked")
  private static String text(Map<String, Object> reply) {
    List<Map<String, Object>> c = (List<Map<String, Object>>) result(reply).get("content");
    return (String) c.get(0).get("text");
  }

  @Test
  void initialize_는_청한_버전을_알면_그대로_모르면_최신으로_답한다() {
    var known =
        send(
            "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":{\"protocolVersion\":\"2024-11-05\"}}");
    assertThat(result(known).get("protocolVersion")).isEqualTo("2024-11-05");
    assertThat(result(known).get("instructions")).isEqualTo("안내");
    var unknown =
        send(
            "{\"jsonrpc\":\"2.0\",\"id\":\"a\",\"method\":\"initialize\",\"params\":{\"protocolVersion\":\"1999-01-01\"}}");
    assertThat(unknown.get("id")).isEqualTo("a");
    assertThat(result(unknown).get("protocolVersion"))
        .isEqualTo(McpServer.PROTOCOL_VERSIONS.get(0));
  }

  @Test
  void 알림과_응답에는_답하지_않는다() {
    assertThat(server.handle("{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}", log))
        .isNull();
    assertThat(server.handle("{\"jsonrpc\":\"2.0\",\"id\":5,\"result\":{}}", log)).isNull();
  }

  @Test
  void 프로토콜_오류는_JSON_RPC_오류_코드로() {
    assertThat(send("{not json").get("error")).asString().contains("-32700");
    assertThat(send("[1,2]").get("error")).asString().contains("-32600");
    assertThat(send("{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"resources/list\"}").get("error"))
        .asString()
        .contains("-32601");
    assertThat(
            send("{\"jsonrpc\":\"2.0\",\"id\":3,\"method\":\"tools/call\",\"params\":{\"name\":\"nope\"}}")
                .get("error"))
        .asString()
        .contains("-32602", "echo");
  }

  @Test
  void 도구_목록은_읽기_전용_표시와_스키마를_준다() {
    var r = send("{\"jsonrpc\":\"2.0\",\"id\":4,\"method\":\"tools/list\"}");
    assertThat(result(r).get("tools"))
        .asString()
        .contains("echo", "readOnlyHint=true", "inputSchema");
  }

  @Test
  void 도구_입력_오류는_isError_결과로_돌려_고쳐_부르게_한다() {
    var ok =
        send(
            "{\"jsonrpc\":\"2.0\",\"id\":6,\"method\":\"tools/call\",\"params\":{\"name\":\"echo\",\"arguments\":{\"text\":\"안녕\\n\"}}}");
    assertThat(result(ok).get("isError")).isEqualTo(false);
    assertThat(Json.parse(text(ok))).isEqualTo(Map.of("text", "안녕"));
    var bad =
        send(
            "{\"jsonrpc\":\"2.0\",\"id\":7,\"method\":\"tools/call\",\"params\":{\"name\":\"echo\",\"arguments\":{}}}");
    assertThat(result(bad).get("isError")).isEqualTo(true);
    assertThat(text(bad)).isEqualTo("text 가 필요하다");
  }

  @Test
  void AC7_큰_결과는_상한까지_줄이고_잘림을_표시한다() {
    var r =
        send(
            "{\"jsonrpc\":\"2.0\",\"id\":8,\"method\":\"tools/call\",\"params\":{\"name\":\"big\"}}");
    String body = text(r);
    assertThat(body.length()).isLessThanOrEqualTo(2_000);
    @SuppressWarnings("unchecked")
    Map<String, Object> m = (Map<String, Object>) Json.parse(body);
    assertThat(m.get("truncated")).isEqualTo(true);
    assertThat(m.get("trimmed")).asString().contains("items");
    assertThat((List<?>) m.get("items")).isNotEmpty();
  }

  @Test
  void JSON_은_왕복한다() {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("s", "따옴표\" 역슬래시\\ 탭\t \u0001");
    m.put("n", 12L);
    m.put("d", 1.5);
    m.put("b", true);
    m.put("z", null);
    m.put("l", List.of(1L, List.of(), Map.of()));
    assertThat(Json.parse(Json.write(m))).isEqualTo(m);
    assertThat(Json.parse("\"\\u00e9\\/\"")).isEqualTo("é/");
    assertThatThrownBy(() -> Json.parse("{\"a\":1} x")).hasMessageContaining("남은");
  }
}
