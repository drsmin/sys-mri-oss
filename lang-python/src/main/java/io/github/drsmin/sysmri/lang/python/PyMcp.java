package io.github.drsmin.sysmri.lang.python;

import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.NodeKind;
import io.github.drsmin.sysmri.lang.python.PyLexer.Kind;
import io.github.drsmin.sysmri.lang.python.PyLexer.Tok;
import io.github.drsmin.sysmri.lang.python.PyModel.Arg;
import io.github.drsmin.sysmri.lang.python.PyModel.Call;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * MCP 서버 연결(D-115). {@code MultiServerMCPClient({"이름":
 * {"command"|"url"|"transport"|"headers"...}})}·{@code StdioServerParameters(command=,
 * args=)}·{@code streamablehttp_client(url, headers=)}·{@code sse_client}·{@code websocket_client}
 * 를 CONTAINER {@code mcp:<경로>:<줄>[#이름]} 로 남긴다({@code mcp.name}·{@code mcp.transport}·{@code
 * mcp.command}·{@code mcp.url}·{@code mcp.auth}·{@code mcp.config}). 판정은 core 가 한다.
 */
final class PyMcp {

  private static final Set<String> CLIENT = Set.of("MultiServerMCPClient", "MCPClient");
  private static final Set<String> STDIO = Set.of("StdioServerParameters", "StdioServerParams");
  private static final Set<String> REMOTE =
      Set.of(
          "streamablehttp_client",
          "streamable_http_client",
          "sse_client",
          "websocket_client",
          "StreamableHttpServerParams",
          "SseServerParams");

  /** 사전 인자 하나로 서버를 정하는 것(D-116): Agents SDK {@code params=}·{@code tool_config=}, CrewAI 어댑터. */
  private static final Set<String> DICT =
      Set.of(
          "MCPServerStdio",
          "MCPServerStreamableHttp",
          "MCPServerSse",
          "HostedMCPTool",
          "MCPServerAdapter");

  private static final Set<String> AUTH_KEYS = Set.of("headers", "auth", "authorization", "token");

  /** 노드 id → 속성. */
  final Map<String, Map<String, String>> servers = new LinkedHashMap<>();

  /** 모듈 → 그 모듈의 서버 id. */
  final Map<String, LinkedHashSet<String>> byModule = new TreeMap<>();

  /** 범위 하나의 호출을 본다. */
  void scan(String module, String path, List<Call> calls) {
    for (Call c : calls) {
      if (c.target().startsWith("?.")) {
        continue;
      }
      String last = c.last();
      if (CLIENT.contains(last)) {
        client(module, path, c);
      } else if (STDIO.contains(last)) {
        Map<String, String> a = new TreeMap<>();
        a.put("mcp.transport", "stdio");
        command(a, str(c.keyword("command"), c.positional(0)), c.keyword("args"));
        put(module, path, c.line(), "", a);
      } else if (DICT.contains(last)) {
        dict(module, path, c);
      } else if (last.equals("BasicMCPClient")) {
        basic(module, path, c);
      } else if (REMOTE.contains(last)) {
        remote(module, path, c);
      }
    }
  }

  private void remote(String module, String path, Call c) {
    String last = c.last();
    Map<String, String> a = new TreeMap<>();
    String transport = last.replace("_client", "").replace("streamablehttp", "streamable_http");
    if (last.endsWith("ServerParams")) {
      transport = last.startsWith("Sse") ? "sse" : "streamable_http";
    }
    a.put("mcp.transport", transport);
    String url = str(c.keyword("url"), c.positional(0));
    if (url != null) {
      a.put("mcp.url", url);
    }
    if (c.keyword("headers") != null || c.keyword("auth") != null) {
      a.put("mcp.auth", "true");
    }
    put(module, path, c.line(), "", a);
  }

  /**
   * {@code MCPServerStdio(params={"command": ..})}·{@code HostedMCPTool(tool_config={"server_url":
   * ..})}.
   */
  private void dict(String module, String path, Call c) {
    Arg conf = conf(c);
    Map<String, String> a = new TreeMap<>();
    String name = c.keyword("name") == null ? null : c.keyword("name").str();
    if (conf != null && !conf.toks().isEmpty() && conf.toks().get(0).is("{")) {
      server(conf.toks(), 0, a);
      name = name == null ? a.get("mcp.label") : name;
    } else if (conf != null) {
      String d = conf.dotted();
      a.put("mcp.config", d == null ? "식" : d);
    }
    String last = c.last();
    if (a.getOrDefault("mcp.transport", "").isEmpty()) {
      a.put("mcp.transport", dictTransport(last));
    }
    if (last.equals("HostedMCPTool")) {
      a.put("mcp.hosted", "true");
    }
    put(module, path, c.line(), name == null ? "" : name, a);
  }

  private static Arg conf(Call c) {
    for (String k : List.of("params", "tool_config", "server_params", "serverparams")) {
      if (c.keyword(k) != null) {
        return c.keyword(k);
      }
    }
    return c.positional(0);
  }

  private static String dictTransport(String last) {
    if (last.endsWith("Stdio")) {
      return "stdio";
    }
    return last.endsWith("Sse") ? "sse" : "streamable_http";
  }

