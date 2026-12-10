package io.github.drsmin.sysmri.core.agent;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 실행 트레이스(D-109, 선택 입력). 정적 분석은 "그렇게 될 수 있는 구조" 까지만 말한다 — 트레이스가 붙으면 맞은 에이전트·노드·모델의 소견을 "확정(실측)" 으로
 * 올리거나 실측으로만 보이는 소견을 낸다. 오프라인 파일만 읽는다(서버에 묻지 않는다). 받는 형식(내용으로 알아본다):
 *
 * <ul>
 *   <li>LangSmith 런: {@code run_type} 이 있는 객체의 배열·JSONL·{@code {"runs":[…]}}·{@code child_runs} 나무.
 *       노드 {@code extra.metadata.langgraph_node}·단계 {@code langgraph_step}·스레드 {@code thread_id},
 *       토큰은 {@code prompt_tokens}·{@code completion_tokens} 또는 출력의 {@code usage_metadata}·{@code
 *       token_usage}
 *   <li>OpenTelemetry OTLP/JSON({@code resourceSpans}, 콜렉터 file 내보내기의 JSONL 포함): GenAI 시맨틱
 *       컨벤션({@code gen_ai.*})·OpenInference({@code openinference.span.kind}·{@code
 *       llm.token_count.*}·{@code metadata})· LangSmith OTel({@code
 *       langsmith.*})·OpenLLMetry({@code traceloop.*}) 속성
 *   <li>Jaeger JSON({@code data[].spans[]}, 태그는 OTel 속성과 같게 읽는다)
 * </ul>
 *
 * @param sources 읽은 파일 이름
 * @param spans 스팬(런) — 노드가 없는 모델·도구 호출은 가장 가까운 조상의 노드를 물려받는다
 */
public record AgentTraces(List<String> sources, List<Span> spans) {

  public AgentTraces {
    sources = List.copyOf(sources);
    spans = List.copyOf(spans);
  }

  /**
   * 스팬 하나.
   *
   * @param trace 트레이스 id(실행 한 번)
   * @param id 스팬 id
   * @param parent 부모 스팬 id(루트는 빈 값)
   * @param name 이름(노드·모델 클래스·도구 이름)
   * @param kind llm·tool·chain·agent·retriever·other
   * @param node LangGraph 노드(모르면 빈 값)
   * @param step LangGraph 단계(super-step, 모르면 0)
   * @param thread 스레드·세션(모르면 빈 값)
   * @param model 모델 이름(llm 만)
   * @param start 시작(에포크 µs, 모르면 0)
   * @param ms 걸린 시간(ms, 모르면 -1)
   * @param in 입력 토큰(모르면 -1)
   * @param out 출력 토큰(모르면 -1)
   * @param cached 캐시에서 읽은 입력 토큰(모르면 -1)
   * @param error 오류(없으면 빈 값)
   * @param where 출처 파일
   * @param docs 검색(retriever)이 돌려준 문서 수(모르면 -1, D-118)
   * @param docChars 그 문서 본문 글자 수 합(모르면 -1)
   */
  public record Span(
      String trace,
      String id,
      String parent,
      String name,
      String kind,
      String node,
      int step,
      String thread,
      String model,
      long start,
      double ms,
      long in,
      long out,
      long cached,
      String error,
      String where,
      int docs,
      long docChars) {

    Span withNode(String n, int s, String t, String tr) {
      return new Span(
          tr, id, parent, name, kind, n, s, t, model, start, ms, in, out, cached, error, where,
          docs, docChars);
    }

    public boolean failed() {
      return !error.isEmpty();
    }
  }

  /** 없음. */
  public static AgentTraces none() {
    return new AgentTraces(List.of(), List.of());
  }

  public boolean isEmpty() {
    return spans.isEmpty();
  }

  /** 파일들을 읽어 합친다. 형식을 모르면 파일 이름과 함께 예외. */
  public static AgentTraces load(List<Path> files) {
    List<String> sources = new ArrayList<>();
    List<Span> all = new ArrayList<>();
    for (Path f : files) {
      try {
        String text = Files.readString(f, StandardCharsets.UTF_8);
        String name = f.getFileName().toString();
        List<Span> got = parse(text, name);
        if (got.isEmpty()) {
          throw new IllegalArgumentException(
              name + ": 트레이스를 못 찾았다(LangSmith 런·OTLP resourceSpans·Jaeger data 중 하나여야 한다)");
        }
        sources.add(name);
        all.addAll(got);
      } catch (IOException e) {
        throw new UncheckedIOException(e);
      }
    }
    return new AgentTraces(sources, all);
  }

