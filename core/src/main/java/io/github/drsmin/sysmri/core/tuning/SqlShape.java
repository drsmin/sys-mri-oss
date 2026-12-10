package io.github.drsmin.sysmri.core.tuning;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * SQL 본문의 모양(D-102): 주석을 지우고 대문자로, 문자열 리터럴은 {@code 'S'}(앞이 % 면 {@code '%S'})로, 공백은 하나로. 바인드 {@code
 * ?}·문자열 치환 자리 {@code __DYN__}(언어 플러그인이 넣는다)은 그대로 둔다. 규칙은 이 모양에서 정규식·괄호 깊이로 본다 — 파서가 아니라
 * 방언(Oracle·MySQL·DB2)과 동적 SQL 을 풀어 낸 조각에도 견딘다.
 */
final class SqlShape {

  /** 블록 주석만 지운다 — 줄 주석은 언어 플러그인이 공백을 접기 전에 지운다(접힌 뒤엔 끝을 모른다). */
  private static final Pattern COMMENTS = Pattern.compile("/\\*.*?\\*/", Pattern.DOTALL);

  private static final Pattern SPACES = Pattern.compile("\\s+");

  /** 조건절이 끝나는 낱말(같은 괄호 깊이에서). */
  private static final Pattern CLAUSE_END =
      Pattern.compile(
          "\\b(?:WHERE|GROUP\\s+BY|ORDER\\s+BY|HAVING|UNION|INTERSECT|MINUS|EXCEPT|LIMIT|OFFSET"
              + "|FETCH|FOR\\s+UPDATE|(?:INNER|LEFT|RIGHT|FULL|CROSS|NATURAL)\\s+(?:OUTER\\s+)?JOIN"
              + "|JOIN|ON|CONNECT\\s+BY|START\\s+WITH|WINDOW|RETURNING|SET|VALUES|SELECT)\\b");

  private static final Pattern CLAUSE_START = Pattern.compile("\\b(WHERE|ON|HAVING)\\b");

  final String text;

  private SqlShape(String text) {
    this.text = text;
  }

  static SqlShape of(String sql) {
    return new SqlShape(shape(sql == null ? "" : sql));
  }

  static String shape(String sql) {
    String s = COMMENTS.matcher(sql).replaceAll(" ");
    StringBuilder out = new StringBuilder(s.length());
    int i = 0;
    while (i < s.length()) {
      char c = s.charAt(i);
      if (c == '\'') {
        int j = i + 1;
        StringBuilder lit = new StringBuilder();
        while (j < s.length()) {
          if (s.charAt(j) == '\'') {
            if (j + 1 < s.length() && s.charAt(j + 1) == '\'') {
              lit.append('\'');
              j += 2;
              continue;
            }
            break;
          }
          lit.append(s.charAt(j));
          j++;
        }
        out.append(lit.length() > 0 && lit.charAt(0) == '%' ? "'%S'" : "'S'");
        i = j + 1;
        continue;
      }
      out.append(Character.toUpperCase(c));
      i++;
    }
    return SPACES.matcher(out.toString().toUpperCase(Locale.ROOT)).replaceAll(" ").trim();
  }

  /** 괄호 안을 공백으로 가린 모양(괄호는 남긴다) — 바깥 문장의 절만 본다. */
  String flat() {
    StringBuilder out = new StringBuilder(text.length());
    int depth = 0;
    for (int i = 0; i < text.length(); i++) {
      char c = text.charAt(i);
      if (c == '(') {
        if (depth == 0) {
          out.append('(');
        } else {
          out.append(' ');
        }
        depth++;
      } else if (c == ')') {
        depth = Math.max(0, depth - 1);
        out.append(depth == 0 ? ')' : ' ');
      } else {
        out.append(depth == 0 ? c : ' ');
      }
    }
    return out.toString();
  }

  /** 조건절(WHERE·ON·HAVING) 조각들 — 서브쿼리 안 것까지. 각 조각은 같은 깊이의 다음 절 낱말이나 닫는 괄호까지. */
  List<String> predicates() {
    List<String> out = new ArrayList<>();
    Matcher m = CLAUSE_START.matcher(text);
    while (m.find()) {
      int start = m.end();
      int end = clauseEnd(start);
      String seg = text.substring(start, end).trim();
      if (!seg.isEmpty()) {
        out.add(seg);
      }
    }
    return out;
  }

  /** {@code from} 에서 시작한 절이 끝나는 곳: 같은 깊이의 절 낱말, 깊이를 벗어나는 닫는 괄호, 끝. */
  private int clauseEnd(int from) {
    int depth = 0;
    for (int i = from; i < text.length(); i++) {
      char c = text.charAt(i);
      if (c == '(') {
        depth++;
      } else if (c == ')') {
        if (depth == 0) {
          return i;
        }
        depth--;
      } else if (depth == 0 && Character.isLetter(c) && (i == 0 || !word(text.charAt(i - 1)))) {
        Matcher e = CLAUSE_END.matcher(text).region(i, text.length());
        if (e.lookingAt()) {
          return i;
        }
      }
    }
    return text.length();
  }

  /** 첫 바깥 SELECT 의 목록(SELECT 와 FROM 사이, 괄호 안 포함). 없으면 빈 문자열. */
  String selectList() {
    String f = flat();
    Matcher s = Pattern.compile("\\bSELECT\\b").matcher(f);
    if (!s.find()) {
      return "";
    }
    Matcher from = Pattern.compile("\\bFROM\\b").matcher(f);
    if (!from.find(s.end())) {
      return text.substring(s.end());
    }
    return text.substring(s.end(), from.start());
  }

  /** {@code open} 위치의 여는 괄호에 맞는 닫는 괄호 위치. 없으면 끝. */
  static int close(String s, int open) {
    int depth = 0;
    for (int i = open; i < s.length(); i++) {
      if (s.charAt(i) == '(') {
        depth++;
      } else if (s.charAt(i) == ')') {
        depth--;
        if (depth == 0) {
          return i;
        }
      }
    }
    return s.length();
  }

  static boolean word(char c) {
    return Character.isLetterOrDigit(c) || c == '_' || c == '$' || c == '#';
  }

  /** 근거로 싣는 조각(앞뒤를 자른다). */
  static String snippet(String s, int from, int to) {
    int a = Math.max(0, from - 20);
    int b = Math.min(s.length(), to + 20);
    return (a > 0 ? "…" : "") + s.substring(a, b).trim() + (b < s.length() ? "…" : "");
  }
}
