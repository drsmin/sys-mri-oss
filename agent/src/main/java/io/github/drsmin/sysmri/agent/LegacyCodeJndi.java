package io.github.drsmin.sysmri.agent;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * 원본 자바 코드가 데이터소스를 직접 JNDI 로 찾는 곳(D-071): {@code InitialContext}·{@code Context}·Spring {@code
 * JndiTemplate} 의 {@code lookup("…")}, {@code JndiDataSourceLookup.getDataSource("…")}. 이름은 문자열
 * 그대로이거나 같은 소스 트리의 {@code static final String} 상수, 그 둘을 {@code +} 로 이은 식(D-081)으로 푼다(값이 여럿·없는 상수가
 * 끼면 못 푼 것으로 둔다). DataSource 로 캐스트하거나 {@code DataSource.class} 를 넘긴 조회, 타입이 안 보이면 이름이 jdbc·DS 같은 것만
 * 데이터소스로 본다.
 */
final class LegacyCodeJndi {

  /** 문자열 상수 식 조각: 문자열 그대로 또는 (한정) 이름. */
  private static final String PART =
      "(?:\"(?:[^\"\\\\]|\\\\.)*\"|[A-Za-z_$][\\w$]*(?:\\.[A-Za-z_$][\\w$]*)*)";

  /** {@code +} 로 이은 상수 식(D-081). */
  private static final String EXPR = PART + "(?:\\s*\\+\\s*" + PART + ")*";

  private static final Pattern LOOKUP =
      Pattern.compile(
          "\\.(lookup|getDataSource)\\s*\\(\\s*("
              + EXPR
              + ")\\s*(?:,\\s*([\\w.]+)\\.class\\s*)?\\)");
  private static final Pattern CAST =
      Pattern.compile("\\(\\s*([A-Z][\\w.]*)\\s*\\)\\s*[\\w.()\\s]*$");
  private static final Pattern CONST =
      Pattern.compile("\\bfinal\\s+String\\s+([A-Za-z_$][\\w$]*)\\s*=\\s*(" + EXPR + ")\\s*;");
  private static final Pattern PIECE = Pattern.compile(PART);

  /** 상수가 상수를 부르는 깊이 상한. */
  private static final int MAX_DEPTH = 4;

  private static final Pattern BLOCK = Pattern.compile("/\\*.*?\\*/", Pattern.DOTALL);
  private static final Pattern LINE = Pattern.compile("(?m)^\\s*//.*$");

  private LegacyCodeJndi() {}

  /** {@code src/main/java} 의 조회를 into 에 더한다. */
  static void read(Path legacyModule, List<LegacyDataSources.Jndi> into) throws IOException {
    Path java = legacyModule.resolve("src/main/java").toAbsolutePath().normalize();
    if (!Files.isDirectory(java)) {
      return;
    }
    List<Path> files;
    try (Stream<Path> s = Files.walk(java)) {
      files = s.filter(p -> p.toString().endsWith(".java")).sorted().toList();
    }
    Map<Path, String> jndiFiles = new java.util.LinkedHashMap<>();
    Map<String, Set<String>> constants = new HashMap<>();
    for (Path f : files) {
      String src = strip(source(f));
      Matcher c = CONST.matcher(src);
      while (c.find()) {
        constants.computeIfAbsent(c.group(1), k -> new LinkedHashSet<>()).add(c.group(2));
      }
      if (src.contains("javax.naming")
          || src.contains("JndiTemplate")
          || src.contains("JndiDataSourceLookup")) {
        jndiFiles.put(f, src);
      }
    }
    for (Map.Entry<Path, String> e : jndiFiles.entrySet()) {
      String rel = "src/main/java/" + java.relativize(e.getKey()).toString().replace('\\', '/');
      scan(rel, e.getValue(), constants, into);
    }
  }

  private static void scan(
      String file,
      String src,
      Map<String, Set<String>> constants,
      List<LegacyDataSources.Jndi> into) {
    // Context env = (Context) ctx.lookup("java:comp/env"); env.lookup("jdbc/X") 꼴이면 이름 앞에
    // java:comp/env/ 가 붙는다
    boolean envContext =
        Pattern.compile("lookup\\s*\\(\\s*\"java:comp/env/?\"").matcher(src).find();
    Matcher m = LOOKUP.matcher(src);
    while (m.find()) {
      boolean lookupApi = m.group(1).equals("getDataSource");
      if (lookupApi && !src.contains("JndiDataSourceLookup")) {
        continue;
      }
      String type = lookupApi ? "DataSource" : type(src, m);
      LegacyDataSources.Prop name = name(m.group(2), constants);
      int line = (int) src.substring(0, m.start()).chars().filter(ch -> ch == '\n').count() + 1;
      String kind = kind(src, lookupApi);
      // JndiDataSourceLookup 은 resourceRef 기본 true, java:comp/env 컨텍스트에서 찾으면 그 아래 이름, 나머지는 이름 그대로
      LegacyDataSources.Jndi j =
          new LegacyDataSources.Jndi(file + ":" + line, "", kind, name, lookupApi || envContext);
      if (LegacyDataSources.dataSource(j, type) && !duplicate(into, j)) {
        into.add(j);
      }
    }
  }