  /** 글 하나(JSON 또는 JSONL). */
  public static AgentTraces of(String text, String source) {
    return new AgentTraces(List.of(source), parse(text, source));
  }

  static List<Span> parse(String text, String where) {
    String s = text.strip();
    if (s.startsWith("﻿")) {
      s = s.substring(1);
    }
    List<Span> out = new ArrayList<>();
    try {
      collect(TraceJson.parse(s), where, out);
    } catch (IllegalArgumentException whole) {
      int n = 0;
      for (String line : s.split("\\R")) {
        n++;
        if (line.isBlank()) {
          continue;
        }
        try {
          collect(TraceJson.parse(line.strip()), where, out);
        } catch (IllegalArgumentException e) {
          throw new IllegalArgumentException(where + ":" + n + ": " + e.getMessage(), e);
        }
      }
    }
    return inherit(out);
  }

  // ───────────────────────── 형식 알아보기 ─────────────────────────

  private static void collect(Object o, String where, List<Span> out) {
    if (o instanceof List<?> l) {
      l.forEach(x -> collect(x, where, out));
      return;
    }
    Map<String, Object> m = TraceJson.object(o);
    if (m.isEmpty()) {
      return;
    }
    if (m.containsKey("resourceSpans")) {
      otlp(m, where, out);
    } else if (m.containsKey("run_type")) {
      langsmith(m, "", where, out);
    } else if (m.get("runs") instanceof List<?> runs) {
      collect(runs, where, out);
    } else if (m.get("data") instanceof List<?> data) {
      data.forEach(t -> jaeger(TraceJson.object(t), where, out));
    } else if (m.containsKey("spans") && m.containsKey("traceID")) {
      jaeger(m, where, out);
    }
  }

  // ── LangSmith ──

  private static void langsmith(
      Map<String, Object> r, String parentTrace, String where, List<Span> out) {
    Map<String, Object> extra = TraceJson.object(r.get("extra"));
    Map<String, Object> meta = TraceJson.object(extra.get("metadata"));
    if (meta.isEmpty()) {
      meta = TraceJson.object(r.get("metadata"));
    }
    Map<String, Object> params = TraceJson.object(extra.get("invocation_params"));
    String kind = text(r.get("run_type")).toLowerCase(Locale.ROOT);
    String id = text(r.get("id"));
    String trace = text(r.get("trace_id"));
    if (trace.isEmpty()) {
      trace = parentTrace;
    }
    long start = micros(r.get("start_time"));
    long end = micros(r.get("end_time"));
    double ms = start > 0 && end >= start ? (end - start) / 1000.0 : -1;
    if (ms < 0 && r.get("latency") instanceof Number n) {
      ms = n.doubleValue() * 1000;
    }
    long[] tok = {
      num(r.get("prompt_tokens")), num(r.get("completion_tokens")), -1,
    };
    if ("llm".equals(kind)) {
      usage(r.get("outputs"), tok, 0);
    }
    long[] docs = documents(kind, r.get("outputs"));
    String model = "";
    if ("llm".equals(kind)) {
      model =
          first(
              text(meta.get("ls_model_name")),
              text(params.get("model")),
              text(params.get("model_name")),
              text(params.get("model_id")));
    }
    out.add(
        new Span(
            trace,
            id,
            text(r.get("parent_run_id")),
            text(r.get("name")),
            kind(kind),
            text(meta.get("langgraph_node")),
            (int) Math.max(0, num(meta.get("langgraph_step"))),
            first(
                text(meta.get("thread_id")),
                text(meta.get("session_id")),
                text(meta.get("conversation_id"))),
            model,
            start,
            ms,
            tok[0],
            tok[1],
            tok[2],
            error(r.get("error")),
            where,
            (int) docs[0],
            docs[1]));
    String t = trace.isEmpty() ? id : trace;
    for (Object c : TraceJson.array(r.get("child_runs"))) {
      langsmith(TraceJson.object(c), t, where, out);
    }
  }

