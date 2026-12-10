package io.github.drsmin.sysmri.core.agent;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 평가 세트(D-116)에 쓰는 루트 실행의 입력·출력 대화. {@link AgentTraces} 는 토큰·시간·노드만 싣고 글은 버리므로, 같은 파일을 한 번 더 읽어
 * 루트(부모 없는) 런·스팬의 입력·최종 답·메타데이터만 뽑는다. 형식은 AgentTraces 와 같다:
 *
 * <ul>
 *   <li>LangSmith 런: {@code inputs}·{@code outputs}(메시지 목록 또는 {@code input}·{@code output} 글),
 *       {@code extra.metadata}
 *   <li>OTLP·Jaeger: OpenInference {@code input.value}·{@code output.value}, GenAI {@code
 *       gen_ai.input.messages}·{@code gen_ai.output.messages}, OpenLLMetry {@code
 *       traceloop.entity.input|output}, 메타데이터 {@code metadata}(JSON 글)·{@code session.id}
 * </ul>
 *
 * <p>메시지 모양: {@code {role, content}}·{@code {type, content}}·{@code {type,
 * data:{content}}}·LangChain 직렬화 {@code {lc, id:[…HumanMessage], kwargs:{content}}}·GenAI {@code
 * {role, parts:[{content|text}]}}, 내용이 조각 목록이면 글 조각만 잇는다.
 */
final class AgentEvalIo {

  private AgentEvalIo() {}

  /** 대화 한 줄. role 은 user·ai·tool·system. */
  record Msg(String role, String text) {}

  /**
   * 루트 실행 하나의 글.
   *
   * @param input 입력 메시지(앞 대화 포함)
   * @param output 출력 메시지
   * @param meta 메타데이터(글로 바꾼 값)
   */
  record Io(List<Msg> input, List<Msg> output, Map<String, String> meta) {

    /** 마지막 사용자 말. */
    String question() {
      for (int i = input.size() - 1; i >= 0; i--) {
        if (input.get(i).role().equals("user")) {
          return input.get(i).text();
        }
      }
      return "";
    }

    /** 마지막 사용자 말 앞의 사용자·AI 말(빈 AI 말·도구·시스템은 뺀다 — 다시 돌릴 때 그대로 넣는다). */
    List<Msg> history() {
      int last = -1;
      for (int i = input.size() - 1; i >= 0 && last < 0; i--) {
        if (input.get(i).role().equals("user")) {
          last = i;
        }
      }
      List<Msg> out = new ArrayList<>();
      for (int i = 0; i < last; i++) {
        Msg m = input.get(i);
        if (m.role().equals("user") || m.role().equals("ai") && !m.text().isBlank()) {
          out.add(m);
        }
      }
      return out;
    }

    /** 최종 답: 출력의 마지막 AI 말(없으면 빈 값). */
    String answer() {
      for (int i = output.size() - 1; i >= 0; i--) {
        if (output.get(i).role().equals("ai")) {
          return output.get(i).text();
        }
      }
      return "";
    }
  }

  /** 글 하나(JSON·JSONL) → 루트 스팬 id → 글. */
  static Map<String, Io> read(String text) {
    String s = text.strip();
    if (s.startsWith("﻿")) {
      s = s.substring(1);
    }
    Map<String, Io> out = new LinkedHashMap<>();
    try {
      collect(TraceJson.parse(s), out);
    } catch (IllegalArgumentException whole) {
      for (String line : s.split("\\R")) {
        if (!line.isBlank()) {
          collect(TraceJson.parse(line.strip()), out);
        }
      }
    }
    return out;
  }

  private static void collect(Object o, Map<String, Io> out) {
    if (o instanceof List<?> l) {
      l.forEach(x -> collect(x, out));
      return;
    }
    Map<String, Object> m = TraceJson.object(o);
    if (m.containsKey("resourceSpans")) {
      otlp(m, out);
    } else if (m.containsKey("run_type")) {
      if (str(m.get("parent_run_id")).isEmpty()) {
        out.put(str(m.get("id")), langsmith(m));
      }
    } else if (m.get("runs") instanceof List<?> runs) {
      collect(runs, out);
    } else if (m.get("data") instanceof List<?> data) {
      data.forEach(t -> jaeger(TraceJson.object(t), out));
    } else if (m.containsKey("spans") && m.containsKey("traceID")) {
      jaeger(m, out);
    }
  }

