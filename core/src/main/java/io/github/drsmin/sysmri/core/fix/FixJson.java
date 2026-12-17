package io.github.drsmin.sysmri.core.fix;

import io.github.drsmin.sysmri.core.agent.TraceJson;
import io.github.drsmin.sysmri.core.text.Tr;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 작업 지시서의 기계 판독 판(D-125, {@code sysmri-fix-plan/1}). 코드 에이전트·CI 가 읽고, 다음 분석이 {@code --prev} 로 받아
 * 해소를 가린다. MCP {@code fix_plan} 답도 같은 지도.
 */
public final class FixJson {

  private FixJson() {}

  /** 지도(MCP·CLI 공용). {@code limit} 은 작업 행 수(요약은 전체). */
  public static Map<String, Object> answer(FixPlan p, FixSource src, int limit) {
    return answer(p, src, limit, false);
  }

  /** {@code prompts} 면 작업마다 붙여 넣을 프롬프트({@link FixPrompt}, D-152)도 싣는다(웹 "에이전트 작업" 화면). */
  public static Map<String, Object> answer(FixPlan p, FixSource src, int limit, boolean prompts) {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("format", FixPlan.FORMAT);
    m.put("meta", meta(p.meta()));
    m.put("filter", new LinkedHashMap<>(p.filter()));
    m.put("summary", summary(p));
    List<Object> rows = new ArrayList<>();
    p.tasks().stream()
        .limit(Math.max(0, limit))
        .forEach(
            t -> {
              Map<String, Object> r = task(p, t, src);
              if (prompts) {
                r.put("prompt", FixPrompt.of(p, t, src));
              }
              rows.add(r);
            });
    m.put("tasks", rows);
    List<Object> gone = new ArrayList<>();
    for (FixTask t : p.resolved()) {
      Map<String, Object> r = new LinkedHashMap<>();
      r.put("id", t.id());
      r.put("area", t.area().id());
      r.put("rule", t.rule());
      r.put("title", FixText.v(t.title()));
      r.put("location", t.location());
      gone.add(r);
    }
    m.put("resolved", gone);
    return m;
  }

  public static String write(FixPlan p, FixSource src) {
    return TraceJson.write(answer(p, src, Integer.MAX_VALUE)) + "\n";
  }

  private static Map<String, Object> summary(FixPlan p) {
    Map<String, Object> s = new LinkedHashMap<>();
    s.put("total", p.tasks().size());
    s.put("byLevel", new LinkedHashMap<>(FixText.keys(p.byLevel())));
    s.put("byCertainty", new LinkedHashMap<>(FixText.keys(p.byCertainty())));
    s.put("byArea", new LinkedHashMap<>(p.byArea()));
    s.put("open", p.open().size());
    s.put("decided", p.count("decided"));
    s.put("human", p.count("human"));
    if (p.hasPrevious()) {
      Map<String, Object> prev = new LinkedHashMap<>();
      prev.put("file", p.previousFile());
      prev.put("resolved", p.resolved().size());
      prev.put("open", p.count("open"));
      prev.put("changed", p.count("changed"));
      prev.put("new", p.count("new"));
      prev.put("decided", p.count("decided"));
      prev.put("human", p.count("human"));
      s.put("previous", prev);
    }
    return s;
  }

  private static Map<String, Object> task(FixPlan p, FixTask t, FixSource src) {
    Map<String, Object> r = new LinkedHashMap<>();
    r.put("id", t.id());
    r.put("area", t.area().id());
    r.put("rule", t.rule());
    putIf(r, "variant", t.variant());
    r.put("title", FixText.v(t.title()));
    putIf(r, "ref", FixText.v(t.ref()));
    r.put("level", FixText.v(t.level()));
    r.put("certainty", FixText.v(t.certainty()));
    r.put("path", t.path());
    r.put("line", t.line());
    putIf(r, "target", FixText.v(t.target()));
    r.put("evidence", FixText.v(t.evidence()));
    putIf(r, "note", FixText.v(t.note()));
    putIf(r, "anchor", src.anchor(t));
    r.put("why", FixText.v(t.why()));
    r.put("advice", FixText.v(t.advice()));
    if (!t.entries().isEmpty()) {
      r.put("entries", new ArrayList<>(t.entries()));
    }
    r.put("key", t.key());
    putIf(r, "status", t.status());
    putIf(r, "changedFrom", p.changedFrom().getOrDefault(t.id(), ""));
    putIf(r, "decision", FixText.decision(p.decision(t)));
    Map<String, Object> v = new LinkedHashMap<>();
    v.put("cli", FixVerify.cli(p, t));
    v.put("mcp", FixVerify.mcp(t));
    r.put("verify", v);
    return r;
  }

  private static void putIf(Map<String, Object> m, String k, String v) {
    if (v != null && !v.isEmpty()) {
      m.put(k, v);
    }
  }

  /** 머리 정보: 영어 판이면 열쇠는 YAML 과 같은 영어 이름, 값은 영어(D-151). */
  private static Map<String, String> meta(Map<String, String> meta) {
    Map<String, String> out = new LinkedHashMap<>();
    meta.forEach(
        (k, v) ->
            out.put(Tr.active() ? FixMarkdown.yamlKey(k).replace("\"", "") : k, FixText.v(v)));
    return out;
  }

  /** 지난 판 읽기. 형식이 다르면 거절한다. */
  public static FixPlan parse(String text) {
    Map<String, Object> m;
    try {
      m = TraceJson.object(TraceJson.parse(text));
    } catch (RuntimeException e) {
      throw new IllegalArgumentException("작업 지시서 JSON 이 아니다: " + e.getMessage(), e);
    }
    if (!FixPlan.FORMAT.equals(TraceJson.text(m.get("format")))) {
      throw new IllegalArgumentException(
          "작업 지시서 JSON 형식이 아니다(format="
              + TraceJson.text(m.get("format"))
              + ", 기대 "
              + FixPlan.FORMAT
              + ")");
    }
    List<FixTask> tasks = new ArrayList<>();
    for (Object o : TraceJson.array(m.get("tasks"))) {
      tasks.add(task(TraceJson.object(o)));
    }
    Map<String, String> meta = new LinkedHashMap<>();
    TraceJson.object(m.get("meta")).forEach((k, v) -> meta.put(k, TraceJson.text(v)));
    Map<String, String> filter = new LinkedHashMap<>();
    TraceJson.object(m.get("filter")).forEach((k, v) -> filter.put(k, TraceJson.text(v)));
    return new FixPlan(meta, filter, tasks, "", List.of(), Map.of(), Map.of());
  }

  private static FixTask task(Map<String, Object> r) {
    Object line = r.get("line");
    return new FixTask(
        TraceJson.text(r.get("id")),
        FixArea.of(TraceJson.text(r.get("area"))),
        TraceJson.text(r.get("rule")),
        TraceJson.text(r.get("variant")),
        TraceJson.text(r.get("title")),
        TraceJson.text(r.get("ref")),
        TraceJson.text(r.get("level")),
        TraceJson.text(r.get("certainty")),
        TraceJson.text(r.get("path")),
        line instanceof Number n ? n.intValue() : 0,
        TraceJson.text(r.get("target")),
        TraceJson.text(r.get("evidence")),
        TraceJson.text(r.get("note")),
        "",
        "",
        List.of(),
        TraceJson.text(r.get("key")),
        "");
  }
}