  /** LlamaIndex {@code BasicMCPClient("http://..")}·{@code BasicMCPClient("python", args=[..])}. */
  private void basic(String module, String path, Call c) {
    Map<String, String> a = new TreeMap<>();
    String first = str(c.keyword("command_or_url"), c.positional(0));
    if (first != null && first.matches("(?i)^(https?|wss?)://.*")) {
      a.put("mcp.url", first);
      a.put("mcp.transport", first.endsWith("/sse") ? "sse" : "streamable_http");
    } else {
      a.put("mcp.transport", "stdio");
      command(a, first, c.keyword("args"));
    }
    if (c.keyword("headers") != null || c.keyword("auth") != null) {
      a.put("mcp.auth", "true");
    }
    put(module, path, c.line(), "", a);
  }

  private void client(String module, String path, Call c) {
    Arg conf = c.keyword("connections");
    if (conf == null) {
      conf = c.positional(0);
    }
    if (conf == null || conf.toks().isEmpty()) {
      return;
    }
    List<Tok> t = conf.toks();
    if (!t.get(0).is("{")) {
      Map<String, String> a = new TreeMap<>();
      String d = conf.dotted();
      a.put("mcp.config", d == null ? "식" : d);
      put(module, path, c.line(), "", a);
      return;
    }
    for (Arg entry : PyCalls.args(t, 0, PyCalls.close(t, 0))) {
      List<Tok> e = entry.toks();
      if (e.size() < 3 || e.get(0).kind() != Kind.STRING || !e.get(1).is(":")) {
        continue;
      }
      String name = e.get(0).text();
      Map<String, String> a = new TreeMap<>();
      a.put("mcp.name", name);
      if (e.get(2).is("{")) {
        server(e, 2, a);
      } else {
        String d = PyFileParser.dotted(e, 2, e.size());
        a.put("mcp.config", d == null ? "식" : d);
      }
      put(module, path, e.get(0).line(), name, a);
    }
  }

  /**
   * {@code "이름": {"command": ..., "args": [...], "url": ..., "transport": ..., "headers": {...}}}.
   */
  private static void server(List<Tok> e, int open, Map<String, String> a) {
    Map<String, Arg> kv = new LinkedHashMap<>();
    for (Arg x : PyCalls.args(e, open, PyCalls.close(e, open))) {
      List<Tok> p = x.toks();
      if (p.size() >= 3 && p.get(0).kind() == Kind.STRING && p.get(1).is(":")) {
        kv.put(p.get(0).text(), new Arg(null, p.subList(2, p.size())));
      }
    }
    String transport = str(kv.get("transport"), null);
    command(a, str(kv.get("command"), null), kv.get("args"));
    String url = str(kv.get("url"), kv.get("server_url"));
    if (url != null) {
      a.put("mcp.url", url);
    }
    String label = str(kv.get("server_label"), null);
    if (label != null) {
      a.put("mcp.label", label);
    }
    if (transport != null) {
      a.put("mcp.transport", transport);
    } else {
      a.put("mcp.transport", url != null ? "http" : a.containsKey("mcp.command") ? "stdio" : "");
    }
    if (kv.keySet().stream()
        .anyMatch(k -> AUTH_KEYS.contains(k.toLowerCase(java.util.Locale.ROOT)))) {
      a.put("mcp.auth", "true");
    }
    if (kv.containsKey("env")) {
      a.put("mcp.env", "true");
    }
  }

  private static void command(Map<String, String> a, String cmd, Arg args) {
    if (cmd == null) {
      return;
    }
    List<String> parts = new ArrayList<>();
    parts.add(cmd);
    if (args != null) {
      parts.addAll(args.strings());
    }
    String s = String.join(" ", parts);
    a.put("mcp.command", s.length() > 200 ? s.substring(0, 200) + "…" : s);
  }

  private static String str(Arg a, Arg fallback) {
    if (a != null && a.str() != null) {
      return a.str();
    }
    return fallback == null ? null : fallback.str();
  }

  private void put(String module, String path, int line, String name, Map<String, String> a) {
    String id = "mcp:" + path + ":" + line + (name.isEmpty() ? "" : "#" + name);
    a.putIfAbsent("mcp.name", name);
    servers.putIfAbsent(id, a);
    byModule.computeIfAbsent(module, k -> new LinkedHashSet<>()).add(id);
  }

  /** 노드로 낸다. */
  List<CodeNode> nodes() {
    List<CodeNode> out = new ArrayList<>();
    servers.forEach(
        (id, a) -> {
          String rest = id.substring("mcp:".length());
          int hash = rest.indexOf('#');
          String at = hash < 0 ? rest : rest.substring(0, hash);
          String label = a.get("mcp.name");
          for (String k : List.of("mcp.command", "mcp.url", "mcp.config", "mcp.transport")) {
            if (label.isEmpty()) {
              label = a.getOrDefault(k, "").split(" ", 2)[0];
            }
          }
          out.add(
              new CodeNode(
                  id,
                  NodeKind.CONTAINER,
                  PyLinker.LANGUAGE,
                  label.isEmpty() ? "MCP 연결" : "MCP " + label,
                  at,
                  a));
        });
    return out;
  }
}
