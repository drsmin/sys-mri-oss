package io.github.drsmin.sysmri.core.fix;

import io.github.drsmin.sysmri.core.text.Tr;
import java.util.List;
import java.util.Map;

/** 작업 카드 하나(D-125): 고치는 데 필요한 것을 한 곳에 — 다른 문서를 열지 않고 고칠 수 있게. */
final class FixCard {

  /** 카드에 보일 진입점 수. */
  private static final int ENTRIES = 5;

  private FixCard() {}

  static void write(StringBuilder sb, FixPlan p, FixTask t, FixSource src) {
    sb.append("### ")
        .append(FixMarkdown.code(t.id()))
        .append(" — ")
        .append(FixText.v(t.title()))
        .append("\n\n");
    sb.append(Tr.t("- **분야·규칙**: "))
        .append(FixText.area(t.area()))
        .append(" · `")
        .append(t.rule())
        .append('`')
        .append(t.ref().isEmpty() ? "" : " (" + FixText.v(t.ref()) + ")")
        .append(t.variant().isEmpty() ? "" : Tr.f(" · 갈래 `{0}`", t.variant()))
        .append('\n');
    sb.append(Tr.t("- **중요도·확인**: "))
        .append(FixText.v(t.level()))
        .append(" · ")
        .append(FixText.v(t.certainty()))
        .append(t.inferred() ? Tr.t(" — 고치기 전에 맞는지 먼저 판단") : "")
        .append('\n');
    if (!t.status().isEmpty()) {
      String from = p.changedFrom().getOrDefault(t.id(), "");
      sb.append(Tr.t("- **지난 판 대비**: "))
          .append(FixMarkdown.status(t).trim())
          .append(from.isEmpty() ? "" : Tr.f(" (지난 ID {0})", FixMarkdown.code(from)))
          .append('\n');
    }
    sb.append(Tr.t("- **위치**: ")).append(FixMarkdown.code(t.location()));
    if (!t.target().isEmpty()) {
      sb.append(Tr.f(" · 대상 {0}", FixMarkdown.code(FixText.v(t.target()))));
    }
    sb.append('\n');
    sb.append(Tr.t("- **근거**: ")).append(oneLine(FixText.v(t.evidence()))).append('\n');
    if (!t.note().isEmpty()) {
      sb.append(Tr.t("- **덧붙임**: ")).append(oneLine(FixText.v(t.note()))).append('\n');
    }
    String anchor = src.anchor(t);
    if (!anchor.isEmpty()) {
      sb.append(Tr.t("- **찾을 줄**: ")).append(FixMarkdown.code(anchor)).append('\n');
    }
    entries(sb, t.entries());
    sb.append(Tr.t("- **왜 문제**: ")).append(oneLine(FixText.v(t.why()))).append('\n');
    sb.append(Tr.t("- **수정 방향**: ")).append(oneLine(FixText.v(t.advice()))).append('\n');
    verify(sb, p, t);
    snippet(sb, t, src);
    sb.append('\n');
  }

  private static void entries(StringBuilder sb, List<String> entries) {
    if (entries.isEmpty()) {
      return;
    }
    sb.append(Tr.t("- **닿는 진입점·테이블**: "))
        .append(String.join(", ", FixMarkdown.head(entries, ENTRIES)))
        .append(entries.size() > ENTRIES ? Tr.f(" 외 {0}", entries.size() - ENTRIES) : "")
        .append('\n');
  }

  private static void verify(StringBuilder sb, FixPlan p, FixTask t) {
    Map<String, Object> mcp = FixVerify.mcp(t);
    sb.append(Tr.t("- **확인**: "))
        .append(FixMarkdown.code(FixVerify.cli(p, t)))
        .append(Tr.t(" 의 findings 에 이 위치·근거가 없으면 해소(정확한 판정은 §3) · MCP `"))
        .append(mcp.get("tool"))
        .append("` ")
        .append(FixMarkdown.code(args(mcp.get("args"))))
        .append('\n');
  }

  private static String args(Object o) {
    StringBuilder sb = new StringBuilder("{");
    if (o instanceof Map<?, ?> m) {
      m.forEach(
          (k, v) ->
              sb.append(sb.length() > 1 ? ", " : "")
                  .append('"')
                  .append(k)
                  .append("\": \"")
                  .append(String.valueOf(v).replace("\"", "\\\""))
                  .append('"'));
    }
    return sb.append('}').toString();
  }

  private static void snippet(StringBuilder sb, FixTask t, FixSource src) {
    if (FixSource.hidden(t)) {
      sb.append(Tr.t("- 원문: 비밀값 소견이라 싣지 않는다(위치로 연다).")).append('\n');
      return;
    }
    List<String> lines = src.snippet(t);
    if (lines.isEmpty()) {
      return;
    }
    String fence = lines.stream().anyMatch(l -> l.contains("```")) ? "~~~~" : "```";
    // 줄 번호가 붙어 있어 언어 강조는 하지 않는다
    sb.append('\n').append(fence).append("text\n");
    lines.forEach(l -> sb.append(l).append('\n'));
    sb.append(fence).append('\n');
  }

  private static String oneLine(String s) {
    return s.replace("\n", " ").strip();
  }
}