  private static void otlp(Map<String, Object> m, Map<String, Io> out) {
    for (Object rs : TraceJson.array(m.get("resourceSpans"))) {
      Map<String, Object> r = TraceJson.object(rs);
      List<Object> scopes = new ArrayList<>(TraceJson.array(r.get("scopeSpans")));
      scopes.addAll(TraceJson.array(r.get("instrumentationLibrarySpans")));
      for (Object ss : scopes) {
        for (Object sp : TraceJson.array(TraceJson.object(ss).get("spans"))) {
          Map<String, Object> span = TraceJson.object(sp);
          if (TraceJson.text(span.get("parentSpanId")).isEmpty()) {
            out.put(
                TraceJson.text(span.get("spanId")),
                attrs(attributes(span.get("attributes"), "key", "value")));
          }
        }
      }
    }
  }

  private static Io langsmith(Map<String, Object> r) {
    Map<String, Object> meta = TraceJson.object(TraceJson.object(r.get("extra")).get("metadata"));
    if (meta.isEmpty()) {
      meta = TraceJson.object(r.get("metadata"));
    }
    Map<String, String> md = new LinkedHashMap<>();
    meta.forEach((k, v) -> md.put(k, str(v)));
    return new Io(messages(r.get("inputs"), "user"), messages(r.get("outputs"), "ai"), md);
  }

  private static void jaeger(Map<String, Object> t, Map<String, Io> out) {
    for (Object sp : TraceJson.array(t.get("spans"))) {
      Map<String, Object> s = TraceJson.object(sp);
      boolean child = false;
      for (Object ref : TraceJson.array(s.get("references"))) {
        child |= "CHILD_OF".equals(TraceJson.text(TraceJson.object(ref).get("refType")));
      }
      if (!child) {
        out.put(TraceJson.text(s.get("spanID")), attrs(attributes(s.get("tags"), "key", "value")));
      }
    }
  }

  private static Io attrs(Map<String, String> a) {
    Map<String, String> md = new LinkedHashMap<>();
    String metaJson = a.getOrDefault("metadata", "");
    if (metaJson.startsWith("{")) {
      try {
        TraceJson.object(TraceJson.parse(metaJson)).forEach((k, v) -> md.put(k, str(v)));
      } catch (IllegalArgumentException ignored) {
        // 메타데이터 글이 JSON 이 아니면 버린다
      }
    }
    a.forEach(
        (k, v) -> {
          if (k.startsWith("langsmith.metadata.")) {
            md.putIfAbsent(k.substring("langsmith.metadata.".length()), v);
          }
        });
    for (String k : List.of("session.id", "gen_ai.conversation.id", "thread_id")) {
      if (a.containsKey(k)) {
        md.putIfAbsent("thread_id", a.get(k));
      }
    }
    return new Io(
        jsonMessages(
            first(
                a.get("input.value"),
                a.get("gen_ai.input.messages"),
                a.get("traceloop.entity.input"),
                a.get("gen_ai.prompt")),
            "user"),
        jsonMessages(
            first(
                a.get("output.value"),
                a.get("gen_ai.output.messages"),
                a.get("traceloop.entity.output"),
                a.get("gen_ai.completion")),
            "ai"),
        md);
  }

  /** 속성 글: JSON 이면 메시지로, 아니면 그 글 하나를 기본 역할 말로. */
  private static List<Msg> jsonMessages(String v, String role) {
    if (v == null || v.isBlank()) {
      return List.of();
    }
    String t = v.strip();
    if (t.startsWith("{") || t.startsWith("[")) {
      try {
        return messages(TraceJson.parse(t), role);
      } catch (IllegalArgumentException notJson) {
        // 그냥 글
      }
    }
    return List.of(new Msg(role, t));
  }