  /** 기대 타입: {@code X.class} 인자, 아니면 같은 문장의 캐스트. 없으면 빈 문자열. */
  private static String type(String src, Matcher m) {
    if (m.group(3) != null) {
      return m.group(3);
    }
    Matcher cast = CAST.matcher(src.substring(statementStart(src, m.start()), m.start()));
    return cast.find() ? cast.group(1) : "";
  }

  private static String kind(String src, boolean lookupApi) {
    if (lookupApi) {
      return "JndiDataSourceLookup.getDataSource";
    }
    return src.contains("JndiTemplate") && !src.contains("InitialContext")
        ? "JndiTemplate.lookup"
        : "InitialContext.lookup";
  }

  /** 같은 파일·같은 이름을 여러 번 찾으면 하나로. */
  private static boolean duplicate(List<LegacyDataSources.Jndi> into, LegacyDataSources.Jndi j) {
    String file = j.file().substring(0, j.file().lastIndexOf(':'));
    return into.stream()
        .anyMatch(
            o ->
                o.code()
                    && o.file().startsWith(file + ":")
                    && o.name().raw().equals(j.name().raw()));
  }

  /**
   * 조회 인자 → 이름. 문자열 그대로면 그 값, 상수·{@code +} 로 이은 식이면 같은 소스 트리의 {@code static final String} 상수로
   * 접는다(값이 여럿·없는 상수가 끼면 못 푼 것).
   */
  private static LegacyDataSources.Prop name(String expr, Map<String, Set<String>> constants) {
    Matcher one = PIECE.matcher(expr);
    if (one.matches() && expr.startsWith("\"")) {
      String literal = expr.substring(1, expr.length() - 1);
      return new LegacyDataSources.Prop(expr, literal, "");
    }
    String raw = expr.replaceAll("\\s+", " ");
    String v = fold(expr, constants, new HashSet<>());
    return v != null
        ? new LegacyDataSources.Prop(raw, v, "")
        : new LegacyDataSources.Prop(raw, null, raw);
  }

  /** 상수 식을 값으로. 못 풀면 null. */
  private static String fold(
      String expr, Map<String, Set<String>> constants, Set<String> visiting) {
    if (visiting.size() > MAX_DEPTH) {
      return null;
    }
    StringBuilder out = new StringBuilder();
    Matcher p = PIECE.matcher(expr);
    while (p.find()) {
      String part = p.group();
      if (part.startsWith("\"")) {
        out.append(part, 1, part.length() - 1);
        continue;
      }
      String simple = part.substring(part.lastIndexOf('.') + 1);
      Set<String> vs = constants.getOrDefault(simple, Set.of());
      if (vs.size() != 1 || !visiting.add(simple)) {
        return null;
      }
      String v = fold(vs.iterator().next(), constants, visiting);
      visiting.remove(simple);
      if (v == null) {
        return null;
      }
      out.append(v);
    }
    return out.toString();
  }

  private static int statementStart(String src, int at) {
    int s = 0;
    for (char ch : new char[] {';', '{', '}'}) {
      s = Math.max(s, src.lastIndexOf(ch, at - 1) + 1);
    }
    return s;
  }

  /** 블록 주석과 줄 전체 주석을 빈 줄로(줄 번호는 지킨다). */
  private static String strip(String src) {
    StringBuilder sb = new StringBuilder();
    Matcher b = BLOCK.matcher(src);
    int last = 0;
    while (b.find()) {
      sb.append(src, last, b.start());
      sb.append("\n".repeat((int) b.group().chars().filter(ch -> ch == '\n').count()));
      last = b.end();
    }
    sb.append(src.substring(last));
    return LINE.matcher(sb).replaceAll("");
  }

  private static String source(Path f) throws IOException {
    byte[] b = Files.readAllBytes(f);
    String s = new String(b, StandardCharsets.UTF_8);
    return s.indexOf('\uFFFD') >= 0 ? new String(b, java.nio.charset.Charset.forName("MS949")) : s;
  }

  /** 테스트용: 찾은 조회 목록. */
  static List<LegacyDataSources.Jndi> read(Path legacyModule) throws IOException {
    List<LegacyDataSources.Jndi> out = new ArrayList<>();
    read(legacyModule, out);
    return out;
  }
}
