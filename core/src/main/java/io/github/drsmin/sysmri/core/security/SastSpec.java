package io.github.drsmin.sysmri.core.security;

import io.github.drsmin.sysmri.core.tuning.Certainty;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * 언어 하나의 코드 보안 점검 규칙 표(D-119). 언어 플러그인이 만들어 {@link SastScan#scan} 에 넘긴다 — 무엇이 사용자 입력이고(source) 무엇이
 * 위험한 호출인지(sink)는 언어마다 다르지만, 줄 나누기·주석·문자열 가리기·입력 변수 따라가기·소견 모양은 core 가 같게 한다.
 *
 * @param language 노드 언어(플러그인 id)
 * @param style 주석·문자열 문법
 * @param sources 사용자 입력 식(문자열을 가린 줄에 건다). 같은 문장에 있으면 확정(문장)
 * @param params 입력을 받는 매개변수 선언(그룹 1 = 변수 이름, 예 {@code @RequestParam String id})
 * @param assign 대입(그룹 1 = 왼쪽 변수, 그룹 2 = 연산자 이후). null 이면 입력 변수를 따라가지 않는다
 * @param destructure 구조 분해 대입(그룹 1 = 쉼표로 가른 이름들, 그룹 2 = 오른쪽). 없으면 null
 * @param append 문자열 버퍼 덧붙이기(그룹 1 = 버퍼 변수, 예 {@code sb.append(}). 없으면 null
 * @param format 문자열 서식으로 값 끼우기(문자열을 가린 줄, 예 {@code String.format(}). 없으면 null
 * @param interp 문자열 보간(주석만 지운 줄, 예 f-문자열·템플릿 리터럴). 없으면 null
 * @param sinks 위험한 호출·설정
 */
public record SastSpec(
    String language,
    SastText.Style style,
    List<Pattern> sources,
    List<Pattern> params,
    Pattern assign,
    Pattern destructure,
    Pattern append,
    Pattern format,
    Pattern interp,
    List<Sink> sinks) {

  public SastSpec {
    sources = List.copyOf(sources);
    params = List.copyOf(params);
    sinks = List.copyOf(sinks);
  }

  /** 소견을 내는 방법. */
  public enum Mode {
    /** 모양만으로 소견(알고리즘 이름·설정 값). */
    SHAPE,
    /** 같은 문장에 사용자 입력(또는 입력 변수)이 있을 때만. */
    INPUT,
    /** 입력이면 input 갈래, 아니어도 문자열 조합·보간이면 기본 갈래(추정). */
    DYNAMIC,
    /** 입력이면 input 갈래, 아니어도 인자가 리터럴만이 아니면 기본 갈래. */
    NONLITERAL,
    /** SQL 문자열 조합: SQL 낱말 문자열 + 조합, 또는 그렇게 만든 변수를 실행. */
    SQL,
    /** 비밀값: 그룹 1 = 이름(없으면 키 형식 자체), 그룹 2 = 값. */
    SECRET,
    /** {@code need} 가 맞을 때만(보안 낱말·빈 몸체). */
    WORD
  }

  /** {@code need} 를 어디에 거나. */
  public enum Scope {
    /** 호출 문장. */
    WINDOW,
    /** 그 줄 전체(대입 왼쪽 변수 이름까지) + 문장. */
    LINE,
    /** 그 줄부터 넷째 줄까지(빈 몸체 메서드 등). */
    AHEAD
  }

  /**
   * 위험한 호출·설정 하나.
   *
   * @param rule 규칙
   * @param variant 기본 갈래(없으면 null). 입력이 맞으면 {@code input} 갈래가 된다
   * @param at 위치 식
   * @param raw true 면 주석만 지운 줄에 건다(문자열 안 알고리즘 이름·값), false 면 문자열을 가린 줄
   * @param mode 소견을 내는 방법
   * @param certainty 기본 확인 수준(입력 갈래는 입력이 같은 문장에 있으면 확정(문장), 변수로 이어지면 추정)
   * @param need WORD 에서 맞아야 하는 식(문자열을 가린 글에 건다). 아니면 null
   * @param scope need 를 거는 범위
   * @param unless 문장(주석만 지운 글)에 있으면 소견을 내지 않는다(이스케이프·SafeLoader 등). 없으면 null
   * @param fileNeed 파일(주석만 지운 글)에 있어야 규칙을 건다. 없으면 null
   * @param fileUnless 파일에 있으면 규칙을 걸지 않는다(XXE 막는 설정 등). 없으면 null
   */
  public record Sink(
      SastRule rule,
      String variant,
      Pattern at,
      boolean raw,
      Mode mode,
      Certainty certainty,
      Pattern need,
      Scope scope,
      Pattern unless,
      Pattern fileNeed,
      Pattern fileUnless) {

    /** 같은 규칙에 다른 조건. */
    public Sink unless(String regex) {
      return new Sink(
          rule,
          variant,
          at,
          raw,
          mode,
          certainty,
          need,
          scope,
          Pattern.compile(regex),
          fileNeed,
          fileUnless);
    }

    public Sink need(String regex, Scope s) {
      return new Sink(
          rule,
          variant,
          at,
          raw,
          mode,
          certainty,
          Pattern.compile(regex),
          s,
          unless,
          fileNeed,
          fileUnless);
    }

    public Sink fileNeed(String regex) {
      return new Sink(
          rule,
          variant,
          at,
          raw,
          mode,
          certainty,
          need,
          scope,
          unless,
          Pattern.compile(regex),
          fileUnless);
    }

    public Sink fileUnless(String regex) {
      return new Sink(
          rule,
          variant,
          at,
          raw,
          mode,
          certainty,
          need,
          scope,
          unless,
          fileNeed,
          Pattern.compile(regex));
    }
  }

  /** 규칙 표를 차례로 쌓는 도우미. */
  public static final class Builder {
    private final String language;
    private final SastText.Style style;
    private final List<Pattern> sources = new ArrayList<>();
    private final List<Pattern> params = new ArrayList<>();
    private Pattern assign;
    private Pattern destructure;
    private Pattern append;
    private Pattern format;
    private Pattern interp;
    private final List<Sink> sinks = new ArrayList<>();

    public Builder(String language, SastText.Style style) {
      this.language = language;
      this.style = style;
    }

    public Builder source(String regex) {
      sources.add(Pattern.compile(regex));
      return this;
    }

    public Builder param(String regex) {
      params.add(Pattern.compile(regex));
      return this;
    }

    public Builder assign(String regex) {
      assign = Pattern.compile(regex);
      return this;
    }

    public Builder destructure(String regex) {
      destructure = Pattern.compile(regex);
      return this;
    }

    public Builder append(String regex) {
      append = Pattern.compile(regex);
      return this;
    }

    public Builder format(String regex) {
      format = Pattern.compile(regex);
      return this;
    }

    public Builder interp(String regex) {
      interp = Pattern.compile(regex);
      return this;
    }

    /** 문자열을 가린 줄에 거는 위험 호출. */
    public Builder code(SastRule rule, String variant, String regex, Mode mode, Certainty c) {
      return add(sink(rule, variant, regex, false, mode, c));
    }

    /** 주석만 지운 줄(문자열 안 글자 포함)에 거는 모양. */
    public Builder text(SastRule rule, String variant, String regex, Mode mode, Certainty c) {
      return add(sink(rule, variant, regex, true, mode, c));
    }

    /** 언어와 상관없는 키 형식(AWS·개인키·OpenAI·Anthropic·GitHub·Slack·Google) — 확정(문장), 갈래 key. */
    public Builder keyFormats() {
      return text(SastRule.SECRET, "key", KEY_FORMATS, Mode.SECRET, Certainty.STATEMENT);
    }

    public Builder add(Sink s) {
      sinks.add(s);
      return this;
    }

    public SastSpec build() {
      return new SastSpec(
          language, style, sources, params, assign, destructure, append, format, interp, sinks);
    }
  }

  /** 잘 알려진 키 형식. 그룹을 두지 않는다(값 자체가 근거). */
  public static final String KEY_FORMATS =
      "(?:\\bAKIA[0-9A-Z]{16}\\b|-----BEGIN (?:RSA |EC |DSA |OPENSSH |ENCRYPTED )?PRIVATE KEY-----"
          + "|\\bsk-(?:ant-|proj-)?[A-Za-z0-9_\\-]{24,}|\\bgh[pousr]_[A-Za-z0-9]{36}\\b"
          + "|\\bxox[baprs]-[A-Za-z0-9\\-]{10,}|\\bAIza[0-9A-Za-z_\\-]{35}\\b)";

  /** 조건 없는 위험 호출. */
  public static Sink sink(
      SastRule rule, String variant, String regex, boolean raw, Mode mode, Certainty c) {
    return new Sink(
        rule, variant, Pattern.compile(regex), raw, mode, c, null, Scope.WINDOW, null, null, null);
  }
}
