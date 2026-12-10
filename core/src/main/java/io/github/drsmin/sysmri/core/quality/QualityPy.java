package io.github.drsmin.sysmri.core.quality;

import io.github.drsmin.sysmri.core.security.SastText;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 파이썬 파일 하나의 클래스·함수 범위(D-123). 들여쓰기로 몸체 끝을 찾는다: 머리 뒤 첫 "논리 줄 머리"(괄호 안·{@code \} 이음이 아닌)가 같거나 얕게 들여
 * 쓴 줄이면 그 앞까지다.
 */
final class QualityPy {

  private static final Pattern DEF = Pattern.compile("^(\\s*)(?:async\\s+)?def\\s+(\\w+)\\s*\\(");
  private static final Pattern CLASS = Pattern.compile("^(\\s*)class\\s+(\\w+)");
  static final Pattern BRANCH = Pattern.compile("\\b(?:if|elif|for|while|except|and|or|case)\\b");

  private QualityPy() {}

  /** 블록 하나(클래스·함수). */
  private record Block(boolean type, String name, int indent, int start) {}

  static QualityCurly.Result scan(SastText t) {
    boolean[] head = logicalHeads(t);
    int[] indent = new int[t.lines()];
    for (int i = 0; i < t.lines(); i++) {
      indent[i] = indentOf(t.masked(i));
    }
    List<QualityFact.Type> types = new ArrayList<>();
    List<QualityFact.Function> functions = new ArrayList<>();
    Deque<Block> open = new ArrayDeque<>();
    int lastCode = 0;
    for (int i = 0; i < t.lines(); i++) {
      String m = t.masked(i);
      if (m.isBlank() || !head[i]) {
        lastCode = m.isBlank() ? lastCode : i;
        continue;
      }
      while (!open.isEmpty() && indent[i] <= open.peek().indent()) {
        finish(open.pop(), lastCode + 1, t, open, types, functions);
      }
      Block b = block(t, i);
      if (b != null) {
        open.push(b);
      }
      lastCode = i;
    }
    while (!open.isEmpty()) {
      finish(open.pop(), lastCode + 1, t, open, types, functions);
    }
    return new QualityCurly.Result(
        List.copyOf(types), QualityFact.Function.own(functions, (a, b) -> branches(t, a, b)));
  }

  private static Block block(SastText t, int i) {
    String m = t.masked(i);
    Matcher d = DEF.matcher(m);
    if (d.find()) {
      return new Block(false, d.group(2), d.group(1).length(), i + 1);
    }
    Matcher c = CLASS.matcher(m);
    if (c.find()) {
      return new Block(true, c.group(2), c.group(1).length(), i + 1);
    }
    return null;
  }

  private static void finish(
      Block b,
      int end,
      SastText t,
      Deque<Block> open,
      List<QualityFact.Type> types,
      List<QualityFact.Function> functions) {
    int last = Math.max(b.start(), end);
    if (b.type()) {
      int methods = 0;
      for (QualityFact.Function f : functions) {
        if (f.name().startsWith(b.name() + ".")
            && f.name().indexOf('.', b.name().length() + 1) < 0
            && f.start() > b.start()
            && f.end() <= last) {
          methods++;
        }
      }
      types.add(new QualityFact.Type(b.name(), b.start(), last, methods));
      return;
    }
    Block owner = open.peek();
    String name = owner != null && owner.type() ? owner.name() + "." + b.name() : b.name();
    functions.add(new QualityFact.Function(name, b.start(), last, 1, params(t, b.start() - 1)));
  }

  /** 줄 머리가 괄호 안이나 {@code \} 이음 뒤가 아닌가. */
  private static boolean[] logicalHeads(SastText t) {
    boolean[] out = new boolean[t.lines()];
    int depth = 0;
    boolean cont = false;
    for (int i = 0; i < t.lines(); i++) {
      String m = t.masked(i);
      out[i] = depth <= 0 && !cont;
      for (char c : m.toCharArray()) {
        if (c == '(' || c == '[' || c == '{') {
          depth++;
        } else if (c == ')' || c == ']' || c == '}') {
          depth = Math.max(0, depth - 1);
        }
      }
      cont = m.stripTrailing().endsWith("\\");
    }
    return out;
  }

  private static int indentOf(String s) {
    int n = 0;
    for (char c : s.toCharArray()) {
      if (c == ' ') {
        n++;
      } else if (c == '\t') {
        n += 8 - n % 8;
      } else {
        break;
      }
    }
    return n;
  }

  /** 머리 줄부터 짝 괄호까지의 매개변수(self·cls·{@code *}·{@code /} 빼고). */
  private static int params(SastText t, int line) {
    StringBuilder b = new StringBuilder();
    for (int i = line; i < Math.min(t.lines(), line + 30); i++) {
      b.append(t.masked(i)).append(' ');
      if (b.indexOf(":") > 0 && QualityCurly.matchClose(b.toString(), b.indexOf("(")) > 0) {
        break;
      }
    }
    String s = b.toString();
    int open = s.indexOf('(');
    int close = open < 0 ? -1 : QualityCurly.matchClose(s, open);
    if (close < 0) {
      return 0;
    }
    int n = 0;
    for (String p : splitTop(s.substring(open + 1, close))) {
      String name = p.strip().replaceAll("[:=].*", "").strip();
      if (!name.isEmpty()
          && !name.equals("self")
          && !name.equals("cls")
          && !name.equals("*")
          && !name.equals("/")) {
        n++;
      }
    }
    return n;
  }

  private static List<String> splitTop(String s) {
    List<String> out = new ArrayList<>();
    int depth = 0;
    int from = 0;
    for (int i = 0; i < s.length(); i++) {
      char c = s.charAt(i);
      if (c == '(' || c == '[' || c == '{') {
        depth++;
      } else if (c == ')' || c == ']' || c == '}') {
        depth--;
      } else if (c == ',' && depth == 0) {
        out.add(s.substring(from, i));
        from = i + 1;
      }
    }
    out.add(s.substring(from));
    return out;
  }

  private static int branches(SastText t, int from, int to) {
    int n = 0;
    for (int i = Math.max(0, from - 1); i < Math.min(t.lines(), to); i++) {
      Matcher m = BRANCH.matcher(t.masked(i));
      while (m.find()) {
        n++;
      }
    }
    return n;
  }
}
