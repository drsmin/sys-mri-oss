package io.github.drsmin.sysmri.core.pattern;

import java.util.Arrays;
import java.util.Objects;
import java.util.function.Function;
import java.util.regex.Pattern;

/**
 * 규칙 파일의 조건 하나: {@code <필드> <연산> [값]}. 필드 값은 호출한 쪽이 찾아 준다(노드면 {@code kind}·{@code name}·{@code
 * attr.<키>}·{@code owner.name}·{@code owner.attr.<키>}, 엣지면 {@code edge.<키>}).
 *
 * <p>연산: {@code =} 같다 · {@code !=} 다르다 · {@code ^=} 로 시작 · {@code $=} 로 끝 · {@code *=} 포함 · {@code
 * ~} 정규식 일부 일치 · {@code has=}·{@code has$=} 쉼표 목록의 한 항목이 같다·로 끝난다 · {@code ?} 값이 있다.
 *
 * @param field 필드 이름
 * @param op 연산
 * @param value 비교 값({@code ?} 이면 빈 문자열)
 */
public record Condition(String field, Op op, String value) {

  /** 연산. */
  public enum Op {
    EQ("="),
    NE("!="),
    PREFIX("^="),
    SUFFIX("$="),
    CONTAINS("*="),
    REGEX("~"),
    HAS("has="),
    HAS_SUFFIX("has$="),
    EXISTS("?");

    final String token;

    Op(String token) {
      this.token = token;
    }

    static Op of(String token) {
      return Arrays.stream(values())
          .filter(o -> o.token.equals(token))
          .findFirst()
          .orElseThrow(() -> new IllegalArgumentException("모르는 연산: " + token));
    }
  }

  public Condition {
    Objects.requireNonNull(field, "field");
    Objects.requireNonNull(op, "op");
    value = value == null ? "" : value;
    if (op == Op.REGEX) {
      Pattern.compile(value);
    }
  }

  /** {@code "owner.name $= Controller"} 같은 글 하나를 읽는다. */
  public static Condition parse(String text) {
    String[] t = text.trim().split("\\s+", 3);
    if (t.length < 2) {
      throw new IllegalArgumentException("조건은 '<필드> <연산> <값>': " + text);
    }
    Op op = Op.of(t[1]);
    if (op != Op.EXISTS && t.length < 3) {
      throw new IllegalArgumentException("값이 없다: " + text);
    }
    return new Condition(t[0], op, op == Op.EXISTS ? "" : t[2].trim());
  }

  /** 필드 값을 찾아 비교한다. 값이 없으면(null) {@code !=} 만 참. */
  public boolean test(Function<String, String> lookup) {
    String v = lookup.apply(field);
    if (v == null) {
      return op == Op.NE;
    }
    return switch (op) {
      case EQ -> v.equalsIgnoreCase(value);
      case NE -> !v.equalsIgnoreCase(value);
      case PREFIX -> v.startsWith(value);
      case SUFFIX -> v.endsWith(value);
      case CONTAINS -> v.contains(value);
      case REGEX -> Pattern.compile(value).matcher(v).find();
      case HAS -> items(v).anyMatch(i -> i.equals(value));
      case HAS_SUFFIX -> items(v).anyMatch(i -> i.endsWith(value));
      case EXISTS -> !v.isEmpty();
    };
  }

  private static java.util.stream.Stream<String> items(String v) {
    return Arrays.stream(v.split(",")).map(String::trim);
  }

  @Override
  public String toString() {
    return op == Op.EXISTS ? field + " ?" : field + " " + op.token + " " + value;
  }
}
