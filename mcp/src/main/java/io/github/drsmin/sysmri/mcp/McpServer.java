package io.github.drsmin.sysmri.mcp;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * stdio MCP 서버(FR-40, D-020). 줄 하나 = JSON-RPC 2.0 메시지 하나. 표준출력에는 프로토콜만 쓰고 로그는 표준오류로 보낸다. 다루는 메서드:
 * {@code initialize}·{@code ping}·{@code tools/list}·{@code tools/call}. 알림({@code id} 없음)에는 답하지
 * 않는다.
 */
public final class McpServer {

  /** 지원 프로토콜 버전. 첫 번째가 최신 — 클라이언트가 모르는 버전을 청하면 이것으로 답한다. */
  public static final List<String> PROTOCOL_VERSIONS =
      List.of("2025-06-18", "2025-03-26", "2024-11-05");

  private static final int PARSE_ERROR = -32700;
  private static final int INVALID_REQUEST = -32600;
  private static final int METHOD_NOT_FOUND = -32601;
  private static final int INVALID_PARAMS = -32602;
  private static final int INTERNAL_ERROR = -32603;

  private final Map<String, Tool> tools = new LinkedHashMap<>();
  private final ResponseBudget budget;
  private final String instructions;
  private final String version;

  /**
   * @param tools 노출할 도구
   * @param budget 응답 크기 상한
   * @param instructions 클라이언트에 주는 사용 안내(initialize 응답)
   * @param version 서버 버전
   */
  public McpServer(List<Tool> tools, ResponseBudget budget, String instructions, String version) {
    for (Tool t : tools) {
      if (this.tools.put(t.name(), t) != null) {
        throw new IllegalArgumentException("도구 이름 중복: " + t.name());
      }
    }
    this.budget = budget;
    this.instructions = instructions;
    this.version = version;
  }

  /** 입력이 끝날 때까지 메시지를 처리한다. */
  public void serve(InputStream in, OutputStream outStream, PrintStream log) throws IOException {
    PrintStream out = new PrintStream(outStream, false, StandardCharsets.UTF_8);
    BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
    String line;
    while ((line = reader.readLine()) != null) {
      if (line.isBlank()) {
        continue;
      }
      String reply = handle(line, log);
      if (reply != null) {
        out.print(reply);
        out.print('\n');
        out.flush();
      }
    }
  }

  /** 메시지 한 줄 → 답 한 줄(알림이면 null). */
  public String handle(String line, PrintStream log) {
    Object parsed;
    try {
      parsed = Json.parse(line);
    } catch (IllegalArgumentException e) {
      return error(null, PARSE_ERROR, e.getMessage());
    }
    if (!(parsed instanceof Map<?, ?> raw)) {
      return error(null, INVALID_REQUEST, "요청은 JSON 객체 하나여야 한다(배치 미지원)");
    }
    Map<String, Object> msg = asMap(raw);
    Object id = msg.get("id");
    Object method = msg.get("method");
    if (!(method instanceof String m)) {
      // 응답(클라이언트가 보낸 result/error)이거나 틀린 요청. 응답은 조용히 넘긴다.
      return id == null || msg.containsKey("result") || msg.containsKey("error")
          ? null
          : error(id, INVALID_REQUEST, "method 가 없다");
    }
    if (id == null) {
      return null; // 알림: notifications/initialized·cancelled 등
    }
    Map<String, Object> params =
        msg.get("params") instanceof Map<?, ?> p ? asMap(p) : new LinkedHashMap<>();
    try {
      return dispatch(id, m, params, log);
    } catch (RuntimeException e) {
      log.println("sysmri-mcp: " + m + " 처리 실패: " + e);
      return error(id, INTERNAL_ERROR, String.valueOf(e.getMessage()));
    }
  }

  private String dispatch(Object id, String method, Map<String, Object> params, PrintStream log) {
    return switch (method) {
      case "initialize" -> result(id, initialize(params));
      case "ping" -> result(id, Map.of());
      case "tools/list" -> result(id, Map.of("tools", toolList()));
      case "tools/call" -> callTool(id, params, log);
      default -> error(id, METHOD_NOT_FOUND, "지원하지 않는 메서드: " + method);
    };
  }

  private Map<String, Object> initialize(Map<String, Object> params) {
    Object asked = params.get("protocolVersion");
    String chosen =
        asked instanceof String s && PROTOCOL_VERSIONS.contains(s) ? s : PROTOCOL_VERSIONS.get(0);
    Map<String, Object> r = new LinkedHashMap<>();
    r.put("protocolVersion", chosen);
    r.put("capabilities", Map.of("tools", Map.of("listChanged", false)));
    r.put("serverInfo", Map.of("name", "sysmri", "version", version));
    r.put("instructions", instructions);
    return r;
  }

  private List<Object> toolList() {
    List<Object> list = new ArrayList<>();
    for (Tool t : tools.values()) {
      Map<String, Object> o = new LinkedHashMap<>();
      o.put("name", t.name());
      o.put("description", t.description());
      o.put("inputSchema", t.inputSchema());
      o.put("annotations", Map.of("readOnlyHint", true, "openWorldHint", false));
      list.add(o);
    }
    return list;
  }

  private String callTool(Object id, Map<String, Object> params, PrintStream log) {
    Object name = params.get("name");
    Tool tool = name instanceof String s ? tools.get(s) : null;
    if (tool == null) {
      return error(id, INVALID_PARAMS, "모르는 도구: " + name + ". 있는 것: " + tools.keySet());
    }
    Map<String, Object> args =
        params.get("arguments") instanceof Map<?, ?> a ? asMap(a) : new LinkedHashMap<>();
    String text;
    boolean isError = false;
    try {
      text = budget.fit(tool.handler().call(new ToolArgs(args)));
    } catch (IllegalArgumentException e) {
      // 도구 실행 오류는 결과로 돌려 LLM 이 고쳐 부르게 한다(프로토콜 오류가 아니다).
      isError = true;
      text = e.getMessage();
    } catch (RuntimeException e) {
      log.println("sysmri-mcp: " + tool.name() + " 실패: " + e);
      isError = true;
      text = "도구 실행 실패: " + e;
    }
    Map<String, Object> r = new LinkedHashMap<>();
    r.put("content", List.of(Map.of("type", "text", "text", text)));
    r.put("isError", isError);
    return result(id, r);
  }

  private static String result(Object id, Object result) {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("jsonrpc", "2.0");
    m.put("id", id);
    m.put("result", result);
    return Json.write(m);
  }

  private static String error(Object id, int code, String message) {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("jsonrpc", "2.0");
    m.put("id", id);
    m.put("error", Map.of("code", code, "message", message));
    return Json.write(m);
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> asMap(Map<?, ?> raw) {
    return (Map<String, Object>) raw;
  }
}