  /**
   * 출력 속 토큰 사용량을 찾는다: {@code
   * usage_metadata}(input_tokens·output_tokens·input_token_details.cache_read) 또는 {@code
   * token_usage}(prompt_tokens·completion_tokens·prompt_tokens_details.cached_tokens). 생성이 여럿이면
   * 더한다.
   */
  private static void usage(Object o, long[] tok, int depth) {
    if (depth > 8 || (tok[0] >= 0 && tok[1] >= 0 && tok[2] >= 0)) {
      return;
    }
    if (o instanceof List<?> l) {
      long[] sum = {-1, -1, -1};
      for (Object x : l) {
        long[] one = {-1, -1, -1};
        usage(x, one, depth + 1);
        add(sum, one);
      }
      fill(tok, sum);
      return;
    }
    Map<String, Object> m = TraceJson.object(o);
    if (m.isEmpty()) {
      return;
    }
    Map<String, Object> um = TraceJson.object(m.get("usage_metadata"));
    if (!um.isEmpty()) {
      fill(
          tok,
          new long[] {
            num(um.get("input_tokens")),
            num(um.get("output_tokens")),
            num(TraceJson.object(um.get("input_token_details")).get("cache_read"))
          });
      return;
    }
    Map<String, Object> tu = TraceJson.object(m.get("token_usage"));
    if (!tu.isEmpty()) {
      fill(
          tok,
          new long[] {
            num(tu.get("prompt_tokens")),
            num(tu.get("completion_tokens")),
            num(TraceJson.object(tu.get("prompt_tokens_details")).get("cached_tokens"))
          });
      return;
    }
    // generations[[{message:{kwargs:{usage_metadata}}}]] · llm_output.token_usage · message 직렬화
    for (String k :
        List.of("generations", "message", "kwargs", "llm_output", "response_metadata")) {
      if (m.containsKey(k)) {
        usage(m.get(k), tok, depth + 1);
      }
    }
  }

  private static void add(long[] sum, long[] one) {
    for (int i = 0; i < 3; i++) {
      if (one[i] >= 0) {
        sum[i] = Math.max(0, sum[i]) + one[i];
      }
    }
  }

  private static void fill(long[] tok, long[] got) {
    for (int i = 0; i < 3; i++) {
      if (tok[i] < 0) {
        tok[i] = got[i];
      }
    }
  }

  // ── OpenTelemetry ──

  private static void otlp(Map<String, Object> m, String where, List<Span> out) {
    for (Object rs : TraceJson.array(m.get("resourceSpans"))) {
      Map<String, Object> r = TraceJson.object(rs);
      List<Object> scopes = new ArrayList<>(TraceJson.array(r.get("scopeSpans")));
      scopes.addAll(TraceJson.array(r.get("instrumentationLibrarySpans")));
      for (Object ss : scopes) {
        for (Object sp : TraceJson.array(TraceJson.object(ss).get("spans"))) {
          out.add(otlpSpan(TraceJson.object(sp), where));
        }
      }
    }
  }

  private static Span otlpSpan(Map<String, Object> s, String where) {
    Map<String, String> a = attributes(TraceJson.array(s.get("attributes")));
    long start = num(s.get("startTimeUnixNano"));
    long end = num(s.get("endTimeUnixNano"));
    Map<String, Object> st = TraceJson.object(s.get("status"));
    Object code = st.get("code");
    boolean bad =
        (code instanceof Number n && n.intValue() == 2)
            || "STATUS_CODE_ERROR".equals(text(code))
            || "ERROR".equals(text(code));
    String err = bad ? first(text(st.get("message")), exception(s), "ERROR") : "";
    if (err.isEmpty()) {
      err = a.getOrDefault("error.type", "");
    }
    return span(
        new Raw(
            text(s.get("traceId")),
            text(s.get("spanId")),
            text(s.get("parentSpanId")),
            text(s.get("name")),
            start > 0 ? start / 1000 : 0,
            start > 0 && end >= start ? (end - start) / 1_000_000.0 : -1,
            err),
        a,
        where);
  }

  private static String exception(Map<String, Object> s) {
    for (Object e : TraceJson.array(s.get("events"))) {
      Map<String, Object> ev = TraceJson.object(e);
      if ("exception".equals(text(ev.get("name")))) {
        Map<String, String> a = attributes(TraceJson.array(ev.get("attributes")));
        String type = a.getOrDefault("exception.type", "");
        String msg = a.getOrDefault("exception.message", "");
        return type.isEmpty() ? msg : msg.isEmpty() ? type : type + ": " + msg;
      }
    }
    return "";
  }

  /** OTLP 속성 [{key, value:{stringValue|intValue|…}}] → 글. */
  private static Map<String, String> attributes(List<Object> list) {
    Map<String, String> a = new LinkedHashMap<>();
    for (Object o : list) {
      Map<String, Object> kv = TraceJson.object(o);
      a.put(text(kv.get("key")), value(kv.get("value")));
    }
    return a;
  }

