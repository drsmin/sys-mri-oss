package io.github.drsmin.sysmri.core.size;

/**
 * 파일 하나의 줄 세기(D-128): 전체·코드·주석·빈 줄. cloc 처럼 줄마다 하나로 센다 — 코드가 한 글자라도 있으면 코드 줄, 주석만 있으면 주석 줄, 공백뿐이면 빈
 * 줄(블록 주석 안의 빈 줄도 빈 줄). 문자열 안의 주석 표시는 따옴표를 건너뛰어 무시한다(한 줄 안에서만).
 *
 * @param lines 전체 줄
 * @param code 코드 줄
 * @param comment 주석 줄
 * @param blank 빈 줄
 */
public record SizeCount(int lines, int code, int comment, int blank) {

  public static final SizeCount ZERO = new SizeCount(0, 0, 0, 0);

  public SizeCount plus(SizeCount o) {
    return new SizeCount(lines + o.lines, code + o.code, comment + o.comment, blank + o.blank);
  }

  /** 원문 하나를 센다. */
  public static SizeCount of(String content, SizeLang.Syntax s) {
    if (content.isEmpty()) {
      return ZERO;
    }
    String[] lines = content.split("\r\n|\r|\n", -1);
    int n = lines.length;
    if (content.endsWith("\n") || content.endsWith("\r")) {
      n--; // 끝 줄바꿈 뒤의 빈 조각은 줄이 아니다
    }
    int code = 0;
    int comment = 0;
    int blank = 0;
    String[] open = {null}; // 열린 블록 주석의 끝 표시
    for (int i = 0; i < n; i++) {
      String line = lines[i];
      if (line.isBlank()) {
        blank++;
      } else if (s.cobol() && cobolComment(line) || !hasCode(line, s, open)) {
        comment++;
      } else {
        code++;
      }
    }
    return new SizeCount(n, code, comment, blank);
  }

  /** 줄 하나에 주석 밖 글자가 있나. {@code open[0]} 은 줄을 넘는 블록 주석 상태. */
  private static boolean hasCode(String line, SizeLang.Syntax s, String[] open) {
    boolean code = false;
    int j = 0;
    int len = line.length();
    while (j < len) {
      if (open[0] != null) {
        int end = line.indexOf(open[0], j);
        j = end < 0 ? len : end + open[0].length();
        open[0] = end < 0 ? open[0] : null;
        continue;
      }
      char c = line.charAt(j);
      if (Character.isWhitespace(c)) {
        j++;
      } else if (startsAny(line, j, s.line())) {
        return code;
      } else if (block(line, j, s) != null) {
        String[] b = block(line, j, s);
        open[0] = b[1];
        j += b[0].length();
      } else {
        code = true;
        j = s.quotes().indexOf(c) >= 0 ? skipQuote(line, j, c) : j + 1;
      }
    }
    return code;
  }

  /** 고정 형식 COBOL: 7번째 칸이 {@code *}·{@code /} 면 주석, 자유 형식은 {@code *>} 로 시작. */
  private static boolean cobolComment(String line) {
    if (line.length() >= 7 && (line.charAt(6) == '*' || line.charAt(6) == '/')) {
      return true;
    }
    return line.strip().startsWith("*>");
  }

  private static boolean startsAny(String line, int at, java.util.List<String> marks) {
    for (String m : marks) {
      if (line.startsWith(m, at)) {
        return true;
      }
    }
    return false;
  }

  private static String[] block(String line, int at, SizeLang.Syntax s) {
    for (String[] b : s.blocks()) {
      if (line.startsWith(b[0], at)) {
        return b;
      }
    }
    return null;
  }

  /** 따옴표를 닫는 곳 다음 자리(역슬래시 건너뜀). 안 닫히면 줄 끝. */
  private static int skipQuote(String line, int at, char q) {
    int j = at + 1;
    while (j < line.length()) {
      char c = line.charAt(j);
      if (c == '\\') {
        j += 2;
        continue;
      }
      if (c == q) {
        return j + 1;
      }
      j++;
    }
    return line.length();
  }
}
