package io.github.drsmin.sysmri.agent;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeSet;

/**
 * AS-IS 기준 TO-BE 검증 결과(D-096) — JUnit(방식 1)과 리플레이(방식 2)가 같은 모양으로 남긴다: 케이스마다 한 줄 JSON {@code {tx,
 * case, via, pass, input, expected, actual}}(가림을 뺀 값). 보고서는 거래별 케이스·통과·차이와, 차이난 케이스의 다른 자리(경로:
 * AS-IS → TO-BE).
 */
public final class ToBeResults {

  /** 케이스 하나의 결과. */
  public record Row(
      String tx,
      String id,
      String via,
      boolean pass,
      Object input,
      Object expected,
      Object actual) {}

  private final List<Row> rows;

  public ToBeResults(List<Row> rows) {
    this.rows = List.copyOf(rows);
  }

  public List<Row> rows() {
    return rows;
  }

  public int passed() {
    return (int) rows.stream().filter(Row::pass).count();
  }

  public int failed() {
    return rows.size() - passed();
  }

  @SuppressWarnings("unchecked")
  public static ToBeResults read(Path file) throws IOException {
    List<Row> out = new ArrayList<>();
    if (Files.isRegularFile(file)) {
      for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
        if (line.isBlank()) {
          continue;
        }
        Map<String, Object> m = (Map<String, Object>) JsonText.parse(line);
        out.add(
            new Row(
                String.valueOf(m.get("tx")),
                String.valueOf(m.get("case")),
                String.valueOf(m.getOrDefault("via", "")),
                Boolean.TRUE.equals(m.get("pass")),
                m.get("input"),
                Canonical.of(m.get("expected")),
                Canonical.of(m.get("actual"))));
      }
    }
    return new ToBeResults(out);
  }

  static String line(Row r) {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("tx", r.tx());
    m.put("case", r.id());
    m.put("via", r.via());
    m.put("pass", r.pass());
    m.put("input", r.input());
    m.put("expected", r.expected());
    m.put("actual", r.actual());
    return AgentJson.write(m);
  }

  /** 두 값의 다른 자리: {@code 경로: AS-IS → TO-BE}(없는 쪽은 "없음"). */
  public static List<String> differences(Object expected, Object actual) {
    List<String> out = new ArrayList<>();
    diff("", expected, actual, out);
    return out;
  }

  private static void diff(String path, Object a, Object b, List<String> out) {
    if (Objects.equals(a, b)) {
      return;
    }
    if (a instanceof Map<?, ?> ma && b instanceof Map<?, ?> mb) {
      TreeSet<String> keys = new TreeSet<>();
      ma.keySet().forEach(k -> keys.add(String.valueOf(k)));
      mb.keySet().forEach(k -> keys.add(String.valueOf(k)));
      for (String k : keys) {
        diff(path.isEmpty() ? k : path + "." + k, ma.get(k), mb.get(k), out);
      }
      return;
    }
    if (a instanceof List<?> la && b instanceof List<?> lb && la.size() == lb.size()) {
      for (int i = 0; i < la.size(); i++) {
        diff(path + "[" + i + "]", la.get(i), lb.get(i), out);
      }
      return;
    }
    if (a instanceof List<?> la && b instanceof List<?> lb) {
      // 길이가 다른 목록(조회 결과 행): 어느 원소가 빠졌고 더 있는지
      List<Object> missing = new ArrayList<>(la);
      lb.forEach(missing::remove);
      List<Object> extra = new ArrayList<>(lb);
      la.forEach(extra::remove);
      out.add(path + ": 원소 " + la.size() + "개 → " + lb.size() + "개");
      missing.forEach(x -> out.add(path + "[] 빠짐: " + show(x)));
      extra.forEach(x -> out.add(path + "[] 더 있음: " + show(x)));
      return;
    }
    out.add(path + ": " + show(a) + " → " + show(b));
  }

  private static String show(Object v) {
    if (v == null) {
      return "없음";
    }
    String s = AgentJson.write(v);
    return s.length() > 160 ? s.substring(0, 157) + "…" : s;
  }

  /**
   * 결과 보고서(마크다운).
   *
   * @param title 제목 뒤에 붙일 말(어느 방식으로 돌렸나)
   * @param records 케이스 이름을 찾을 AS-IS 기록
   */
  public String markdown(String title, List<AsIsRecord> records) {
    Map<String, AsIsRecord> byKey = new LinkedHashMap<>();
    records.forEach(r -> byKey.put(r.key(), r));
    Map<String, List<Row>> groups = new LinkedHashMap<>();
    for (Row r : rows) {
      groups.computeIfAbsent(r.tx() + " " + r.via(), k -> new ArrayList<>()).add(r);
    }
    StringBuilder sb = new StringBuilder("# AS-IS 기준 TO-BE 검증 결과 — ").append(title).append("\n\n");
    sb.append(
        "기대값은 AS-IS 를 실제로 돌려 기록한 응답이다(SYS-MRI `asis-record`, LLM 없음). 차이는 매핑 파일의 이름·코드 대응과 가림을 거친 뒤에도 남은 것이다.\n\n");
    sb.append("| 거래 | 방식 | 케이스 | 통과 | 차이 |\n| --- | --- | ---: | ---: | ---: |\n");
    for (Map.Entry<String, List<Row>> e : groups.entrySet()) {
      Row first = e.getValue().get(0);
      AsIsRecord rec = byKey.get(first.tx());
      long ok = e.getValue().stream().filter(Row::pass).count();
      sb.append("| ")
          .append(rec == null ? first.tx() : rec.label() + " " + rec.name())
          .append(" | ")
          .append(via(first.via()))
          .append(" | ")
          .append(e.getValue().size())
          .append(" | ")
          .append(ok)
          .append(" | ")
          .append(e.getValue().size() - ok)
          .append(" |\n");
    }
    sb.append("| **합계** |  | **")
        .append(rows.size())
        .append("** | **")
        .append(passed())
        .append("** | **")
        .append(failed())
        .append("** |\n");
    for (Map.Entry<String, List<Row>> e : groups.entrySet()) {
      List<Row> bad = e.getValue().stream().filter(r -> !r.pass()).toList();
      if (bad.isEmpty()) {
        continue;
      }
      Row first = e.getValue().get(0);
      AsIsRecord rec = byKey.get(first.tx());
      sb.append("\n## ")
          .append(rec == null ? first.tx() : rec.label() + " " + rec.name())
          .append(" (")
          .append(via(first.via()))
          .append(") — 차이 ")
          .append(bad.size())
          .append("건\n\n");
      for (Row r : bad) {
        String label =
            rec == null
                ? ""
                : rec.cases().stream()
                    .filter(c -> c.id().equals(r.id()))
                    .map(AsIsRecord.Case::label)
                    .findFirst()
                    .orElse("");
        sb.append("- **")
            .append(r.id())
            .append("** ")
            .append(label)
            .append(" — 입력 `")
            .append(AgentJson.write(r.input()))
            .append("`\n");
        for (String d : differences(r.expected(), r.actual())) {
          sb.append("  - `").append(d.replace("`", "'")).append("`\n");
        }
      }
    }
    return sb.toString();
  }

  private static String via(String v) {
    return switch (v) {
      case "bean" -> "JUnit·빈 메서드";
      case "http" -> "JUnit·MockMvc";
      case "replay" -> "리플레이·HTTP";
      default -> v;
    };
  }
}