  private static String value(Object v) {
    Map<String, Object> m = TraceJson.object(v);
    if (m.isEmpty()) {
      return v == null ? "" : String.valueOf(v);
    }
    for (String k : List.of("stringValue", "intValue", "doubleValue", "boolValue")) {
      if (m.containsKey(k)) {
        Object x = m.get(k);
        return x instanceof Double d && d == Math.rint(d) ? String.valueOf(d.longValue()) : str(x);
      }
    }
    if (m.containsKey("arrayValue")) {
      List<String> parts = new ArrayList<>();
      TraceJson.array(TraceJson.object(m.get("arrayValue")).get("values"))
          .forEach(x -> parts.add(value(x)));
      return String.join(",", parts);
    }
    return "";
  }

  // ── Jaeger ──

  private static void jaeger(Map<String, Object> t, String where, List<Span> out) {
    for (Object sp : TraceJson.array(t.get("spans"))) {
      Map<String, Object> s = TraceJson.object(sp);
      Map<String, String> a = new LinkedHashMap<>();
      for (Object o : TraceJson.array(s.get("tags"))) {
        Map<String, Object> kv = TraceJson.object(o);
        a.put(text(kv.get("key")), str(kv.get("value")));
      }
      String parent = "";
      for (Object o : TraceJson.array(s.get("references"))) {
        Map<String, Object> ref = TraceJson.object(o);
        if ("CHILD_OF".equals(text(ref.get("refType")))) {
          parent = text(ref.get("spanID"));
        }
      }
      String err =
          "true".equals(a.get("error"))
              ? first(
                  a.getOrDefault("otel.status_description", ""),
                  a.getOrDefault("error.type", ""),
                  "ERROR")
              : a.getOrDefault("error.type", "");
      long dur = num(s.get("duration"));
      out.add(
          span(
              new Raw(
                  first(text(s.get("traceID")), text(t.get("traceID"))),
                  text(s.get("spanID")),
                  parent,
                  text(s.get("operationName")),
                  Math.max(0, num(s.get("startTime"))),
                  dur >= 0 ? dur / 1000.0 : -1,
                  err),
              a,
              where));
    }
  }

  /** OTel·Jaeger 스팬의 속성 밖 값(시작 µs·ms·오류). */
  private record Raw(
      String trace, String id, String parent, String name, long start, double ms, String err) {}

  /** OTel·Jaeger 속성 → 스팬(여러 계측 관례를 한 모양으로). */
  private static Span span(Raw r, Map<String, String> a, String where) {
    String name = r.name();
    String parent = r.parent();
    Map<String, String> meta = metadata(a);
    String kind = otelKind(a);
    String tool = first(a.getOrDefault("gen_ai.tool.name", ""), a.getOrDefault("tool.name", ""));
    if ("tool".equals(kind) && !tool.isEmpty()) {
      name = tool;
    }
    String model =
        "llm".equals(kind)
            ? first(
                a.getOrDefault("gen_ai.response.model", ""),
                a.getOrDefault("gen_ai.request.model", ""),
                a.getOrDefault("llm.model_name", ""),
                meta.getOrDefault("ls_model_name", ""))
            : "";
    return new Span(
        r.trace(),
        r.id(),
        parent == null || parent.matches("0*") ? "" : parent,
        name,
        kind,
        first(meta.getOrDefault("langgraph_node", ""), a.getOrDefault("langgraph.node", "")),
        (int)
            Math.max(
                0,
                num(
                    first(
                        meta.getOrDefault("langgraph_step", ""),
                        a.getOrDefault("langgraph.step", "")))),
        first(
            a.getOrDefault("session.id", ""),
            a.getOrDefault("gen_ai.conversation.id", ""),
            meta.getOrDefault("thread_id", ""),
            meta.getOrDefault("session_id", "")),
        model,
        r.start(),
        r.ms(),
        num(
            first(
                a.getOrDefault("gen_ai.usage.input_tokens", ""),
                a.getOrDefault("gen_ai.usage.prompt_tokens", ""),
                a.getOrDefault("llm.token_count.prompt", ""),
                a.getOrDefault("llm.usage.prompt_tokens", ""))),
        num(
            first(
                a.getOrDefault("gen_ai.usage.output_tokens", ""),
                a.getOrDefault("gen_ai.usage.completion_tokens", ""),
                a.getOrDefault("llm.token_count.completion", ""),
                a.getOrDefault("llm.usage.completion_tokens", ""))),
        num(
            first(
                a.getOrDefault("gen_ai.usage.cache_read.input_tokens", ""),
                a.getOrDefault("gen_ai.usage.cache_read_input_tokens", ""),
                a.getOrDefault("llm.token_count.prompt_details.cache_read", ""))),
        error(r.err()),
        where,
        "retriever".equals(kind) ? retrieved(a)[0] : -1,
        "retriever".equals(kind) ? retrieved(a)[1] : -1);
  }

