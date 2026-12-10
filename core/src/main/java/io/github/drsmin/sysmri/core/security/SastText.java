package io.github.drsmin.sysmri.core.security;

/**
 * 코드 보안 점검(D-119)이 보는 원문 두 벌. {@link #raw} 는 주석만 빈칸으로 지운 줄(문자열 안 글자는 남김 — 알고리즘 이름·비밀값·SQL 낱말을 본다),
 * {@link #masked} 는 주석과 문자열 안 글자를 모두 빈칸으로 지운 줄(코드 모양·변수 이름만 본다). 두 벌은 줄 수와 글자 위치가 같다. 문자열 보간({@code
 * `${x}`}·{@code f"{x}"}) 안의 식은 코드로 남긴다.
 */
public final class SastText {

  private final String[] raw;
  private final String[] masked;

  private SastText(String[] raw, String[] masked) {
    this.raw = raw;
    this.masked = masked;
  }

  /** 주석을 지운 줄 {@code i}(0부터). */
  public String raw(int i) {
    return raw[i];
  }

  /** 주석과 문자열 내용을 지운 줄 {@code i}. */
  public String masked(int i) {
    return masked[i];
  }

  public int lines() {
    return raw.length;
  }

  /** 주석·문자열 문법. */
  public enum Style {
    /** Java·JS·TS: {@code //}·{@code /* *}{@code /}·따옴표 셋(백틱은 JS 템플릿)·{@code """} 텍스트 블록. */
    C,
    /** Python: {@code #}·따옴표·삼중 따옴표·f-문자열. */
    PY,
    /** JSP·HTML·XML: {@code <%-- --%>}·{@code <!-- -->} 주석만 지운다(문자열은 모른다). */
    MARKUP,
    /** properties·yml: 줄 머리 {@code #}·{@code !} 주석만 지운다. */
    PROPS,
    /**
     * PHP(D-142): {@code //}·{@code #}·{@code /* *}{@code /} 주석, 따옴표 둘·heredoc, 큰따옴표 안 {@code
     * $x}·{@code {$x}} 보간은 코드로 남긴다. {@code <?php ... ?>} 밖 HTML 은 코드 모양({@link #masked})에서 지운다.
     */
    PHP
  }

  public static SastText of(String content, Style style) {
    String text = content.replace("\r\n", "\n").replace('\r', '\n');
    char[] raw = text.toCharArray();
    char[] masked = text.toCharArray();
    if (style == Style.MARKUP) {
      markup(text, raw, masked);
    } else if (style == Style.PROPS) {
      props(text, raw, masked);
    } else if (style == Style.PHP) {
      php(text, raw, masked);
    } else {
      new Lexer(text, style, raw, masked).run(0, text.length());
    }
    return new SastText(new String(raw).split("\n", -1), new String(masked).split("\n", -1));
  }

  private static void blank(char[] a, int i) {
    if (a[i] != '\n') {
      a[i] = ' ';
    }
  }

  /** 코드 구간의 주석·문자열을 지운다. */
  private static final class Lexer {
    private final String s;
    private final Style style;
    private final char[] raw;
    private final char[] masked;

    Lexer(String s, Style style, char[] raw, char[] masked) {
      this.s = s;
      this.style = style;
      this.raw = raw;
      this.masked = masked;
    }

    /** [from, n) 를 읽는다. PHP 면 코드 밖으로 나가는 {@code ?>} 위치에서 멈추고 그 위치를 돌려준다. */
    int run(int from, int n) {
      int i = from;
      while (i < n) {
        if (style == Style.PHP && s.startsWith("?>", i)) {
          return i;
        }
        i = step(i, n);
      }
      return n;
    }

    /** 한 자리를 읽고 다음 위치를 돌려준다. */
    private int step(int i, int n) {
      char c = s.charAt(i);
      if (lineComment(i)) {
        return wipe(i, endOfLine(i));
      }
      if (style != Style.PY && s.startsWith("/*", i)) {
        int end = s.indexOf("*/", i + 2);
        return wipe(i, end < 0 ? n : end + 2);
      }
      if (style == Style.PHP && s.startsWith("<<<", i)) {
        return Math.min(n, PhpText.heredoc(this, s, i));
      }
      if (c == '"' || c == '\'' || c == '`' && style != Style.PY) {
        return Math.min(n, string(i));
      }
      return i + 1;
    }

    private boolean lineComment(int i) {
      return switch (style) {
        case C -> s.startsWith("//", i);
        case PHP -> s.startsWith("//", i) || s.charAt(i) == '#' && !s.startsWith("#[", i);
        default -> s.charAt(i) == '#';
      };
    }

