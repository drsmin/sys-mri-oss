package io.github.drsmin.sysmri.lang.js;

import io.github.drsmin.sysmri.lang.js.JsAgentScan.Graph;
import io.github.drsmin.sysmri.lang.js.JsToken.Kind;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * LangGraph.js 빌더(D-116): {@code new
 * StateGraph(S).addNode().addEdge().addConditionalEdges().compile()} 사슬과 {@code builder.addNode(…)}
 * 따로 쓴 문장, 라우터 함수가 돌려주는 노드 이름.
 */
final class JsAgentGraphs {

  private final JsToks t;
  private final JsAgentScan s;

  JsAgentGraphs(JsToks t, JsAgentScan s) {
    this.t = t;
    this.s = s;
  }

  Graph graph(int k, int open) {
    Graph g =
        new Graph(
            s.assigned(k),
            t.at(k).line(),
            new LinkedHashMap<>(),
            new ArrayList<>(),
            new LinkedHashMap<>(),
            new TreeMap<>(),
            new TreeMap<>(),
            new LinkedHashMap<>());
    int end = t.close(open);
    chain(g, end + 1);
    if (g.var() != null) {
      for (int q = end; q < t.size(); q++) {
        if (t.is(q, g.var()) && t.is(q + 1, ".") && !t.is(q - 1, ".")) {
          method(g, q + 2);
        }
      }
    }
    return g;
  }

  /** {@code .addNode(…).addEdge(…)…} 사슬. */
  private void chain(Graph g, int at) {
    int q = at;
    while (t.is(q, ".") && t.at(q + 1) != null && t.at(q + 1).ident()) {
      int next = method(g, q + 1);
      if (next < 0) {
        return;
      }
      q = next;
    }
  }

  /** 빌더 메서드 하나({@code at} = 메서드 이름). 다음 자리(닫는 괄호 뒤), 메서드가 아니면 -1. */
  private int method(Graph g, int at) {
    String m = t.at(at).text();
    if (!t.is(at + 1, "(")) {
      return -1;
    }
    int open = at + 1;
    int close = t.close(open);
    List<int[]> args = t.split(open, close);
    switch (m) {
      case "addNode" -> addNode(g, args);
      case "addEdge" -> addEdge(g, args);
      case "addConditionalEdges" -> conditional(g, args);
      case "compile" -> compile(g, at, args);
      default -> {}
    }
    return close + 1;
  }

  private void addNode(Graph g, List<int[]> args) {
    if (args.size() < 2) {
      return;
    }
    String name = s.str(args.get(0));
    if (name == null) {
      return;
    }
    int[] v = args.get(1);
    String fn = s.ident(v);
    if (fn == null && t.is(v[0], "new") && t.is(v[0] + 1, "ToolNode")) {
      int o = t.find(v[0], v[1], "(");
      g.toolNodes().put(name, s.items(o + 1));
      fn = "tools";
    }
    g.nodes().put(name, fn == null ? "" : fn);
    if (args.size() > 2) {
      Map<String, int[]> opt = s.object(args.get(2)[0]);
      if (opt.containsKey("retryPolicy")) {
        g.marks().putIfAbsent("retry", "retryPolicy@" + t.at(args.get(2)[0]).line());
      }
      int[] ends = opt.get("ends");
      if (ends != null) {
        for (String e : strings(ends)) {
          g.edges().add(name + "!>" + norm(e));
        }
      }
    }
  }

  private void addEdge(Graph g, List<int[]> args) {
    if (args.size() < 2) {
      return;
    }
    String to = end(args.get(1));
    if (t.is(args.get(0)[0], "[")) {
      for (String f : strings(args.get(0))) {
        g.edges().add(norm(f) + ">" + to);
      }
      return;
    }
    g.edges().add(end(args.get(0)) + ">" + to);
  }

  /** 노드 이름 값: 문자열·START·END. */
  private String end(int[] r) {
    String v = s.str(r);
    if (v != null) {
      return norm(v);
    }
    String id = s.ident(r);
    return id == null ? "?" : norm(id.substring(id.lastIndexOf('.') + 1));
  }

