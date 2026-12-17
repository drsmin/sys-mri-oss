package io.github.drsmin.sysmri.core.prompt;

import io.github.drsmin.sysmri.core.fix.FixSource;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * 현대화 브리프(D-156)가 싣는 원문 조각: 메서드 하나, SQL 문장 하나({@code <include>} 펼침), XML 빈 정의, 규칙에 걸린 첫 줄. 원문 폴더가
 * 없으면(스냅샷 .db 만) 모두 빈 값 — 브리프는 그래프만으로 쓴다. 줄 값은 {@link FixSource#masked} 로 비밀값을 가린다.
 */
final class BriefSource {

  /** 조각 하나에 실을 줄 수 상한. */
  static final int MAX_LINES = 40;

  private static final Pattern STATEMENT =
      Pattern.compile("<(select|insert|update|delete|statement|procedure)\\b([^>]*)>");
  private static final Pattern ID = Pattern.compile("\\bid\\s*=\\s*\"([^\"]+)\"");
  private static final Pattern INCLUDE =
      Pattern.compile("<include\\s+refid\\s*=\\s*\"([^\"]+)\"\\s*/>");

  private final FixSource src;
  private final Path root;

  BriefSource(FixSource src, Path root) {
    this.src = src == null ? FixSource.none() : src;
    this.root = root;
  }

  boolean available() {
    return src.available();
  }

  /** 원문 조각. {@code from} = 첫 줄 번호(1부터). */
  record Snippet(String path, int from, List<String> lines) {
    Snippet {
      lines = List.copyOf(lines);
    }

    boolean isEmpty() {
      return lines.isEmpty();
    }

    String text() {
      return String.join("\n", lines);
    }

    String where() {
      return path + ":" + from;
    }
  }

  /**
   * SQL 문장 하나.
   *
   * @param kind select·insert·update·delete·statement·procedure
   * @param head 여는 태그 속성(parameterClass·resultClass 등)
   * @param body 태그 안 글(include 펼침, 동적 태그는 그대로)
   */
  record Statement(String path, int line, String kind, String id, String head, String body) {
    boolean write() {
      return !kind.equals("select");
    }
  }

  /** 위치({@code 경로:줄})의 메서드: 그 줄부터 첫 {@code {}의 짝 {@code }}까지(상한 {@link #MAX_LINES}). */
  Snippet method(String location) {
    String path = PromptTx.file(location);
    List<String> lines = src.file(path);
    int at = line(location);
    if (lines.isEmpty() || at < 1 || at > lines.size()) {
      return new Snippet(path, at, List.of());
    }
    List<String> out = new ArrayList<>();
    int depth = 0;
    boolean open = false;
    for (int i = at - 1; i < lines.size() && out.size() < MAX_LINES; i++) {
      String l = lines.get(i);
      out.add(FixSource.masked(l));
      String c = code(l);
      open |= c.indexOf('{') >= 0;
      depth += count(c, '{') - count(c, '}');
      if (open && depth <= 0) {
        break;
      }
    }
    if (open && depth > 0) {
      out.add("    // …");
    }
    return new Snippet(path, at, out);
  }

  /** 위치의 SQL 문장(그 줄에서 세 줄 안에 여는 태그). 못 찾으면 null. */
  Statement statement(String location) {
    String path = PromptTx.file(location);
    List<String> lines = src.file(path);
    int at = line(location);
    if (lines.isEmpty() || at < 1) {
      return null;
    }
    String all = String.join("\n", lines);
    int start = offset(lines, Math.min(at, lines.size()));
    Matcher m = STATEMENT.matcher(all);
    if (!m.find(start) || m.start() > offset(lines, Math.min(at + 3, lines.size()))) {
      return null;
    }
    String kind = m.group(1);
    int end = all.indexOf("</" + kind + ">", m.end());
    if (end < 0) {
      return null;
    }
    Matcher id = ID.matcher(m.group(2));
    String body = includes(all, all.substring(m.end(), end));
    return new Statement(
        path,
        lineOf(all, m.start()),
        kind,
        id.find() ? id.group(1) : "",
        m.group(2).strip(),
        FixSource.masked(body));
  }

  /** {@code <include refid="x"/>} → 같은 파일 {@code <sql id="x">} 의 글. */
  private static String includes(String all, String body) {
    Matcher m = INCLUDE.matcher(body);
    StringBuilder sb = new StringBuilder();
    while (m.find()) {
      Matcher sql =
          Pattern.compile(
                  "<sql\\s+id\\s*=\\s*\"" + Pattern.quote(m.group(1)) + "\"\\s*>([\\s\\S]*?)</sql>")
              .matcher(all);
      String rep = sql.find() ? sql.group(1).strip().replaceAll("\\s*\\n\\s*", " ") : m.group();
      m.appendReplacement(sb, Matcher.quoteReplacement(rep));
    }
    m.appendTail(sb);
    return sb.toString();
  }

  /** 모듈 resources 아래 XML 에서 {@code class="<owner>"} 빈 정의(여는 줄부터 닫힐 때까지). 없으면 null. */
  Snippet bean(String module, String owner) {
    if (root == null || owner.isEmpty()) {
      return null;
    }
    String needle = "class=\"" + owner + "\"";
    for (String rel : xmlFiles(module)) {
      List<String> lines = src.file(rel);
      for (int i = 0; i < lines.size(); i++) {
        if (lines.get(i).contains(needle)) {
          return new Snippet(rel, i + 1, element(lines, i));
        }
      }
    }
    return null;
  }

  /** 모듈 resources·webapp 의 XML 중 이 낱말이 든 첫 줄. */
  Snippet xmlLine(String module, Pattern p) {
    for (String rel : xmlFiles(module)) {
      List<String> lines = src.file(rel);
      for (int i = 0; i < lines.size(); i++) {
        if (p.matcher(lines.get(i)).find()) {
          return new Snippet(rel, i + 1, element(lines, i));
        }
      }
    }
    return null;
  }

  private static List<String> element(List<String> lines, int i) {
    List<String> out = new ArrayList<>();
    for (int j = i; j < lines.size() && out.size() < 12; j++) {
      String l = lines.get(j);
      out.add(FixSource.masked(l));
      if (l.contains("/>") && j == i || l.contains("</bean>") || l.contains("</tx:advice>")) {
        break;
      }
    }
    return out;
  }

  private List<String> xmlFiles(String module) {
    if (root == null) {
      return List.of();
    }
    Path base = module.equals(".") ? root : root.resolve(module);
    List<String> out = new ArrayList<>();
    for (String sub : List.of("src/main/resources", "src/main/webapp/WEB-INF")) {
      Path d = base.resolve(sub);
      if (!Files.isDirectory(d)) {
        continue;
      }
      try (Stream<Path> s = Files.walk(d, 6)) {
        s.filter(p -> p.toString().endsWith(".xml"))
            .sorted()
            .limit(200)
            .forEach(p -> out.add(root.relativize(p).toString().replace('\\', '/')));
      } catch (IOException | UncheckedIOException e) {
        return out;
      }
    }
    return out;
  }

  /** 파일들에서 규칙에 걸린 첫 줄과 걸린 줄 수. */
  record Hit(String location, String line, int count) {}

  Hit first(List<String> files, Pattern p) {
    String loc = "";
    String text = "";
    int n = 0;
    for (String f : files) {
      List<String> lines = src.file(f);
      for (int i = 0; i < lines.size(); i++) {
        if (p.matcher(lines.get(i)).find()) {
          if (n++ == 0) {
            loc = f + ":" + (i + 1);
            text = FixSource.masked(lines.get(i).strip());
          }
        }
      }
    }
    return n == 0 ? null : new Hit(loc, text, n);
  }

  /** 원문 파일 줄(빈 목록 = 없음). */
  List<String> lines(String path) {
    return src.file(path);
  }

  static Map<String, String> unescape() {
    return Map.of("&lt;", "<", "&gt;", ">", "&amp;", "&", "&quot;", "\"", "&apos;", "'");
  }

  /** 문자열·문자·줄 주석을 뺀 코드(괄호 세기용). */
  private static String code(String l) {
    return l.replaceAll("\"(?:\\\\.|[^\"\\\\])*\"", "\"\"")
        .replaceAll("'(?:\\\\.|[^'\\\\])'", "''")
        .replaceFirst("//.*$", "");
  }

  private static int count(String s, char ch) {
    int n = 0;
    for (int i = 0; i < s.length(); i++) {
      if (s.charAt(i) == ch) {
        n++;
      }
    }
    return n;
  }

  static int line(String location) {
    Matcher m = Pattern.compile(":(\\d+)(?:[-~]\\d+)?$").matcher(location == null ? "" : location);
    return m.find() ? Integer.parseInt(m.group(1)) : 0;
  }

  private static int offset(List<String> lines, int line) {
    int off = 0;
    for (int i = 0; i < line - 1 && i < lines.size(); i++) {
      off += lines.get(i).length() + 1;
    }
    return off;
  }

  private static int lineOf(String all, int offset) {
    int n = 1;
    for (int i = 0; i < offset; i++) {
      if (all.charAt(i) == '\n') {
        n++;
      }
    }
    return n;
  }
}