    private int endOfLine(int i) {
      int e = s.indexOf('\n', i);
      e = e < 0 ? s.length() : e;
      if (style == Style.PHP) {
        int close = s.indexOf("?>", i);
        return close >= 0 && close < e ? close : e;
      }
      return e;
    }

    /** 지운다(PHP heredoc 몸체용). */
    void mask(int i) {
      blank(masked, i);
    }

    private int wipe(int from, int to) {
      for (int j = from; j < to; j++) {
        blank(raw, j);
        blank(masked, j);
      }
      return to;
    }

    /** 문자열 하나를 건너뛰며 내용을 지운다. 돌려주는 값은 닫는 따옴표 다음 위치. */
    private int string(int start) {
      char q = s.charAt(start);
      String close = closer(start);
      boolean multi = close.length() == 3 || q == '`';
      boolean interp = interpolates(start);
      int i = start + close.length();
      while (i < s.length()) {
        char c = s.charAt(i);
        if (c == '\\' && i + 1 < s.length()) {
          i = escape(i);
        } else if (c == '\n' && !multi) {
          return i; // 닫히지 않은 한 줄 문자열 — 줄 끝에서 끊는다
        } else if (s.startsWith(close, i)) {
          return i + close.length();
        } else if (interp) {
          i = interpolated(q, i);
        } else {
          blank(masked, i++);
        }
      }
      return s.length();
    }

    /** 보간하는 문자열 안 한 자리: 식이면 건너뛰고 아니면 지운다. */
    private int interpolated(char q, int i) {
      if (style == Style.PHP && PhpText.opens(s, i)) {
        return PhpText.skip(s, i);
      }
      if (opens(q, i)) {
        return q == '`' ? interpolation(s, i + 2) : brace(i);
      }
      blank(masked, i);
      return i + 1;
    }

    private String closer(int start) {
      String q = String.valueOf(s.charAt(start));
      return s.startsWith(q.repeat(3), start) ? q.repeat(3) : q;
    }

    private boolean interpolates(int start) {
      if (style == Style.PHP) {
        return s.charAt(start) != '\'';
      }
      return s.charAt(start) == '`' || style == Style.PY && fPrefix(s, start);
    }

    private int escape(int i) {
      blank(masked, i);
      if (s.charAt(i + 1) != '\n') {
        blank(masked, i + 1);
      }
      return i + 2;
    }

    private boolean opens(char q, int i) {
      return q == '`' ? s.startsWith("${", i) : s.charAt(i) == '{';
    }

    /** f-문자열의 {@code {}: {@code {{} 는 글자 그대로, 아니면 식. */
    private int brace(int i) {
      if (i + 1 < s.length() && s.charAt(i + 1) == '{') {
        blank(masked, i);
        blank(masked, i + 1);
        return i + 2;
      }
      return interpolation(s, i + 1);
    }
  }

  private static boolean fPrefix(String s, int quote) {
    int j = quote;
    while (j > 0 && quote - j < 2 && "rRbBuUfF".indexOf(s.charAt(j - 1)) >= 0) {
      j--;
    }
    if (j > 0 && (Character.isLetterOrDigit(s.charAt(j - 1)) || s.charAt(j - 1) == '_')) {
      return false;
    }
    return s.substring(j, quote).toLowerCase(java.util.Locale.ROOT).contains("f");
  }

  /** 보간 식을 코드로 남기고 짝 맞는 닫는 중괄호 다음 위치를 돌려준다. */
  private static int interpolation(String s, int from) {
    int depth = 1;
    int i = from;
    while (i < s.length() && depth > 0) {
      char c = s.charAt(i);
      if (c == '{') {
        depth++;
      } else if (c == '}') {
        depth--;
      }
      i++;
    }
    return i;
  }

  /** PHP: {@code <?php}·{@code <?=}·{@code <?} 안만 코드로 읽고 밖(HTML)은 코드 모양에서 지운다. */
  private static void php(String s, char[] raw, char[] masked) {
    int i = 0;
    while (i < s.length()) {
      int open = s.indexOf("<?", i);
      int end = open < 0 ? s.length() : open;
      for (int j = i; j < end; j++) {
        blank(masked, j);
      }
      if (open < 0) {
        return;
      }
      int body = open + 2;
      if (s.regionMatches(true, body, "php", 0, 3)) {
        body += 3;
      } else if (body < s.length() && s.charAt(body) == '=') {
        body++;
      }
      i = new Lexer(s, Style.PHP, raw, masked).run(body, s.length()) + 2;
    }
  }

