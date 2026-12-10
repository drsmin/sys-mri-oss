package io.github.drsmin.sysmri.lang.java;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 원문 위치를 잃지 않는 작은 XML 읽개. 설정·화면·매퍼 XML 은 DTD 검증 없이 구조와 위치(줄)만 있으면 된다 — SAX 의 Locator 는 시작 태그 끝 줄을
 * 주고, 여러 줄에 걸친 시작 태그의 첫 줄이 근거 위치여야 해서 직접 읽는다. 잘못 닫힌 태그는 가장 가까운 같은 이름까지 닫는다(관대한 해석).
 */
final class XmlLite {

  private final String text;
  private final int[] lineStarts;
  private Element root;

  private XmlLite(String text) {
    this.text = text;
    this.lineStarts = lineStarts(text);
  }

  /** 문서를 읽어 뿌리 요소를 준다. 요소가 없으면 null. */
  static Element parse(String text) {
    return new XmlLite(text).document();
  }

  /** 요소 하나. 오프셋은 원문 기준. */
  static final class Element {
    final String name;
    final Map<String, String> attributes;
    final int start;
    final int line;
    int contentStart;
    int contentEnd;
    int end;
    final List<Element> children = new ArrayList<>();
    final Element parent;
    private final XmlLite doc;

    private Element(
        XmlLite doc, String name, Map<String, String> attrs, int start, Element parent) {
      this.doc = doc;
      this.name = name;
      this.attributes = attrs;
      this.start = start;
      this.line = doc.line(start);
      this.parent = parent;
    }

    String attr(String key) {
      return attributes.get(key);
    }

    /** 이름이 같은 자식들(네임스페이스 접두는 떼고 비교). */
    List<Element> children(String localName) {
      return children.stream().filter(c -> local(c.name).equals(localName)).toList();
    }

    /** 모든 후손(문서 순). */
    List<Element> descendants() {
      List<Element> out = new ArrayList<>();
      for (Element c : children) {
        out.add(c);
        out.addAll(c.descendants());
      }
      return out;
    }

    /** 시작·끝 태그 사이 원문. */
    String rawContent() {
      return doc.text.substring(contentStart, contentEnd);
    }

    /** 원문 오프셋의 줄. */
    int lineAt(int offset) {
      return doc.line(offset);
    }

    String source() {
      return doc.text;
    }
  }

  static String local(String name) {
    return name.substring(name.indexOf(':') + 1);
  }

  private Element document() {
    List<Element> stack = new ArrayList<>();
    int i = 0;
    int n = text.length();
    while (i < n) {
      int lt = text.indexOf('<', i);
      if (lt < 0) {
        break;
      }
      if (text.startsWith("<!--", lt)) {
        i = skipTo(lt, "-->");
      } else if (text.startsWith("<![CDATA[", lt)) {
        i = skipTo(lt, "]]>");
      } else if (text.startsWith("<?", lt)) {
        i = skipTo(lt, "?>");
      } else if (text.startsWith("<!", lt)) {
        i = skipDeclaration(lt);
      } else if (text.startsWith("</", lt)) {
        int gt = text.indexOf('>', lt);
        int end = gt < 0 ? n : gt + 1;
        String name = text.substring(lt + 2, gt < 0 ? n : gt).trim();
        close(stack, name, lt, end);
        i = end;
      } else {
        int next = startTag(lt, stack);
        i = next < 0 ? lt + 1 : next;
      }
    }
    for (Element open : stack) {
      open.contentEnd = n;
      open.end = n;
    }
    return root;
  }

  /** 시작 태그를 읽어 스택에 넣는다. 다음 읽을 위치(태그 끝 다음), 태그가 아니면 -1. */
  private int startTag(int lt, List<Element> stack) {
    int j = lt + 1;
    int n = text.length();
    while (j < n && isNameChar(text.charAt(j))) {
      j++;
    }
    if (j == lt + 1) {
      return -1;
    }
    String name = text.substring(lt + 1, j);
    Map<String, String> attrs = new LinkedHashMap<>();
    while (j < n && !tagEnds(j)) {
      j = isNameChar(text.charAt(j)) ? attribute(j, attrs) : j + 1;
    }
    Element e = attach(name, attrs, lt, stack);
    boolean selfClosing = j < n && text.charAt(j) == '/';
    int end = Math.min(n, selfClosing ? j + 2 : j + 1);
    e.contentStart = end;
    if (selfClosing) {
      e.contentEnd = end;
      e.end = end;
    } else {
      stack.add(e);
    }
    return end;
  }

