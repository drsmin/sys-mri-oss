package io.github.drsmin.sysmri.core.quality;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 실행 커버리지 보고서(D-123, {@code --coverage}): JaCoCo XML·Cobertura XML(coverage.py {@code coverage
 * xml}·Istanbul cobertura)·lcov({@code lcov.info}). 파일 경로 → 줄 → 실행됨. 그래프 경로와는 꼬리(패키지 경로·상대 경로)로
 * 맞춘다.
 */
public final class QualityCoverage {

  private static final Pattern TAG =
      Pattern.compile("<(/?)(package|sourcefile|class|line)\\b([^>]*)>");
  private static final Pattern ATTR = Pattern.compile("([\\w-]+)=\"([^\"]*)\"");

  private final Map<String, Map<Integer, Boolean>> files;
  private final List<String> sources;

  private QualityCoverage(Map<String, Map<Integer, Boolean>> files, List<String> sources) {
    this.files = files;
    this.sources = List.copyOf(sources);
  }

  public static QualityCoverage none() {
    return new QualityCoverage(Map.of(), List.of());
  }

  public boolean empty() {
    return files.isEmpty();
  }

  /** 읽은 보고서 이름(형식). */
  public List<String> sources() {
    return sources;
  }

  public int fileCount() {
    return files.size();
  }

  public static QualityCoverage load(List<Path> paths) throws IOException {
    Map<String, Map<Integer, Boolean>> all = new TreeMap<>();
    List<String> names = new ArrayList<>();
    for (Path p : paths) {
      String text = Files.readString(p, StandardCharsets.UTF_8);
      String kind = parse(text, all);
      names.add(p.getFileName() + "(" + kind + ")");
    }
    return new QualityCoverage(all, names);
  }

  /** 글 하나를 읽어 {@code into} 에 더한다. 돌려주는 값은 형식 이름. */
  public static String parse(String text, Map<String, Map<Integer, Boolean>> into) {
    if (text.contains("<report") && text.contains("<sourcefile")) {
      jacoco(text, into);
      return "JaCoCo";
    }
    if (text.contains("<coverage") && text.contains("filename=")) {
      cobertura(text, into);
      return "Cobertura";
    }
    if (text.contains("SF:")) {
      lcov(text, into);
      return "lcov";
    }
    throw new IllegalArgumentException("커버리지 보고서 형식을 모른다(JaCoCo XML·Cobertura XML·lcov 만 받는다)");
  }

  public static QualityCoverage of(String text) {
    Map<String, Map<Integer, Boolean>> m = new TreeMap<>();
    String kind = parse(text, m);
    return new QualityCoverage(m, List.of(kind));
  }

  private static Map<String, String> attrs(String s) {
    Map<String, String> m = new HashMap<>();
    Matcher a = ATTR.matcher(s);
    while (a.find()) {
      m.put(a.group(1), a.group(2));
    }
    return m;
  }

  private static void jacoco(String text, Map<String, Map<Integer, Boolean>> into) {
    Matcher t = TAG.matcher(text);
    String pkg = "";
    Map<Integer, Boolean> cur = null;
    while (t.find()) {
      boolean end = !t.group(1).isEmpty();
      Map<String, String> a = attrs(t.group(3));
      switch (t.group(2)) {
        case "package" -> pkg = end ? "" : a.getOrDefault("name", "");
        case "sourcefile" ->
            cur =
                end
                    ? null
                    : into.computeIfAbsent(
                        (pkg.isEmpty() ? "" : pkg + "/") + a.get("name"), k -> new TreeMap<>());
        case "line" -> {
          if (cur != null && a.containsKey("nr")) {
            cur.merge(num(a.get("nr")), num(a.getOrDefault("ci", "0")) > 0, Boolean::logicalOr);
          }
        }
        default -> {}
      }
    }
  }

  private static void cobertura(String text, Map<String, Map<Integer, Boolean>> into) {
    Matcher t = TAG.matcher(text);
    Map<Integer, Boolean> cur = null;
    while (t.find()) {
      boolean end = !t.group(1).isEmpty();
      Map<String, String> a = attrs(t.group(3));
      if (t.group(2).equals("class")) {
        cur =
            end || a.get("filename") == null
                ? null
                : into.computeIfAbsent(a.get("filename").replace('\\', '/'), k -> new TreeMap<>());
      } else if (t.group(2).equals("line") && cur != null && a.containsKey("number")) {
        cur.merge(num(a.get("number")), num(a.getOrDefault("hits", "0")) > 0, Boolean::logicalOr);
      }
    }
  }

  private static void lcov(String text, Map<String, Map<Integer, Boolean>> into) {
    Map<Integer, Boolean> cur = null;
    for (String line : text.split("\\R")) {
      if (line.startsWith("SF:")) {
        cur =
            into.computeIfAbsent(line.substring(3).trim().replace('\\', '/'), k -> new TreeMap<>());
      } else if (line.startsWith("DA:") && cur != null) {
        String[] p = line.substring(3).split(",");
        if (p.length >= 2) {
          cur.merge(num(p[0]), num(p[1]) > 0, Boolean::logicalOr);
        }
      } else if (line.startsWith("end_of_record")) {
        cur = null;
      }
    }
  }

  private static int num(String s) {
    try {
      return (int) Math.min(Integer.MAX_VALUE, Long.parseLong(s.trim()));
    } catch (NumberFormatException e) {
      return 0;
    }
  }

  /** 그래프 경로의 줄 지도(보고서에 없으면 null). 꼬리가 가장 길게 맞는 것. */
  Map<Integer, Boolean> lines(String path) {
    String p = path.replace('\\', '/');
    String best = null;
    for (String k : files.keySet()) {
      boolean hit = k.equals(p) || p.endsWith("/" + k) || k.endsWith("/" + p);
      if (hit && (best == null || k.length() > best.length())) {
        best = k;
      }
    }
    return best == null ? null : files.get(best);
  }

  /** 줄 범위(끝 포함)의 {실행된 줄, 실행 가능한 줄}. 보고서에 없는 파일이면 null. */
  int[] range(String path, int from, int to) {
    Map<Integer, Boolean> m = lines(path);
    if (m == null) {
      return null;
    }
    int covered = 0;
    int total = 0;
    for (Map.Entry<Integer, Boolean> e : m.entrySet()) {
      if (e.getKey() >= from && e.getKey() <= to) {
        total++;
        covered += e.getValue() ? 1 : 0;
      }
    }
    return new int[] {covered, total};
  }
}