  /** PHP 문자열 도우미(D-142): 보간 자리·heredoc. */
  private static final class PhpText {

    private PhpText() {}

    /** {@code $x}·{@code {$x}} 보간이 시작하나. */
    static boolean opens(String s, int i) {
      if (s.startsWith("{$", i)) {
        return true;
      }
      return s.charAt(i) == '$'
          && i + 1 < s.length()
          && (Character.isLetter(s.charAt(i + 1)) || s.charAt(i + 1) == '_');
    }

    /** 보간 식을 코드로 남기고 다음 위치를 돌려준다. */
    static int skip(String s, int i) {
      if (s.charAt(i) == '{') {
        return interpolation(s, i + 1);
      }
      int j = i + 1;
      while (j < s.length() && (Character.isLetterOrDigit(s.charAt(j)) || s.charAt(j) == '_')) {
        j++;
      }
      if (s.startsWith("->", j) && j + 2 < s.length() && Character.isLetter(s.charAt(j + 2))) {
        j += 2;
        while (j < s.length() && (Character.isLetterOrDigit(s.charAt(j)) || s.charAt(j) == '_')) {
          j++;
        }
      }
      return j;
    }

    /** {@code <<<ID}·{@code <<<"ID"}·{@code <<<'ID'}: 몸체를 지우고(보간은 남김) 닫는 이름 다음 위치를 돌려준다. */
    static int heredoc(Lexer lx, String s, int i) {
      int k = i + 3;
      while (k < s.length() && (s.charAt(k) == ' ' || s.charAt(k) == '\t')) {
        k++;
      }
      boolean nowdoc = k < s.length() && s.charAt(k) == '\'';
      int idStart = k < s.length() && (s.charAt(k) == '\'' || s.charAt(k) == '"') ? k + 1 : k;
      int idEnd = wordEnd(s, idStart);
      int body = s.indexOf('\n', idEnd);
      if (idEnd == idStart || body < 0) {
        return i + 3;
      }
      java.util.regex.Matcher m =
          java.util.regex.Pattern.compile(
                  "(?m)^[ \\t]*"
                      + java.util.regex.Pattern.quote(s.substring(idStart, idEnd))
                      + "\\b")
              .matcher(s);
      int end = m.find(body + 1) ? m.start() : s.length();
      maskBody(lx, s, body + 1, end, nowdoc);
      return end < s.length() ? m.end() : s.length();
    }

    private static int wordEnd(String s, int from) {
      int j = from;
      while (j < s.length() && (Character.isLetterOrDigit(s.charAt(j)) || s.charAt(j) == '_')) {
        j++;
      }
      return j;
    }

    private static void maskBody(Lexer lx, String s, int from, int end, boolean nowdoc) {
      int j = from;
      while (j < end) {
        if (!nowdoc && opens(s, j)) {
          j = skip(s, j);
        } else {
          lx.mask(j++);
        }
      }
    }
  }

  private static void markup(String s, char[] raw, char[] masked) {
    comments(s, "<%--", "--%>", raw, masked);
    comments(s, "<!--", "-->", raw, masked);
    String r = new String(raw);
    int i = r.indexOf("<%");
    while (i >= 0) {
      int body = i + 2;
      if (body < r.length() && (r.charAt(body) == '=' || r.charAt(body) == '!')) {
        body++;
      }
      int end = r.indexOf("%>", body);
      end = end < 0 ? r.length() : end;
      if (body < r.length() && r.charAt(body) != '@' && r.charAt(body) != '-') {
        new Lexer(r, Style.C, raw, masked).run(body, end);
      }
      i = r.indexOf("<%", end);
    }
  }

  private static void comments(String s, String open, String close, char[] raw, char[] masked) {
    int i = s.indexOf(open);
    while (i >= 0) {
      int end = s.indexOf(close, i + open.length());
      end = end < 0 ? s.length() : end + close.length();
      for (int j = i; j < end; j++) {
        blank(raw, j);
        blank(masked, j);
      }
      i = s.indexOf(open, end);
    }
  }

  private static void props(String s, char[] raw, char[] masked) {
    int start = 0;
    while (start <= s.length()) {
      int end = s.indexOf('\n', start);
      end = end < 0 ? s.length() : end;
      String line = s.substring(start, end).stripLeading();
      if (line.startsWith("#") || line.startsWith("!")) {
        for (int j = start; j < end; j++) {
          blank(raw, j);
          blank(masked, j);
        }
      }
      start = end + 1;
    }
  }
}