  /**
   * 입력·출력 값 → 메시지. 객체면 {@code messages}, 없으면 {@code input}·{@code question}·{@code query}·{@code
   * output}·{@code answer}·{@code result} 글, 그 밖엔 {@code inputs}·{@code outputs}·{@code kwargs} 한 겹
   * 안.
   */
  static List<Msg> messages(Object o, String role) {
    if (o instanceof String s) {
      return s.isBlank() ? List.of() : List.of(new Msg(role, s));
    }
    if (o instanceof List<?> l) {
      return list(l, role);
    }
    Map<String, Object> m = TraceJson.object(o);
    if (m.containsKey("messages")) {
      return messages(m.get("messages"), role);
    }
    for (String k : List.of("input", "question", "query", "output", "answer", "result")) {
      if (m.get(k) instanceof String s && !s.isBlank()) {
        return List.of(new Msg(role, s));
      }
    }
    for (String k : List.of("inputs", "outputs", "kwargs", "data")) {
      if (m.get(k) instanceof Map<?, ?>) {
        return messages(m.get(k), role);
      }
    }
    if (m.containsKey("content") || m.containsKey("parts")) {
      return List.of(msg(m, role));
    }
    return List.of();
  }

  private static List<Msg> list(List<?> l, String role) {
    List<Msg> out = new ArrayList<>();
    for (Object x : l) {
      if (x instanceof List<?> inner) {
        out.addAll(list(inner, role));
      } else {
        Msg m = msg(x, role);
        if (m != null) {
          out.add(m);
        }
      }
    }
    return out;
  }

  private static Msg msg(Object o, String fallback) {
    if (o instanceof String s) {
      return new Msg(fallback, s);
    }
    Map<String, Object> m = TraceJson.object(o);
    if (m.isEmpty()) {
      return null;
    }
    Map<String, Object> body = m;
    for (String k : List.of("kwargs", "data")) {
      if (m.get(k) instanceof Map<?, ?>) {
        body = TraceJson.object(m.get(k));
      }
    }
    String role =
        role(
            first(
                str(m.get("role")),
                str(body.get("role")),
                typeOf(m),
                str(body.get("type")),
                className(m.get("id"))));
    Object content = body.containsKey("content") ? body.get("content") : body.get("parts");
    return new Msg(role.isEmpty() ? fallback : role, content(content));
  }

  private static String typeOf(Map<String, Object> m) {
    String t = str(m.get("type"));
    return t.equals("constructor") ? "" : t;
  }

  private static String className(Object id) {
    List<Object> parts = TraceJson.array(id);
    return parts.isEmpty() ? "" : str(parts.get(parts.size() - 1));
  }

  static String role(String r) {
    String s = r.toLowerCase(Locale.ROOT);
    if (s.isEmpty()) {
      return "";
    }
    if (s.startsWith("human") || s.equals("user")) {
      return "user";
    }
    if (s.startsWith("ai") || s.equals("assistant") || s.equals("model")) {
      return "ai";
    }
    if (s.startsWith("tool") || s.equals("function")) {
      return "tool";
    }
    if (s.startsWith("system") || s.equals("developer")) {
      return "system";
    }
    return s;
  }

  /** 내용: 글, 또는 조각 목록({@code text}·{@code content} 글만 잇는다). */
  private static String content(Object c) {
    if (c instanceof String s) {
      return s;
    }
    StringBuilder sb = new StringBuilder();
    for (Object p : TraceJson.array(c)) {
      String t =
          p instanceof String s
              ? s
              : first(
                  str(TraceJson.object(p).get("text")), str(TraceJson.object(p).get("content")));
      if (!t.isEmpty()) {
        sb.append(sb.length() > 0 ? "\n" : "").append(t);
      }
    }
    return sb.toString();
  }

  private static Map<String, String> attributes(Object list, String key, String value) {
    Map<String, String> a = new LinkedHashMap<>();
    for (Object o : TraceJson.array(list)) {
      Map<String, Object> kv = TraceJson.object(o);
      Object v = kv.get(value);
      Map<String, Object> typed = TraceJson.object(v);
      if (!typed.isEmpty()) {
        v = null;
        for (String k : List.of("stringValue", "intValue", "doubleValue", "boolValue")) {
          if (typed.containsKey(k)) {
            v = typed.get(k);
          }
        }
      }
      a.put(TraceJson.text(kv.get(key)), str(v));
    }
    return a;
  }

  static String str(Object o) {
    if (o == null) {
      return "";
    }
    if (o instanceof Double d && d == Math.rint(d) && !d.isInfinite()) {
      return String.valueOf(d.longValue());
    }
    return o instanceof String s ? s : String.valueOf(o);
  }

  private static String first(String... xs) {
    for (String x : xs) {
      if (x != null && !x.isEmpty()) {
        return x;
      }
    }
    return "";
  }
}