  private Element attach(String name, Map<String, String> attrs, int lt, List<Element> stack) {
    Element parent = stack.isEmpty() ? null : stack.get(stack.size() - 1);
    Element e = new Element(this, name, attrs, lt, parent);
    if (parent != null) {
      parent.children.add(e);
    } else if (root == null) {
      root = e;
    }
    return e;
  }

  private boolean tagEnds(int j) {
    char c = text.charAt(j);
    return c == '>' || (c == '/' && j + 1 < text.length() && text.charAt(j + 1) == '>');
  }

  /** {@code key="value"} 하나(값 없는 속성은 빈 문자열). 다음 읽을 위치를 돌려준다. */
  private int attribute(int from, Map<String, String> attrs) {
    int n = text.length();
    int j = from;
    while (j < n && isNameChar(text.charAt(j))) {
      j++;
    }
    String key = text.substring(from, j);
    j = skipSpace(j);
    if (j >= n || text.charAt(j) != '=') {
      attrs.putIfAbsent(key, "");
      return j;
    }
    j = skipSpace(j + 1);
    if (j < n && (text.charAt(j) == '"' || text.charAt(j) == '\'')) {
      int ve = text.indexOf(text.charAt(j), j + 1);
      ve = ve < 0 ? n : ve;
      attrs.putIfAbsent(key, decode(text.substring(j + 1, ve)));
      return ve + 1;
    }
    return j;
  }

  private int skipSpace(int j) {
    while (j < text.length() && Character.isWhitespace(text.charAt(j))) {
      j++;
    }
    return j;
  }

  private static void close(List<Element> stack, String name, int at, int end) {
    for (int k = stack.size() - 1; k >= 0; k--) {
      if (stack.get(k).name.equals(name)) {
        while (stack.size() > k) {
          Element e = stack.remove(stack.size() - 1);
          e.contentEnd = at;
          e.end = end;
        }
        return;
      }
    }
  }

  private int skipTo(int from, String end) {
    int e = text.indexOf(end, from);
    return e < 0 ? text.length() : e + end.length();
  }

  /** {@code <!DOCTYPE ... [ ... ]>} — 내부 부분집합의 대괄호를 건너뛴다. */
  private int skipDeclaration(int lt) {
    int depth = 0;
    for (int j = lt + 2; j < text.length(); j++) {
      char c = text.charAt(j);
      if (c == '[') {
        depth++;
      } else if (c == ']') {
        depth--;
      } else if (c == '>' && depth <= 0) {
        return j + 1;
      }
    }
    return text.length();
  }

  private static boolean isNameChar(char c) {
    return Character.isLetterOrDigit(c) || c == ':' || c == '_' || c == '-' || c == '.';
  }

  /** XML 엔터티(기본 5개·숫자 참조)를 푼다. */
  static String decode(String s) {
    if (s.indexOf('&') < 0) {
      return s;
    }
    StringBuilder out = new StringBuilder(s.length());
    for (int i = 0; i < s.length(); i++) {
      char c = s.charAt(i);
      int semi = c == '&' ? s.indexOf(';', i) : -1;
      if (semi < 0 || semi - i > 10) {
        out.append(c);
        continue;
      }
      String ent = s.substring(i + 1, semi);
      String rep =
          switch (ent) {
            case "lt" -> "<";
            case "gt" -> ">";
            case "amp" -> "&";
            case "quot" -> "\"";
            case "apos" -> "'";
            default -> numeric(ent);
          };
      if (rep == null) {
        out.append(c);
      } else {
        out.append(rep);
        i = semi;
      }
    }
    return out.toString();
  }

  private static String numeric(String ent) {
    try {
      if (ent.startsWith("#x") || ent.startsWith("#X")) {
        return new String(Character.toChars(Integer.parseInt(ent.substring(2), 16)));
      }
      if (ent.startsWith("#")) {
        return new String(Character.toChars(Integer.parseInt(ent.substring(1))));
      }
    } catch (IllegalArgumentException e) {
      return null;
    }
    return null;
  }

  int line(int offset) {
    int k = Arrays.binarySearch(lineStarts, offset);
    return (k >= 0 ? k : -k - 2) + 1;
  }

  static int[] lineStarts(String text) {
    List<Integer> starts = new ArrayList<>();
    starts.add(0);
    for (int i = 0; i < text.length(); i++) {
      if (text.charAt(i) == '\n') {
        starts.add(i + 1);
      }
    }
    return starts.stream().mapToInt(Integer::intValue).toArray();
  }

  /** 줄 찾기(정렬된 줄 시작 표). */
  static int lineOf(int[] lineStarts, int offset) {
    int k = Arrays.binarySearch(lineStarts, offset);
    return (k >= 0 ? k : -k - 2) + 1;
  }
}
