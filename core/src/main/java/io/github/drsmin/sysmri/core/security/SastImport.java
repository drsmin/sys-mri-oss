package io.github.drsmin.sysmri.core.security;

import io.github.drsmin.sysmri.core.agent.TraceJson;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 외부 정적 분석 도구 결과 읽기(D-144). 형식은 내용으로 고른다.
 *
 * <ul>
 *   <li>SARIF 2.1.0({@code runs}) — Semgrep·SpotBugs(+FindSecBugs)·CodeQL 밖 대부분의 도구·SonarQube 가 내보낸
 *       것
 *   <li>SonarQube Web API JSON({@code api/issues/search} 의 {@code issues}·{@code
 *       api/hotspots/search} 의 {@code hotspots}) — SonarQube 서버는 SARIF 를 받기만 하고 내보내지 않는다
 *   <li>{@code sysmri-ext/1} CSV(머리 {@code tool,file,line,rule,cwe,level,message}) — SARIF 를 못 내는
 *       도구(엑셀 보고서만 주는 상용 도구)를 사람이 옮겨 적는 틀
 * </ul>
 *
 * 보안과 상관없는 결과(코드 냄새·버그)는 {@link Batch#skipped} 로 세고 버린다. 억제(suppressions)·해결된 것은 {@link
 * Batch#suppressed}.
 */
public final class SastImport {

  /** 결과 하나. level 은 error·warning·note. */
  public record Result(
      String tool,
      String ruleId,
      String ruleName,
      String cwe,
      String level,
      String uri,
      int line,
      String message,
      String category) {}

  /** 한 도구 실행분. */
  public record Batch(
      String tool,
      String version,
      String source,
      List<Result> results,
      int total,
      int skipped,
      int suppressed) {

    public Batch {
      results = List.copyOf(results);
    }
  }

  private static final Pattern CWE = Pattern.compile("(?i)\\bCWE[-_ :]?(\\d{1,4})\\b");

  private SastImport() {}

  /** 파일 내용 하나 → 도구별 묶음(SARIF 는 run 마다 하나). */
  public static List<Batch> read(String source, String text) {
    String t = text.startsWith("﻿") ? text.substring(1) : text;
    String head = t.stripLeading();
    if (head.startsWith("{")) {
      Map<String, Object> root = TraceJson.object(TraceJson.parse(head));
      if (root.containsKey("runs")) {
        return sarif(source, root);
      }
      if (root.containsKey("issues") || root.containsKey("hotspots")) {
        return List.of(sonar(source, root));
      }
      throw new IllegalArgumentException(
          source + ": SARIF(runs)·SonarQube(issues·hotspots) JSON 이 아니다");
    }
    return List.of(csv(source, t));
  }

  // ── SARIF ──

  /** 한 도구 실행분을 모으는 중. */
  private static final class Acc {
    final List<Result> results = new ArrayList<>();
    int total;
    int skipped;
    int suppressed;

    Batch batch(String tool, String version, String source) {
      return new Batch(tool, version, source, results, total, skipped, suppressed);
    }
  }

  private static List<Batch> sarif(String source, Map<String, Object> root) {
    List<Batch> out = new ArrayList<>();
    for (Object o : TraceJson.array(root.get("runs"))) {
      out.add(sarifRun(source, TraceJson.object(o)));
    }
    return out;
  }

  private static Batch sarifRun(String source, Map<String, Object> run) {
    Map<String, Object> toolObj = TraceJson.object(run.get("tool"));
    Map<String, Object> driver = TraceJson.object(toolObj.get("driver"));
    String tool = toolName(TraceJson.text(driver.get("name")));
    String version =
        first(TraceJson.text(driver.get("semanticVersion")), TraceJson.text(driver.get("version")));
    List<Object> ruleList = new ArrayList<>(TraceJson.array(driver.get("rules")));
    for (Object ext : TraceJson.array(toolObj.get("extensions"))) {
      ruleList.addAll(TraceJson.array(TraceJson.object(ext).get("rules")));
    }
    Map<String, Map<String, Object>> rules = new LinkedHashMap<>();
    List<Map<String, Object>> byIndex = new ArrayList<>();
    for (Object r : ruleList) {
      Map<String, Object> rule = TraceJson.object(r);
      rules.putIfAbsent(TraceJson.text(rule.get("id")), rule);
      byIndex.add(rule);
    }
    Acc acc = new Acc();
    for (Object ro : TraceJson.array(run.get("results"))) {
      acc.total++;
      Map<String, Object> res = TraceJson.object(ro);
      if (!TraceJson.array(res.get("suppressions")).isEmpty()
          || "absent".equals(TraceJson.text(res.get("baselineState")))) {
        acc.suppressed++;
        continue;
      }
      Result r = sarifResult(tool, res, rule(res, rules, byIndex));
      if (r == null) {
        acc.skipped++;
      } else {
        acc.results.add(r);
      }
    }
    return acc.batch(tool, version, source);
  }

  /** 결과가 가리키는 규칙(ruleId, 없으면 ruleIndex). 모르면 빈 것. */
  private static Map<String, Object> rule(
      Map<String, Object> res,
      Map<String, Map<String, Object>> rules,
      List<Map<String, Object>> byIndex) {
    Map<String, Object> rule = rules.get(TraceJson.text(res.get("ruleId")));
    if (rule == null && res.get("ruleIndex") instanceof Number n && n.intValue() < byIndex.size()) {
      rule = byIndex.get(n.intValue());
    }
    return rule == null ? Map.of() : rule;
  }

  /** 보안 결과면 결과 하나, 아니면 null. */
  private static Result sarifResult(
      String tool, Map<String, Object> res, Map<String, Object> rule) {
    String ruleId = first(TraceJson.text(res.get("ruleId")), TraceJson.text(rule.get("id")));
    String level = lowConfidence(rule, sarifLevel(res, rule));
    String cwe = first(cwe(res), cwe(rule), cweOf(ruleId));
    String shortText = TraceJson.text(TraceJson.object(rule.get("shortDescription")).get("text"));
    String name = first(TraceJson.text(rule.get("name")), shortText);
    String category = category(rule);
    if (!security(tool, ruleId, name, cwe, category)) {
      return null;
    }
    String message =
        first(TraceJson.text(TraceJson.object(res.get("message")).get("text")), shortText);
    Map<String, Object> loc =
        TraceJson.object(
            TraceJson.object(
                    TraceJson.array(res.get("locations")).stream().findFirst().orElse(null))
                .get("physicalLocation"));
    String uri = TraceJson.text(TraceJson.object(loc.get("artifactLocation")).get("uri"));
    return new Result(
        tool,
        ruleId,
        name,
        cwe,
        level,
        normalize(uri),
        line(TraceJson.object(loc.get("region")).get("startLine")),
        oneLine(message),
        category);
  }

  private static String sarifLevel(Map<String, Object> res, Map<String, Object> rule) {
    String l = TraceJson.text(res.get("level"));
    if (l.isEmpty()) {
      l = TraceJson.text(TraceJson.object(rule.get("defaultConfiguration")).get("level"));
    }
    Object sev = TraceJson.object(rule.get("properties")).get("security-severity");
    if (l.isEmpty() && sev != null) {
      double s;
      try {
        s = Double.parseDouble(String.valueOf(sev));
      } catch (NumberFormatException e) {
        s = 0;
      }
      l = s >= 7 ? "error" : s >= 4 ? "warning" : "note";
    }
    return switch (l) {
      case "error" -> "error";
      case "note", "none" -> "note";
      default -> "warning";
    };
  }

  /** 도구가 스스로 "LOW CONFIDENCE"(Semgrep)라 밝힌 규칙은 한 단계 낮춘다(대응 규칙이 없을 때만 중요도에 쓰인다). */
  private static String lowConfidence(Map<String, Object> rule, String level) {
    Map<String, Object> props = TraceJson.object(rule.get("properties"));
    boolean low =
        TraceJson.array(props.get("tags")).stream()
            .anyMatch(t -> TraceJson.text(t).equalsIgnoreCase("LOW CONFIDENCE"));
    if (!low) {
      return level;
    }
    return level.equals("error") ? "warning" : "note";
  }

  private static String cwe(Map<String, Object> m) {
    StringBuilder sb = new StringBuilder();
    Map<String, Object> props = TraceJson.object(m.get("properties"));
    for (Object tag : TraceJson.array(props.get("tags"))) {
      sb.append(' ').append(TraceJson.text(tag));
    }
    Object c = props.get("cwe");
    if (c != null) {
      sb.append(' ')
          .append(c instanceof List<?> l ? String.join(" ", strings(l)) : String.valueOf(c));
    }
    for (String key : List.of("relationships", "taxa")) {
      for (Object rel : TraceJson.array(m.get(key))) {
        Map<String, Object> r = TraceJson.object(rel);
        Map<String, Object> target = key.equals("taxa") ? r : TraceJson.object(r.get("target"));
        String comp = TraceJson.text(TraceJson.object(target.get("toolComponent")).get("name"));
        String id = TraceJson.text(target.get("id"));
        if (comp.equalsIgnoreCase("CWE") && !id.isEmpty()) {
          sb.append(" CWE-").append(id.replaceFirst("(?i)^CWE-?", ""));
        }
      }
    }
    return cweOf(sb.toString());
  }

  private static List<String> strings(List<?> l) {
    return l.stream().map(String::valueOf).toList();
  }

  private static String category(Map<String, Object> rule) {
    Map<String, Object> props = TraceJson.object(rule.get("properties"));
    StringBuilder sb = new StringBuilder(TraceJson.text(props.get("category")));
    for (Object tag : TraceJson.array(props.get("tags"))) {
      sb.append(' ').append(TraceJson.text(tag));
    }
    if (props.get("security-severity") != null) {
      sb.append(" security");
    }
    return sb.toString().trim();
  }

  /** 보안 결과인가: 대응 규칙이 있거나 CWE·security 표지·보안 도구. */
  private static boolean security(
      String tool, String ruleId, String name, String cwe, String category) {
    if (!cwe.isEmpty() || category.toLowerCase(Locale.ROOT).contains("secur")) {
      return true;
    }
    if (SastMapping.rule("", ruleId, name, "") != SastRule.EXTERNAL) {
      return true;
    }
    String t = tool.toLowerCase(Locale.ROOT);
    return t.contains("findsecbugs") || t.contains("sparrow") || t.contains("스패로우");
  }

  // ── SonarQube Web API ──

  private static Batch sonar(String source, Map<String, Object> root) {
    Acc acc = new Acc();
    for (Object o : TraceJson.array(root.get("issues"))) {
      sonarIssue(TraceJson.object(o), acc);
    }
    for (Object o : TraceJson.array(root.get("hotspots"))) {
      sonarHotspot(TraceJson.object(o), acc);
    }
    return acc.batch("SonarQube", "", source);
  }

  private static void sonarIssue(Map<String, Object> i, Acc acc) {
    acc.total++;
    String status = TraceJson.text(i.get("status"));
    if (!TraceJson.text(i.get("resolution")).isEmpty()
        || "CLOSED".equals(status)
        || "RESOLVED".equals(status)) {
      acc.suppressed++;
      return;
    }
    String type = TraceJson.text(i.get("type"));
    String rule = TraceJson.text(i.get("rule"));
    String security = securityImpact(i); // 새 분류(impacts)의 보안 심각도, 없으면 null
    boolean sec =
        "VULNERABILITY".equals(type) || "SECURITY_HOTSPOT".equals(type) || security != null;
    if (!sec && SastMapping.rule("", rule, "", "") == SastRule.EXTERNAL) {
      acc.skipped++;
      return;
    }
    acc.results.add(
        new Result(
            "SonarQube",
            rule,
            "",
            cweOf(String.join(" ", strings(TraceJson.array(i.get("tags"))))),
            sonarLevel(security != null ? security : TraceJson.text(i.get("severity"))),
            normalize(component(TraceJson.text(i.get("component")))),
            line(i.get("line")),
            oneLine(TraceJson.text(i.get("message"))),
            type));
  }

  private static String securityImpact(Map<String, Object> i) {
    for (Object x : TraceJson.array(i.get("impacts"))) {
      Map<String, Object> im = TraceJson.object(x);
      if ("SECURITY".equals(TraceJson.text(im.get("softwareQuality")))) {
        return TraceJson.text(im.get("severity"));
      }
    }
    return null;
  }

  private static void sonarHotspot(Map<String, Object> h, Acc acc) {
    acc.total++;
    String resolution = TraceJson.text(h.get("resolution"));
    if ("SAFE".equals(resolution) || "ACKNOWLEDGED".equals(resolution)) {
      acc.suppressed++;
      return;
    }
    String cat = TraceJson.text(h.get("securityCategory"));
    acc.results.add(
        new Result(
            "SonarQube",
            first(TraceJson.text(h.get("ruleKey")), "hotspot:" + cat),
            cat,
            "",
            sonarLevel(TraceJson.text(h.get("vulnerabilityProbability"))),
            normalize(component(TraceJson.text(h.get("component")))),
            line(h.get("line")),
            oneLine(TraceJson.text(h.get("message"))),
            "SECURITY_HOTSPOT " + cat));
  }

  private static int line(Object o) {
    return o instanceof Number n ? n.intValue() : 0;
  }

  private static String component(String c) {
    int colon = c.indexOf(':');
    return colon < 0 ? c : c.substring(colon + 1);
  }

  private static String sonarLevel(String sev) {
    return switch (sev.toUpperCase(Locale.ROOT)) {
      case "BLOCKER", "CRITICAL", "HIGH" -> "error";
      case "MAJOR", "MEDIUM" -> "warning";
      default -> "note";
    };
  }

  // ── sysmri-ext/1 CSV ──

  private static Batch csv(String source, String text) {
    List<List<String>> rows = Csv.parse(text);
    if (rows.isEmpty()) {
      return new Batch("unknown", "", source, List.of(), 0, 0, 0);
    }
    List<String> head = rows.get(0).stream().map(h -> h.trim().toLowerCase(Locale.ROOT)).toList();
    int file = head.indexOf("file");
    if (file < 0 || head.indexOf("rule") < 0) {
      throw new IllegalArgumentException(
          source + ": CSV 머리에 tool,file,line,rule,cwe,level,message 가 있어야 한다(sysmri-ext/1)");
    }
    List<Result> results = new ArrayList<>();
    String toolName = "";
    for (List<String> r : rows.subList(1, rows.size())) {
      if (r.stream().allMatch(String::isBlank)) {
        continue;
      }
      String tool = toolName(first(cell(r, head, "tool"), "외부 도구"));
      toolName = toolName.isEmpty() ? tool : toolName;
      String rule = cell(r, head, "rule");
      int line;
      try {
        line = Integer.parseInt(cell(r, head, "line").trim());
      } catch (NumberFormatException e) {
        line = 0;
      }
      String level = cell(r, head, "level").trim().toLowerCase(Locale.ROOT);
      level =
          switch (level) {
            case "error", "high", "높음", "상", "critical", "blocker" -> "error";
            case "note", "low", "참고", "하", "info", "minor" -> "note";
            default -> "warning";
          };
      results.add(
          new Result(
              tool,
              rule,
              cell(r, head, "name"),
              first(cweOf(cell(r, head, "cwe")), cweOf(rule)),
              level,
              normalize(cell(r, head, "file")),
              line,
              oneLine(cell(r, head, "message")),
              "security"));
    }
    return new Batch(
        toolName.isEmpty() ? "외부 도구" : toolName, "", source, results, results.size(), 0, 0);
  }

  private static String cell(List<String> r, List<String> head, String name) {
    int i = head.indexOf(name);
    return i < 0 || i >= r.size() ? "" : r.get(i);
  }

  // ── 공통 ──

  /** 글 속 첫 CWE 번호("CWE-89"), 없으면 빈 문자열. */
  static String cweOf(String s) {
    Matcher m = CWE.matcher(s == null ? "" : s);
    return m.find() ? "CWE-" + Integer.parseInt(m.group(1)) : "";
  }

  /** 도구 이름 다듬기(SpotBugs SARIF 는 driver 가 "SpotBugs"). */
  static String toolName(String raw) {
    String t = raw.trim();
    return t.isEmpty() ? "외부 도구" : t.replaceAll("[\\s:]+", "-");
  }

  /** URI → 경로(file: 떼고, %xx 풀고, \ → /, ./ 떼기). */
  static String normalize(String uri) {
    String u = uri.trim();
    if (u.regionMatches(true, 0, "file:", 0, 5)) {
      u = u.substring(5).replaceFirst("^/+", "/");
      u = u.replaceFirst("^/([A-Za-z]:)", "$1");
    }
    try {
      u = URLDecoder.decode(u.replace("+", "%2B"), StandardCharsets.UTF_8);
    } catch (IllegalArgumentException e) {
      // 그대로
    }
    u = u.replace('\\', '/');
    while (u.startsWith("./")) {
      u = u.substring(2);
    }
    return u;
  }

  static String oneLine(String s) {
    String t = s.replaceAll("\\s+", " ").trim();
    return t.length() > 300 ? t.substring(0, 297) + "..." : t;
  }

  private static String first(String... s) {
    for (String x : s) {
      if (x != null && !x.isEmpty()) {
        return x;
      }
    }
    return "";
  }

  /** 따옴표·줄 바꿈 든 칸을 받는 작은 CSV 읽기. */
  static final class Csv {
    private final String text;
    private final List<List<String>> rows = new ArrayList<>();
    private List<String> row = new ArrayList<>();
    private final StringBuilder cell = new StringBuilder();
    private int i;

    private Csv(String text) {
      this.text = text;
    }

    static List<List<String>> parse(String text) {
      Csv c = new Csv(text);
      c.run();
      return c.rows;
    }

    private void run() {
      while (i < text.length()) {
        char c = text.charAt(i++);
        if (c == '"') {
          quoted();
        } else if (c == ',') {
          endCell();
        } else if (c == '\n' || c == '\r') {
          if (c == '\r' && peek('\n')) {
            i++;
          }
          endRow();
        } else {
          cell.append(c);
        }
      }
      if (cell.length() > 0 || !row.isEmpty()) {
        endRow();
      }
    }

    /** 여는 따옴표 뒤부터 닫는 따옴표까지("" 는 따옴표 하나). */
    private void quoted() {
      while (i < text.length()) {
        char c = text.charAt(i++);
        if (c != '"') {
          cell.append(c);
        } else if (peek('"')) {
          cell.append('"');
          i++;
        } else {
          return;
        }
      }
    }

    private boolean peek(char c) {
      return i < text.length() && text.charAt(i) == c;
    }

    private void endCell() {
      row.add(cell.toString());
      cell.setLength(0);
    }

    private void endRow() {
      endCell();
      rows.add(row);
      row = new ArrayList<>();
    }
  }
}
