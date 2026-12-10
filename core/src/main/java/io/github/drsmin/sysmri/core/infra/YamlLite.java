package io.github.drsmin.sysmri.core.infra;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 들여쓰기만 보는 작은 YAML 펼치기(D-122). Kubernetes·docker-compose·Spring {@code application.yml} 을 경로 → 값 줄로
 * 편다({@code spec.template.spec.containers[0].image}). 앵커·병합·흐름 맵은 풀지 않고 원문 문자열로 둔다. core 는 외부
 * 라이브러리를 쓰지 않는다(D-003).
 */
public final class YamlLite {

  private static final Pattern KEY =
      Pattern.compile("^(\"[^\"]*\"|'[^']*'|[^\\s#\"'][^:]*?)\\s*:(?:\\s+(.*))?$");

  /**
   * 펼친 줄 하나.
   *
   * @param path 점·[n] 경로
   * @param value 값(따옴표 뗌, 블록 문자열은 줄을 이음)
   * @param line 1 부터
   */
  public record Entry(String path, String value, int line) {}

  /** 쌓인 틀: 맵 키(값 없음) 또는 목록 원소. */
  private static final class Frame {
    final int indent;
    final String path;
    final boolean item;
    int next;

    Frame(int indent, String path, boolean item) {
      this.indent = indent;
      this.path = path;
      this.item = item;
    }
  }

  private YamlLite() {}

  /** 문서({@code ---})마다 펼친 줄. */
  public static List<List<Entry>> docs(String content) {
    List<List<Entry>> out = new ArrayList<>();
    List<Entry> cur = new ArrayList<>();
    Deque<Frame> stack = fresh();
    String[] lines = content.replace("\r", "").split("\n", -1);
    for (int i = 0; i < lines.length; i++) {
      String raw = lines[i];
      if (raw.startsWith("---") || raw.startsWith("...")) {
        if (!cur.isEmpty()) {
          out.add(cur);
        }
        cur = new ArrayList<>();
        stack = fresh();
        continue;
      }
      String text = strip(raw);
      if (text.isBlank()) {
        continue;
      }
      int indent = raw.length() - raw.stripLeading().length();
      i = line(lines, i, indent, text.trim(), stack, cur);
    }
    if (!cur.isEmpty()) {
      out.add(cur);
    }
    return out;
  }

  /** 모든 문서를 한 목록으로. */
  public static List<Entry> flat(String content) {
    List<Entry> all = new ArrayList<>();
    docs(content).forEach(all::addAll);
    return all;
  }

  private static Deque<Frame> fresh() {
    Deque<Frame> d = new ArrayDeque<>();
    d.push(new Frame(-1, "", false));
    return d;
  }

  private static int line(
      String[] lines, int i, int indent, String text, Deque<Frame> stack, List<Entry> out) {
    boolean dash = text.equals("-") || text.startsWith("- ");
    while (stack.size() > 1) {
      Frame top = stack.peek();
      boolean keep = top.indent < indent || (dash && !top.item && top.indent == indent);
      if (keep) {
        break;
      }
      stack.pop();
    }
    if (!dash) {
      return keyLine(lines, i, indent, text, stack, out);
    }
    return item(lines, i, indent, text, stack, out);
  }

  private static int item(
      String[] lines, int i, int indent, String text, Deque<Frame> stack, List<Entry> out) {
    Frame holder = stack.peek();
    String path = holder.path + "[" + holder.next++ + "]";
    String rest = text.length() > 1 ? text.substring(2).trim() : "";
    Frame item = new Frame(indent, path, true);
    stack.push(item);
    if (rest.isEmpty()) {
      return i;
    }
    Matcher k = KEY.matcher(rest);
    if (k.matches() && !rest.startsWith("{") && !rest.startsWith("[")) {
      return keyLine(lines, i, indent + 2, rest, stack, out);
    }
    out.add(new Entry(path, unquote(rest), i + 1));
    return i;
  }

  private static int keyLine(
      String[] lines, int i, int indent, String text, Deque<Frame> stack, List<Entry> out) {
    Matcher m = KEY.matcher(text);
    if (!m.matches()) {
      return i;
    }
    String key = unquote(m.group(1).trim());
    String parent = stack.peek().path;
    String path = parent.isEmpty() ? key : parent + "." + key;
    String value = m.group(2) == null ? "" : m.group(2).trim();
    if (value.isEmpty()) {
      stack.push(new Frame(indent, path, false));
      return i;
    }
    if (value.startsWith("|") || value.startsWith(">")) {
      StringBuilder b = new StringBuilder();
      int j = i + 1;
      while (j < lines.length && (lines[j].isBlank() || lead(lines[j]) > indent)) {
        b.append(b.length() == 0 ? "" : "\n").append(lines[j].trim());
        j++;
      }
      out.add(new Entry(path, b.toString().trim(), i + 1));
      return j - 1;
    }
    out.add(new Entry(path, unquote(value), i + 1));
    return i;
  }

  private static int lead(String s) {
    return s.length() - s.stripLeading().length();
  }

  /** 따옴표 밖 {@code #} 주석을 뗀다. */
  static String strip(String raw) {
    boolean sq = false;
    boolean dq = false;
    for (int i = 0; i < raw.length(); i++) {
      char c = raw.charAt(i);
      if (c == '\'' && !dq) {
        sq = !sq;
      } else if (c == '"' && !sq) {
        dq = !dq;
      } else if (c == '#' && !sq && !dq && (i == 0 || Character.isWhitespace(raw.charAt(i - 1)))) {
        return raw.substring(0, i);
      }
    }
    return raw;
  }

  static String unquote(String s) {
    String t = s.trim();
    if (t.length() >= 2
        && ((t.startsWith("\"") && t.endsWith("\"")) || (t.startsWith("'") && t.endsWith("'")))) {
      return t.substring(1, t.length() - 1);
    }
    return t;
  }
}
