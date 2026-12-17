package io.github.drsmin.sysmri.core.text;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 결과서·내보내기 영어 판(D-148). 코드의 한국어 문장을 {@code t("한국어")}·{@code f("거래 {0}건", n)} 로 감싸고, 영어는 사전 파일
 * ({@code en/*.txt}, 열쇠 = 한국어 원문)에서 찾는다. 웹 화면의 {@code tr()} 와 같은 방식이다.
 *
 * <p>말 범위(스레드마다)는 셋이다.
 *
 * <ul>
 *   <li>꺼짐(기본) — 한국어 그대로. 한국어 결과서는 바뀌지 않는다.
 *   <li>{@link #record} — 한국어를 돌려주면서 (한국어 → 영어) 쌍을 모은다. 결과서 모델은 한국어로 만들어야 요지·비교(D-074·075)가 지난 회차와
 *       맞는다. 다 만든 뒤 {@link #apply} 로 모델 사본을 영어로 바꾼다.
 *   <li>{@link #direct} — 영어를 바로 돌려준다. 렌더러(HTML·시트)처럼 이미 영어로 바꾼 모델을 다루는 곳.
 * </ul>
 *
 * 사전에 없는 문장은 한국어 그대로 남는다. 감싼 문장이 사전에 있는지는 {@code TrCoverageTest} 가 소스를 읽어 막는다.
 */
public final class Tr {

  /** 사전 파일(이 패키지 {@code en/}). 새 파일은 여기에 더한다. */
  static final List<String> FILES =
      List.of(
          "en/report.txt",
          "en/criteria.txt",
          "en/chapters.txt",
          "en/checks.txt",
          "en/history.txt",
          "en/agent.txt",
          "en/contrib.txt",
          "en/misc.txt",
          "en/cli.txt",
          "en/output.txt",
          "en/guide.txt",
          "en/prompts.txt",
          "en/brief.txt");

  /** 이어 붙은 값 안에서도 먼저 통째로 바꿀 만큼 긴 쌍(글자 수). */
  private static final int LONG = 60;

  private static final Pattern BRACKET =
      Pattern.compile("([\\[(](?:[^\\[\\]()가-힣]* )?)([가-힣][가-힣 ]*)([\\])])");

  private static final Pattern SEP = Pattern.compile(" → | ← |, | · |: ");

  private static final Pattern SLOT = Pattern.compile("\\{([^{}]*)}");

  private enum Mode {
    OFF,
    RECORD,
    DIRECT
  }

  private static final Map<String, String> DICT = load();
  private static final ThreadLocal<Mode> MODE = ThreadLocal.withInitial(() -> Mode.OFF);
  private static final ThreadLocal<Map<String, String>> SEEN = new ThreadLocal<>();

  private Tr() {}

  /** 모은 쌍과 결과. */
  public record Recorded<T>(T value, Map<String, String> pairs) {}

  /** 영어 판으로 만들지: {@code lang} 이 en 으로 시작하면. */
  public static boolean english(String lang) {
    return lang != null && lang.strip().toLowerCase(java.util.Locale.ROOT).startsWith("en");
  }

  /** 지금 영어 범위 안인지(모으는 중이거나 바로 영어). */
  public static boolean active() {
    return MODE.get() != Mode.OFF;
  }

  /** 한국어 모델을 만들며 (한국어 → 영어) 쌍을 모은다. */
  public static <T> Recorded<T> record(Supplier<T> build) {
    Mode before = MODE.get();
    Map<String, String> outer = SEEN.get();
    Map<String, String> pairs = new LinkedHashMap<>();
    MODE.set(Mode.RECORD);
    SEEN.set(pairs);
    try {
      T v = build.get();
      if (outer != null) {
        outer.putAll(pairs);
      }
      return new Recorded<>(v, pairs);
    } finally {
      MODE.set(before);
      SEEN.set(outer);
    }
  }

  /** 안에서 감싼 문장이 영어로 바로 나온다. */
  public static <T> T direct(Supplier<T> render) {
    Mode before = MODE.get();
    MODE.set(Mode.DIRECT);
    try {
      return render.get();
    } finally {
      MODE.set(before);
    }
  }

  /** 문장 하나. */
  public static String t(String ko) {
    if (ko == null) {
      return null;
    }
    Mode m = MODE.get();
    if (m == Mode.OFF) {
      return ko;
    }
    String en = DICT.get(ko);
    return out(m, ko, en);
  }

  /** 자리 {@code {0}}·{@code {1}}… 를 채운 문장. 값은 그대로 넣는다(한국어 값은 그 값을 만든 곳이 따로 감싼다). */
  public static String f(String ko, Object... args) {
    String k = fill(ko, args);
    Mode m = MODE.get();
    if (m == Mode.OFF) {
      return k;
    }
    String en = DICT.get(ko);
    if (en == null) {
      return out(m, k, null);
    }
    Object[] ea = new Object[args.length];
    for (int i = 0; i < args.length; i++) {
      ea[i] = args[i] instanceof String v ? english(m, v) : args[i];
    }
    return out(m, k, fill(en, ea));
  }

  /** 자리 값의 영어: 이번에 모은 쌍 → 사전 → 그대로. */
  private static String english(Mode m, String v) {
    if (v.isEmpty() || !hangul(v)) {
      return v;
    }
    Map<String, String> s = SEEN.get();
    String en = s == null ? null : s.get(v);
    if (en == null) {
      en = DICT.get(v);
    }
    if (en == null) {
      en = base().apply(v); // 사전 틀·이은 값 조각(원문 {0} · 날짜 등)
    }
    return en;
  }

  private static volatile Translator base;

  /** 사전만 쓰는 바꾸개(모은 쌍 없음). */
  private static Translator base() {
    Translator b = base;
    if (b == null) {
      b = new Translator(Map.of());
      base = b;
    }
    return b;
  }

  /**
   * 감싼 조각을 이어 붙인 문장: 한국어로 한 번, 영어로 한 번 만들어 쌍으로 모은다(모으는 중일 때만). 사전에 통째로 넣기 어려운 목록·건수 문장(지난 분석 대비 "모듈
   * 변경 2, 테이블 추가 1" 등)이 다른 문장의 자리 값으로 들어갈 때 쓴다. 바로 쓰기·꺼짐이면 한 번만 만든다.
   */
  public static String both(Supplier<String> build) {
    Mode m = MODE.get();
    if (m != Mode.RECORD) {
      return build.get();
    }
    String ko = build.get();
    String en = direct(build);
    return out(m, ko, en);
  }

  /** 이름 자리({@code {tables}}) 를 채운 문장 — 결과서 기준(criteria)·말투(voice) 문장용. */
  public static String named(String ko, Map<String, String> vars) {
    String k = fillNamed(ko, vars);
    Mode m = MODE.get();
    if (m == Mode.OFF) {
      return k;
    }
    String en = DICT.get(ko);
    if (en == null) {
      return out(m, k, null);
    }
    Map<String, String> ev = new LinkedHashMap<>();
    vars.forEach((n, v) -> ev.put(n, v == null ? null : english(m, v)));
    return out(m, k, fillNamed(en, ev));
  }

  /** 영어를 사전 말고 다른 곳(규칙 영어 판 D-147)에서 가져온 쌍. {@code en} 이 null 이면 한국어 그대로. */
  public static String pair(String ko, String en) {
    Mode m = MODE.get();
    if (m == Mode.OFF || ko == null) {
      return ko;
    }
    return out(m, ko, en);
  }

  private static String out(Mode m, String ko, String en) {
    if (en == null || en.equals(ko)) {
      return ko;
    }
    if (m == Mode.DIRECT) {
      return en;
    }
    Map<String, String> s = SEEN.get();
    if (s != null) {
      s.put(ko, en);
    }
    return ko;
  }

  /** 영어 → 한국어(사전을 거꾸로). 영어로 바꾼 칸의 색(중요도) 판정처럼 한국어 값이 필요한 곳. 없으면 그대로. */
  public static String korean(String s) {
    String k = REVERSE.get(s);
    return k == null ? s : k;
  }

  private static final Map<String, String> REVERSE = reverse();

  private static Map<String, String> reverse() {
    Map<String, String> r = new LinkedHashMap<>();
    DICT.forEach((k, v) -> r.putIfAbsent(v, k));
    return r;
  }

  /**
   * 모은 쌍으로 문장을 바꾼다: 통째로 맞으면 그것으로, 아니면 긴 한국어부터 문장 안에서 찾아 바꾼다(감싼 문장이 다른 문장 안에 이어 붙은 경우). 두 글자 이하 한국어는
   * 앞뒤가 한글이 아닐 때만 바꾼다(데이터 이름 속 낱말을 건드리지 않게).
   */
  public static String apply(String s, Translator tr) {
    return tr.apply(s);
  }

  /** 모은 쌍 + 사전으로 만든 바꾸개. */
  public static Translator translator(Map<String, String> pairs) {
    return new Translator(pairs);
  }

  /** 문장 바꾸개(D-148). */
  private record Tpl(Pattern re, List<String> names, String en) {}

  private static volatile List<Tpl> templates;

  /** 사전의 자리 있는 틀(글자 부분에 한글이 있는 것만), 긴 틀 먼저. */
  private static List<Tpl> templates() {
    List<Tpl> t = templates;
    if (t != null) {
      return t;
    }
    List<String> keys = new ArrayList<>();
    DICT.forEach(
        (k, v) -> {
          if (SLOT.matcher(k).find() && hangul(SLOT.matcher(k).replaceAll(""))) {
            keys.add(k);
          }
        });
    keys.sort(Comparator.comparingInt(String::length).reversed());
    List<Tpl> out = new ArrayList<>();
    for (String k : keys) {
      Matcher sm = SLOT.matcher(k);
      StringBuilder re = new StringBuilder();
      List<String> names = new ArrayList<>();
      int last = 0;
      while (sm.find()) {
        re.append(Pattern.quote(k.substring(last, sm.start()))).append("(.+?)");
        names.add(sm.group(1));
        last = sm.end();
      }
      re.append(Pattern.quote(k.substring(last)));
      out.add(new Tpl(Pattern.compile(re.toString(), Pattern.DOTALL), names, DICT.get(k)));
    }
    templates = List.copyOf(out);
    return templates;
  }

  public static final class Translator {
    private final Map<String, String> whole;
    private final List<Map.Entry<String, String>> parts;

    Translator(Map<String, String> pairs) {
      Map<String, String> w = new LinkedHashMap<>(pairs);
      DICT.forEach(
          (k, v) -> {
            if (!SLOT.matcher(k).find()) {
              w.putIfAbsent(k, v);
            }
          });
      this.whole = w;
      List<Map.Entry<String, String>> p = new ArrayList<>(pairs.entrySet());
      p.sort(
          Comparator.comparingInt((Map.Entry<String, String> e) -> e.getKey().length()).reversed());
      this.parts = Collections.unmodifiableList(p);
    }

    public String apply(String s) {
      if (s == null || s.isEmpty() || !hangul(s)) {
        return s;
      }
      String out = first(longFirst(s));
      for (Map.Entry<String, String> e : parts) {
        String k = e.getKey();
        if (!hangul(out)) {
          break;
        }
        if (k.length() < 2 || !out.contains(k)) {
          continue;
        }
        out =
            k.codePointCount(0, k.length()) <= 2
                ? bounded(out, k, e.getValue())
                : out.replace(k, e.getValue());
      }
      return out;
    }

    /** 긴 문장 쌍(확인 수준·범위 메모)은 " · " 로 나누기 전에 통째로 바꾼다(메모 안에도 " · " 가 있다). */
    private String longFirst(String s) {
      String out = s;
      for (Map.Entry<String, String> e : parts) {
        if (e.getKey().length() < LONG) {
          break;
        }
        if (out.contains(e.getKey())) {
          out = out.replace(e.getKey(), e.getValue());
        }
      }
      return out;
    }

    /** 통째·틀 → 조각 → 가운뎃점 목록 순으로 처음 맞는 것. */
    private String first(String s) {
      String out = piece(s);
      if (out.equals(s) && SEP.matcher(s).find()) {
        out = pieces(s);
      }
      if (out.equals(s) && s.indexOf('·') > 0) {
        String d = dotted(s);
        out = hangul(d) ? s : d;
      }
      return hangul(out) ? bracketed(out) : out;
    }

    /** 원문 값 뒤 괄호 속 낱말(개인정보 종류 {@code [계좌번호]}·{@code (성명)})은 사전에 있으면 영어로. */
    private String bracketed(String s) {
      Matcher m = BRACKET.matcher(s);
      StringBuilder sb = new StringBuilder();
      while (m.find()) {
        String w = whole.get(m.group(2));
        String rep = w == null || hangul(w) ? m.group() : m.group(1) + w + m.group(3);
        m.appendReplacement(sb, Matcher.quoteReplacement(rep));
      }
      return m.appendTail(sb).toString();
    }

    /** 통째 → 틀. */
    private String piece(String s) {
      String w = whole.get(s);
      return w != null ? w : template(s);
    }

    /** 이어 붙인 값(단계 사슬 " → "·목록 ", "·" · ")은 조각마다 맞춘다. */
    private String pieces(String s) {
      StringBuilder sb = new StringBuilder();
      Matcher m = SEP.matcher(s);
      int last = 0;
      while (m.find()) {
        sb.append(piece(s.substring(last, m.start()))).append(m.group());
        last = m.end();
      }
      return sb.append(piece(s.substring(last))).toString();
    }

    /**
     * 사전의 자리 있는 문장 틀로 통째 맞추기(모으지 못한 문장용 — 분석기가 만든 근거·머리 정보 값 등). 자리 값은 낱말이면 영어로, 아니면 그대로. 안 맞으면
     * 그대로.
     */
    public String template(String s) {
      if (s == null || !hangul(s)) {
        return s;
      }
      for (Tpl tp : templates()) {
        Matcher m = tp.re().matcher(s);
        if (!m.matches()) {
          continue;
        }
        Map<String, String> vars = new LinkedHashMap<>();
        boolean ok = true;
        for (int i = 0; i < tp.names().size() && ok; i++) {
          String v = m.group(i + 1);
          String e = hangul(v) ? slot(v) : v;
          ok = !hangul(e);
          vars.putIfAbsent(tp.names().get(i), e);
        }
        if (ok) {
          return fillNamed(tp.en(), vars);
        }
      }
      return s;
    }

    /** 틀 자리 값: 통째·틀 → 이은 값 조각 → 가운뎃점(·)으로 이은 낱말들(가장 긴 사전 낱말부터). */
    private String slot(String v) {
      String e = piece(v);
      if (hangul(e) && SEP.matcher(v).find()) {
        e = pieces(v);
      }
      if (hangul(e) && v.indexOf('·') > 0) {
        e = dotted(v);
      }
      return e;
    }

    /** "모듈·화면·진입점·테이블" 처럼 · 로 이은 사전 낱말들(낱말 안에도 · 가 있을 수 있어 긴 것부터 맞춘다). */
    String dotted(String v) {
      String[] w = v.split("·", -1);
      List<String> out = new ArrayList<>();
      int i = 0;
      while (i < w.length) {
        int j = w.length;
        String hit = null;
        for (; j > i; j--) {
          String c = String.join("·", java.util.Arrays.asList(w).subList(i, j));
          String e = whole.get(c);
          if (e != null) {
            hit = e;
            break;
          }
        }
        if (hit == null) {
          hit = piece(w[i]);
          j = i + 1;
        }
        out.add(hit);
        i = j;
      }
      return String.join(", ", out);
    }

    private static String bounded(String s, String k, String v) {
      StringBuilder sb = new StringBuilder();
      int from = 0;
      int i;
      while ((i = s.indexOf(k, from)) >= 0) {
        int end = i + k.length();
        boolean ok =
            (i == 0 || !isHangul(s.charAt(i - 1)))
                && (end >= s.length() || !isHangul(s.charAt(end)))
                && counted(s, i, end);
        sb.append(s, from, i).append(ok ? v : k);
        from = end;
      }
      return sb.append(s.substring(from)).toString();
    }

    /** 짧은 낱말은 건수 옆에서만 바꾼다("높음 3", "3 높음") — 긴 이름 속 같은 낱말을 잘못 바꾸지 않게. */
    private static boolean counted(String s, int i, int end) {
      boolean after =
          end + 1 < s.length() && s.charAt(end) == ' ' && Character.isDigit(s.charAt(end + 1));
      boolean before = i >= 2 && s.charAt(i - 1) == ' ' && Character.isDigit(s.charAt(i - 2));
      return after || before || (i == 0 && end == s.length());
    }
  }

  /** 한글이 든 문장인지. */
  public static boolean hangul(String s) {
    for (int i = 0; i < s.length(); i++) {
      if (isHangul(s.charAt(i))) {
        return true;
      }
    }
    return false;
  }

  private static boolean isHangul(char c) {
    return (c >= '가' && c <= '힣') || (c >= 'ㄱ' && c <= 'ㆎ');
  }

  static String fill(String template, Object... args) {
    if (args.length == 0) {
      return template;
    }
    Matcher m = SLOT.matcher(template);
    StringBuilder sb = new StringBuilder();
    while (m.find()) {
      String name = m.group(1);
      String v = m.group();
      if (name.length() == 1 && Character.isDigit(name.charAt(0))) {
        int i = name.charAt(0) - '0';
        if (i < args.length) {
          v = String.valueOf(args[i]);
        }
      }
      m.appendReplacement(sb, Matcher.quoteReplacement(v));
    }
    m.appendTail(sb);
    return sb.toString();
  }

  static String fillNamed(String template, Map<String, String> vars) {
    Matcher m = SLOT.matcher(template);
    StringBuilder sb = new StringBuilder();
    while (m.find()) {
      String v = vars.get(m.group(1));
      m.appendReplacement(sb, Matcher.quoteReplacement(v == null ? m.group() : v));
    }
    m.appendTail(sb);
    return sb.toString();
  }

  /** 사전 전체(시험용). */
  static Map<String, String> dictionary() {
    return DICT;
  }

  /** 사전 파일: 한국어 한 줄, 바로 다음 줄에 {@code = 영어}. 빈 줄·{@code #} 줄은 건너뛴다. 같은 한국어가 두 번 나오면 실패한다. */
  static Map<String, String> load() {
    Map<String, String> d = new LinkedHashMap<>();
    for (String f : FILES) {
      try (InputStream in = Tr.class.getResourceAsStream(f)) {
        if (in == null) {
          continue;
        }
        parse(new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8)), f, d);
      } catch (IOException e) {
        throw new UncheckedIOException(e);
      }
    }
    return Collections.unmodifiableMap(d);
  }

  static void parse(BufferedReader r, String source, Map<String, String> d) throws IOException {
    String ko = null;
    int no = 0;
    String line;
    while ((line = r.readLine()) != null) {
      no++;
      if (line.isBlank() || line.startsWith("#")) {
        continue;
      }
      if (line.startsWith("= ") || line.equals("=")) {
        if (ko == null) {
          throw new IllegalStateException(source + ":" + no + " 한국어 줄 없이 '= 영어'");
        }
        String en = line.length() > 2 ? line.substring(2) : "";
        if (d.put(ko, en) != null) {
          throw new IllegalStateException(source + ":" + no + " 같은 한국어가 두 번: " + ko);
        }
        ko = null;
      } else {
        if (ko != null) {
          throw new IllegalStateException(source + ":" + no + " 영어 줄('= …')이 없다: " + ko);
        }
        ko = line;
      }
    }
    if (ko != null) {
      throw new IllegalStateException(source + " 끝: 영어 줄이 없다: " + ko);
    }
  }
}
