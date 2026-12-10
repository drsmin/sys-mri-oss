package io.github.drsmin.sysmri.core.quality;

import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.NodeKind;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 코드 품질 사실(D-123) 노드 계약. core {@link QualityScan} 이 분석 때 한 번 싣고, 판정({@link Quality})은 그래프만 본다.
 *
 * <ul>
 *   <li>파일 {@code quality:file:<경로>} — 줄 수·코드 줄·시험 파일·생성 코드·클래스({@code 이름@시작-끝#메서드수})·함수({@code
 *       이름@시작-끝#복잡도#매개변수}), 시험 파일이면 URL 글자·낱말
 *   <li>중복 {@code quality:dup:<해시>} — 같은 줄 덩어리의 줄 수·자리({@code 경로:시작-끝,…})
 *   <li>AS-IS 회귀 테스트 {@code quality:asis:<경로>} — {@code sysmri asis-tests}(D-098)가 넣은 거래·핸들러
 * </ul>
 */
public final class QualityFact {

  public static final String PREFIX = "quality:";
  public static final String KIND = "quality.kind";
  public static final String K_FILE = "file";
  public static final String K_DUP = "dup";
  public static final String K_ASIS = "asis";

  public static final String LINES = "quality.lines";
  public static final String LOC = "quality.loc";
  public static final String TEST = "quality.test";
  public static final String GENERATED = "quality.generated";
  public static final String TYPES = "quality.types";
  public static final String FUNCTIONS = "quality.functions";
  public static final String URLS = "quality.urls";
  public static final String NAMES = "quality.names";
  public static final String DUP_LINES = "quality.dup.lines";
  public static final String DUP_AT = "quality.dup.at";
  public static final String DUP_SAMPLE = "quality.dup.sample";
  public static final String TX = "quality.tx";
  public static final String HANDLER = "quality.handler";

  private QualityFact() {}

  /** 클래스 하나. */
  public record Type(String name, int start, int end, int methods) {
    public int lines() {
      return end - start + 1;
    }

    String encode() {
      return name + "@" + start + "-" + end + "#" + methods;
    }
  }

  /** 함수·메서드 하나. {@code body} 는 안에 둔 이름 있는 함수(JS 생성자 함수의 메서드·파이썬 안쪽 def)를 뺀 제 줄 수, 복잡도도 제 몫만. */
  public record Function(String name, int start, int end, int complexity, int params, int body) {
    public Function(String name, int start, int end, int complexity, int params) {
      this(name, start, end, complexity, params, end - start + 1);
    }

    /** 제 줄 수(안쪽 함수 뺌). */
    public int lines() {
      return body;
    }

    public int span() {
      return end - start + 1;
    }

    String encode() {
      return name
          + "@"
          + start
          + "-"
          + end
          + "#"
          + complexity
          + "#"
          + params
          + (body == span() ? "" : "#" + body);
    }

    /** 안쪽 함수 몫을 뺀다. {@code branches} 는 줄 범위의 분기 수. */
    static List<Function> own(List<Function> fs, java.util.function.IntBinaryOperator branches) {
      List<Function> out = new ArrayList<>();
      for (Function f : fs) {
        int lines = f.span();
        int cx = branches.applyAsInt(f.start(), f.end());
        for (Function c : fs) {
          if (c != f
              && inside(c, f)
              && fs.stream().noneMatch(m -> m != f && m != c && inside(c, m) && inside(m, f))) {
            lines -= c.span();
            cx -= branches.applyAsInt(c.start(), c.end());
          }
        }
        out.add(
            new Function(
                f.name(), f.start(), f.end(), 1 + Math.max(0, cx), f.params(), Math.max(1, lines)));
      }
      return out;
    }

    private static boolean inside(Function c, Function f) {
      return f.start() <= c.start()
          && c.end() <= f.end()
          && (f.start() < c.start() || c.end() < f.end());
    }
  }

  static CodeNode file(String path, String lang, Map<String, String> attrs) {
    return new CodeNode(
        PREFIX + K_FILE + ":" + path, NodeKind.CONTAINER, lang, path, path + ":1", attrs);
  }

  static String types(List<Type> ts) {
    return String.join(";", ts.stream().map(Type::encode).toList());
  }

  static String functions(List<Function> fs) {
    return String.join(";", fs.stream().map(Function::encode).toList());
  }

  /** {@code 이름@시작-끝#수…} 조각을 푼다(이름에 {@code @} 가 있어도 마지막 것을 본다). */
  private static String[] cut(String s) {
    int at = s.lastIndexOf('@');
    if (at <= 0) {
      return null;
    }
    String[] nums = s.substring(at + 1).split("[-#]");
    String[] out = new String[nums.length + 1];
    out[0] = s.substring(0, at);
    System.arraycopy(nums, 0, out, 1, nums.length);
    return out;
  }

  public static List<Type> parseTypes(String s) {
    List<Type> out = new ArrayList<>();
    for (String one : s == null || s.isEmpty() ? new String[0] : s.split(";")) {
      String[] p = cut(one);
      if (p != null && p.length >= 4) {
        out.add(new Type(p[0], num(p[1]), num(p[2]), num(p[3])));
      }
    }
    return out;
  }

  public static List<Function> parseFunctions(String s) {
    List<Function> out = new ArrayList<>();
    for (String one : s == null || s.isEmpty() ? new String[0] : s.split(";")) {
      String[] p = cut(one);
      if (p != null && p.length >= 6) {
        out.add(new Function(p[0], num(p[1]), num(p[2]), num(p[3]), num(p[4]), num(p[5])));
      } else if (p != null && p.length == 5) {
        out.add(new Function(p[0], num(p[1]), num(p[2]), num(p[3]), num(p[4])));
      }
    }
    return out;
  }

  private static int num(String s) {
    try {
      return Integer.parseInt(s.trim());
    } catch (NumberFormatException e) {
      return 0;
    }
  }

  /** 이 노드가 품질 사실인가. */
  public static boolean is(CodeNode n) {
    return n.kind() == NodeKind.CONTAINER && n.id().startsWith(PREFIX);
  }
}