  /** LangSmith 검색 런 출력 {@code {"documents":[{"page_content":…}]}} → {문서 수, 글자 수}(D-118). */
  private static long[] documents(String kind, Object outputs) {
    Object d = "retriever".equals(kind) ? TraceJson.object(outputs).get("documents") : null;
    if (!(d instanceof List<?> l)) {
      return new long[] {-1, -1};
    }
    long chars = 0;
    for (Object x : l) {
      Map<String, Object> m = TraceJson.object(x);
      chars += text(m.containsKey("page_content") ? m.get("page_content") : m.get("text")).length();
    }
    return new long[] {l.size(), chars};
  }

  /** OpenInference {@code retrieval.documents.<i>.document.content} → {문서 수, 글자 수}(D-118). */
  private static int[] retrieved(Map<String, String> a) {
    java.util.Set<String> idx = new java.util.HashSet<>();
    long chars = 0;
    for (Map.Entry<String, String> e : a.entrySet()) {
      String k = e.getKey();
      if (k.startsWith("retrieval.documents.")) {
        String rest = k.substring("retrieval.documents.".length());
        int dot = rest.indexOf('.');
        idx.add(dot < 0 ? rest : rest.substring(0, dot));
        if (k.endsWith(".document.content")) {
          chars += e.getValue().length();
        }
      }
    }
    return idx.isEmpty()
        ? new int[] {-1, -1}
        : new int[] {idx.size(), (int) Math.min(chars, Integer.MAX_VALUE)};
  }

  /** 메타데이터: OpenInference {@code metadata}(JSON 글)·LangSmith OTel {@code langsmith.metadata.*}. */
  private static Map<String, String> metadata(Map<String, String> a) {
    Map<String, String> m = new HashMap<>();
    String json = a.get("metadata");
    if (json != null && json.startsWith("{")) {
      try {
        TraceJson.object(TraceJson.parse(json)).forEach((k, v) -> m.put(k, str(v)));
      } catch (IllegalArgumentException e) {
        // 잘린 메타데이터는 무시한다
      }
    }
    a.forEach(
        (k, v) -> {
          if (k.startsWith("langsmith.metadata.")) {
            m.putIfAbsent(k.substring("langsmith.metadata.".length()), v);
          }
        });
    return m;
  }

  private static String otelKind(Map<String, String> a) {
    String oi = a.getOrDefault("openinference.span.kind", "").toLowerCase(Locale.ROOT);
    if (!oi.isEmpty()) {
      return kind(oi);
    }
    String ls = a.getOrDefault("langsmith.span.kind", "").toLowerCase(Locale.ROOT);
    if (!ls.isEmpty()) {
      return kind(ls);
    }
    String op = a.getOrDefault("gen_ai.operation.name", "").toLowerCase(Locale.ROOT);
    switch (op) {
      case "chat", "text_completion", "generate_content", "completion" -> {
        return "llm";
      }
      case "execute_tool" -> {
        return "tool";
      }
      case "invoke_agent", "create_agent" -> {
        return "agent";
      }
      default -> {}
    }
    String tl = a.getOrDefault("traceloop.span.kind", "").toLowerCase(Locale.ROOT);
    if (!tl.isEmpty()) {
      return switch (tl) {
        case "tool" -> "tool";
        case "agent" -> "agent";
        default -> "chain";
      };
    }
    if (a.keySet().stream()
        .anyMatch(k -> k.startsWith("gen_ai.usage.") || k.startsWith("llm.token_count."))) {
      return "llm";
    }
    return "other";
  }

  private static String kind(String k) {
    return switch (k) {
      case "llm", "chat_model", "chat" -> "llm";
      case "tool" -> "tool";
      case "chain", "workflow", "task", "prompt", "parser" -> "chain";
      case "agent" -> "agent";
      case "retriever" -> "retriever";
      case "embedding" -> "embedding";
      default -> "other";
    };
  }