  static String norm(String n) {
    return switch (n) {
      case "__start__", "START" -> "START";
      case "__end__", "END" -> "END";
      default -> n;
    };
  }

  /** 범위 안 문자열들과 START·END 이름. */
  List<String> strings(int[] r) {
    List<String> out = new ArrayList<>();
    for (int k = r[0]; k < r[1]; k++) {
      JsToken x = t.at(k);
      if (x.kind() == Kind.STRING || x.is("END") || x.is("START")) {
        out.add(x.text());
      }
    }
    return out;
  }

  private void conditional(Graph g, List<int[]> args) {
    if (args.isEmpty()) {
      return;
    }
    String src = end(args.get(0));
    List<String> targets = new ArrayList<>();
    String router = args.size() > 1 ? s.ident(args.get(1)) : null;
    if (args.size() > 2) {
      int[] m = args.get(2);
      if (t.is(m[0], "{")) {
        s.object(m[0]).values().forEach(v -> targets.add(end(v)));
      } else {
        strings(m).forEach(x -> targets.add(norm(x)));
      }
    }
    if (router != null) {
      if (router.equals("toolsCondition")) {
        if (targets.isEmpty()) {
          targets.addAll(List.of("tools", "END"));
        }
      } else {
        g.routers().put(router, src);
        if (targets.isEmpty()) {
          targets.addAll(returns(router));
        }
      }
    }
    if (targets.isEmpty()) {
      targets.add("*");
    }
    targets.forEach(x -> g.edges().add(src + "?>" + x));
  }

  /** 같은 파일의 라우터 함수가 돌려주는 문자열·END. */
  private List<String> returns(String fn) {
    for (int k = 0; k + 1 < t.size(); k++) {
      if (declares(k, fn)) {
        return returnsFrom(k);
      }
    }
    return List.of();
  }

  /** {@code function fn}·{@code const fn =} 자리인가. */
  private boolean declares(int k, String fn) {
    if (t.is(k, "function")) {
      return t.is(k + 1, fn);
    }
    return (t.is(k, "const") || t.is(k, "let")) && t.is(k + 1, fn) && t.is(k + 2, "=");
  }

  /** 선언 자리 뒤 본문의 {@code return "x"}·{@code return END}. */
  private List<String> returnsFrom(int k) {
    List<String> out = new ArrayList<>();
    int body = t.find(k, t.size(), "{");
    int arrow = t.find(k, Math.max(k, body < 0 ? t.size() : body), "=>");
    if (body < 0 || arrow >= 0 && !t.is(arrow + 1, "{")) {
      return out;
    }
    int close = t.close(body);
    for (int q = body; q < close; q++) {
      JsToken v = t.at(q + 1);
      if (t.is(q, "return") && v != null && (v.kind() == Kind.STRING || v.is("END"))) {
        out.add(norm(v.text()));
      }
    }
    return out.stream().distinct().toList();
  }

  private void compile(Graph g, int at, List<int[]> args) {
    String var = s.assigned(at - 2 >= 0 && t.is(at - 1, ".") ? at - 2 : at);
    if (var != null && !var.equals(g.var())) {
      g.attrs().put("compiled", var);
    }
    if (args.isEmpty()) {
      return;
    }
    Map<String, int[]> o = s.object(args.get(0)[0]);
    JsAgentScan.put(g.attrs(), "agent.checkpointer", s.text(o.get("checkpointer")));
    JsAgentScan.put(g.attrs(), "agent.store", s.text(o.get("store")));
    JsAgentScan.put(g.attrs(), "name", s.str(o.get("name")));
    for (String k : List.of("interruptBefore", "interruptAfter")) {
      if (o.containsKey(k)) {
        g.marks().putIfAbsent("hitl", k + "=" + String.join(",", strings(o.get(k))));
      }
    }
  }
}
