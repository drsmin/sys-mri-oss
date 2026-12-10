package io.github.drsmin.sysmri.lang.js;

import io.github.drsmin.sysmri.lang.js.JsToken.Kind;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** 토큰 목록 위의 괄호 짝·문장 끝·인자 나누기(D-111). */
final class JsToks {

  /** 줄바꿈 뒤라도 앞 문장에 이어지는 낱말(연산자 낱말). */
  private static final Set<String> CONT_WORDS =
      Set.of("instanceof", "in", "of", "as", "satisfies", "extends", "implements", "keyof");

  final List<JsToken> t;

  JsToks(List<JsToken> t) {
    this.t = t;
  }

  int size() {
    return t.size();
  }

  JsToken at(int i) {
    return i >= 0 && i < t.size() ? t.get(i) : null;
  }

  boolean is(int i, String s) {
    JsToken k = at(i);
    return k != null && k.is(s);
  }

  /** i 번째가 문자열 토큰인가. */
  boolean str(int i) {
    JsToken x = at(i);
    return x != null && x.kind() == JsToken.Kind.STRING;
  }

  /** i 번째가 {@code name(} 이고 그 다음이 문자열인가({@code import('x')}·{@code createFileRoute('/x')}). */
  boolean callWithString(int i, String name) {
    return is(i, name) && is(i + 1, "(") && str(i + 2);
  }

  static boolean open(JsToken k) {
    return k.kind() == Kind.PUNCT
        && (k.text().equals("(")
            || k.text().equals("[")
            || k.text().equals("{")
            || k.text().equals("${"));
  }

  static boolean close(JsToken k) {
    return k.kind() == Kind.PUNCT
        && (k.text().equals(")")
            || k.text().equals("]")
            || k.text().equals("}")
            || k.text().equals("}$"));
  }

  /** {@code i} 의 여는 괄호와 짝인 닫는 괄호 자리(없으면 끝). */
  int close(int i) {
    int d = 0;
    for (int k = i; k < t.size(); k++) {
      JsToken x = t.get(k);
      if (open(x)) {
        d++;
      } else if (close(x) && --d == 0) {
        return k;
      }
    }
    return t.size();
  }

  /** 문장 끝: {@code ;}·짝 없는 닫는 괄호 자리, 또는 줄바꿈으로 끝난 것으로 보이는 자리(자동 세미콜론 추정). 돌려준 자리는 문장에 들지 않는다. */
  int stmtEnd(int i, int limit) {
    int d = 0;
    for (int k = i; k < limit; k++) {
      JsToken x = t.get(k);
      if (d == 0 && k > i && x.nl() && endable(t.get(k - 1)) && starts(x)) {
        return k;
      }
      if (open(x)) {
        d++;
      } else if (close(x)) {
        if (d == 0) {
          return k;
        }
        d--;
      } else if (d == 0 && x.is(";")) {
        return k;
      }
    }
    return limit;
  }

  /** 줄 끝에서 문장이 끝날 수 있는 토큰. */
  private static boolean endable(JsToken p) {
    return switch (p.kind()) {
      case IDENT, STRING, TEMPLATE, NUMBER, REGEX, JSX_END -> true;
      case PUNCT -> Set.of(")", "]", "}", "}$", "++", "--").contains(p.text());
      default -> false;
    };
  }

  /** 줄 머리에서 새 문장을 여는 토큰. */
  private static boolean starts(JsToken x) {
    return (x.kind() == Kind.IDENT && !CONT_WORDS.contains(x.text())) || x.kind() == Kind.STRING;
  }

  /** {@code (}·{@code [}·{@code {} 안을 맨 위 쉼표로 나눈 [시작, 끝) 목록. */
  List<int[]> split(int openAt, int closeAt) {
    List<int[]> out = new ArrayList<>();
    int d = 0;
    int start = openAt + 1;
    for (int k = openAt + 1; k < closeAt; k++) {
      JsToken x = t.get(k);
      if (open(x)) {
        d++;
      } else if (close(x)) {
        d--;
      } else if (d == 0 && x.is(",")) {
        out.add(new int[] {start, k});
        start = k + 1;
      }
    }
    if (start < closeAt) {
      out.add(new int[] {start, closeAt});
    }
    return out;
  }

  /** [from, to) 맨 위 깊이에서 {@code s} 기호 자리(없으면 -1). */
  int find(int from, int to, String s) {
    int d = 0;
    for (int k = from; k < to; k++) {
      JsToken x = t.get(k);
      if (d == 0 && x.is(s)) {
        return k;
      }
      if (open(x)) {
        d++;
      } else if (close(x)) {
        d--;
      }
    }
    return -1;
  }

  /** [from, to) 어디서든 {@code s} 가 있나. */
  boolean any(int from, int to, String s) {
    for (int k = from; k < Math.min(to, t.size()); k++) {
      if (t.get(k).is(s)) {
        return true;
      }
    }
    return false;
  }

  /** {@code <…>} 형 인자를 건너뛴 자리(없으면 그대로). */
  int skipAngles(int i) {
    if (!is(i, "<")) {
      return i;
    }
    int d = 0;
    for (int k = i; k < t.size() && k < i + 200; k++) {
      JsToken x = t.get(k);
      if (x.is("<")) {
        d++;
      } else if (x.is(">")) {
        if (--d == 0) {
          return k + 1;
        }
      } else if (x.is(">>")) {
        d -= 2;
        if (d <= 0) {
          return k + 1;
        }
      } else if (x.is(";") || x.is("=>") && d <= 0) {
        return i;
      }
    }
    return i;
  }
}