  // ───────────────────────── 노드 물려받기 ─────────────────────────

  /** 노드·단계·스레드가 없는 스팬은 가장 가까운 조상 것을 쓴다. 트레이스 id 가 없으면 루트 id 로. */
  private static List<Span> inherit(List<Span> in) {
    Map<String, Span> byId = new HashMap<>();
    for (Span s : in) {
      if (!s.id().isEmpty()) {
        byId.put(s.id(), s);
      }
    }
    List<Span> out = new ArrayList<>(in.size());
    for (Span s : in) {
      out.add(inherited(s, byId));
    }
    return out;
  }

  private static Span inherited(Span s, Map<String, Span> byId) {
    List<Span> up = new ArrayList<>();
    Span at = s;
    while (!at.parent().isEmpty() && byId.containsKey(at.parent()) && up.size() < 64) {
      at = byId.get(at.parent());
      up.add(at);
    }
    Span withNode = up.stream().filter(x -> !x.node().isEmpty()).findFirst().orElse(null);
    String node = s.node();
    int step = s.step();
    if (node.isEmpty() && withNode != null) {
      node = withNode.node();
      step = withNode.step();
    }
    String thread = s.thread();
    if (thread.isEmpty()) {
      thread = up.stream().map(Span::thread).filter(t -> !t.isEmpty()).findFirst().orElse("");
    }
    String trace = s.trace();
    if (trace.isEmpty()) {
      trace = at.trace().isEmpty() ? at.id() : at.trace();
    }
    return s.withNode(node, step, thread, trace);
  }

  // ───────────────────────── 값 ─────────────────────────

  static String text(Object o) {
    return o instanceof String s ? s : o == null ? "" : str(o);
  }

  private static String str(Object o) {
    if (o == null) {
      return "";
    }
    if (o instanceof Double d && d == Math.rint(d) && !d.isInfinite()) {
      return String.valueOf(d.longValue());
    }
    return String.valueOf(o);
  }

  /** 오류 한 줄: 파이썬 트레이스백이 붙어 있으면 떼고(파일 경로를 싣지 않는다), 트레이스백뿐이면 마지막 줄(예외). */
  static String error(Object o) {
    String e = text(o).strip();
    int tb = e.indexOf("Traceback (most recent call last)");
    String one;
    if (tb > 0) {
      one = e.substring(0, tb).strip();
    } else if (tb == 0) {
      String[] lines = e.split("\\R");
      one = lines[lines.length - 1].strip();
    } else {
      int nl = e.indexOf('\n');
      one = nl < 0 ? e : e.substring(0, nl).strip();
    }
    return one.length() > 200 ? one.substring(0, 200) + "…" : one;
  }

  static long num(Object o) {
    if (o instanceof Number n) {
      return n.longValue();
    }
    String s = text(o).strip();
    if (s.isEmpty()) {
      return -1;
    }
    try {
      return Long.parseLong(s);
    } catch (NumberFormatException e) {
      try {
        return (long) Double.parseDouble(s);
      } catch (NumberFormatException e2) {
        return -1;
      }
    }
  }

  /** ISO 시각 → 에포크 µs(시간대가 없으면 UTC). 모르면 0. */
  static long micros(Object o) {
    if (o instanceof Number n) {
      double v = n.doubleValue();
      // 초·밀리초·마이크로초 어느 것인지 크기로
      return v > 1e15 ? (long) v : v > 1e12 ? (long) (v * 1000) : (long) (v * 1_000_000);
    }
    String s = text(o).strip();
    if (s.isEmpty()) {
      return 0;
    }
    try {
      Instant i = Instant.parse(s);
      return i.getEpochSecond() * 1_000_000 + i.getNano() / 1000;
    } catch (DateTimeParseException e) {
      try {
        Instant i = java.time.OffsetDateTime.parse(s).toInstant();
        return i.getEpochSecond() * 1_000_000 + i.getNano() / 1000;
      } catch (DateTimeParseException e2) {
        try {
          Instant i = LocalDateTime.parse(s.replace(' ', 'T')).toInstant(ZoneOffset.UTC);
          return i.getEpochSecond() * 1_000_000 + i.getNano() / 1000;
        } catch (DateTimeParseException e3) {
          return 0;
        }
      }
    }
  }

  private static String first(String... xs) {
    for (String x : xs) {
      if (x != null && !x.isBlank()) {
        return x.strip();
      }
    }
    return "";
  }
}
