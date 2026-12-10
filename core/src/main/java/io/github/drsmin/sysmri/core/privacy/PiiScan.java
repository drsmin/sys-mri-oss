package io.github.drsmin.sysmri.core.privacy;

import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.NodeKind;
import io.github.drsmin.sysmri.core.security.SastScan;
import io.github.drsmin.sysmri.core.security.SastText;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 원문에서 개인정보 흐름의 사실을 줍는다(D-120). 언어 플러그인이 {@link Spec}(화면 출력·URL 매개변수·외부 전송 모양)을 주고, 마스킹·암호화 호출 모양은
 * 여기 공통이다. 결과는 CONTAINER {@code pii:<언어>:<경로>:<줄>:<사실>[:<이름>]} 노드 — 판정({@link Privacy})이 담은 메서드·닿는
 * 화면을 붙이고, 마스킹·암호화 사실은 SQL 호출 경로에 그런 처리가 있는지 볼 때 쓴다. 이름 사전은 기본({@link PiiDict#DEFAULT})만 쓴다.
 */
public final class PiiScan {

  /** 사실 노드 id 머리. */
  public static final String PREFIX = "pii:";

  public static final String FACT = "pii.fact";
  public static final String VARIANT = "pii.variant";
  public static final String KIND = "pii.kind";
  public static final String NAME = "pii.name";
  public static final String CERTAINTY = "pii.certainty";
  public static final String EVIDENCE = "pii.evidence";
  public static final String NOTE = "pii.note";

  /** 코드 보안 점검 표식({@code sast-scan:<언어>})에 붙여 이 점검도 했음을 알리는 속성(D-120 뒤 분석). */
  public static final String MARKER = "pii.scanned";

  /** 사실 종류. */
  public enum Fact {
    MASK("mask", "마스킹 처리"),
    CRYPTO("crypto", "암호화 처리"),
    SCREEN("screen", "화면 출력"),
    URL("url", "URL 전달"),
    EXTERNAL("external", "외부 전송");

    final String id;
    final String title;

    Fact(String id, String title) {
      this.id = id;
      this.title = title;
    }

    public String id() {
      return id;
    }

    static Fact of(String id) {
      for (Fact f : values()) {
        if (f.id.equals(id)) {
          return f;
        }
      }
      return null;
    }
  }

  /** 마스킹 호출·표시 모양(언어 공통). */
  static final Pattern MASK =
      Pattern.compile(
          "(?i)(?:\\b|_)mask\\w*\\s*\\(|\\bmask(?:ing)?(?:utils?|helper|service)?\\s*\\.\\s*\\w+\\s*\\(|@\\w*mask\\w*"
              + "|fn:mask|replace(?:All)?\\s*\\([^)]*\\*|\\.overlay\\s*\\(|[\"']\\*{3,}|\\*{3,}[\"']|\\bredact\\w*\\s*\\(");

  /** 암호화·복호화 호출 모양(언어 공통). */
  static final Pattern CRYPTO =
      Pattern.compile(
          "(?i)\\b(?:en|de)crypt\\w*\\s*\\(|\\b(?:aes|aria|seed|rsa)(?:_?\\w{0,12})?\\s*\\(|\\b(?:enc|dec)(?:str|data|val|value|text|string|_[a-z]+)?\\s*\\("
              + "|Cipher\\s*\\.\\s*getInstance|\\b(?:damo\\w*|cubeone\\w*|xecure\\w*|safedb\\w*|scpdb\\w*|ksign\\w*|petra\\w*|dguard\\w*"
              + "|kmsclient|fernet)\\b|typeHandler\\s*=\\s*[\"']?[\\w.]*(?:enc|crypt|cipher|secure)");

  private static final int WINDOW = 12;
  private static final int EVIDENCE_MAX = 160;

  private PiiScan() {}

  /** 파일 하나를 훑는다. 시험·외부 라이브러리 경로면 빈 목록. */
  public static List<CodeNode> scan(Spec spec, String path, String content) {
    if (SastScan.skipped(path)) {
      return List.of();
    }
    Run r = new Run(spec, path, SastText.of(content, spec.style));
    for (int i = 0; i < r.t.lines(); i++) {
      if (!r.t.raw(i).isBlank()) {
        r.line(i);
      }
    }
    return r.out;
  }

  /** 사실 하나: 종류·이름은 마스킹·암호화면 null. */
  private record Hit(
      Fact fact, String variant, PiiKind kind, String name, boolean statement, String note) {}

  /** 파일 하나를 훑는 동안의 것. */
  private static final class Run {
    final Spec spec;
    final String path;
    final SastText t;
    final List<CodeNode> out = new ArrayList<>();
    final Set<String> seen = new HashSet<>();

    Run(Spec spec, String path, SastText t) {
      this.spec = spec;
      this.path = path;
      this.t = t;
    }

    void line(int i) {
      String raw = t.raw(i);
      boolean masked = MASK.matcher(raw).find();
      boolean crypto = CRYPTO.matcher(raw).find();
      if (masked) {
        add(i, raw, new Hit(Fact.MASK, null, null, null, true, ""));
      }
      if (crypto) {
        add(i, raw, new Hit(Fact.CRYPTO, null, null, null, true, ""));
      }
      for (Sink s : spec.sinks) {
        sink(i, raw, s, masked || crypto);
      }
    }

    void sink(int i, String raw, Sink s, boolean treated) {
      Matcher m = s.pattern.matcher(s.code ? t.masked(i) : raw);
      while (m.find()) {
        if (!applies(s, i, raw)) {
          continue;
        }
        if (s.fact == Fact.EXTERNAL) {
          if (!treated) {
            external(i, s, raw); // 같은 줄에서 마스킹·암호화했으면 내지 않는다
          }
          return;
        }
        String expr = m.groupCount() >= 1 && m.group(1) != null ? m.group(1) : m.group();
        if (!MASK.matcher(expr).find() && !CRYPTO.matcher(expr).find()) {
          names(expr, s.lastOnly)
              .forEach(n -> add(i, raw, new Hit(s.fact, s.variant, n.kind(), n.name(), true, "")));
        }
      }
    }

    boolean applies(Sink s, int i, String raw) {
      return (s.need == null || window(t, i, s.needLines, s.need))
          && (s.unless == null || !s.unless.matcher(raw).find());
    }

    /** 외부 전송: 같은 줄에 개인정보 이름이 있으면 확정(문장), 앞 몇 줄(메서드 경계 안)에만 있으면 추정. */
    void external(int i, Sink s, String raw) {
      List<PiiDict.Named> here = PiiDict.DEFAULT.find(raw);
      if (!here.isEmpty()) {
        PiiDict.Named n = here.get(0);
        add(i, raw, new Hit(Fact.EXTERNAL, s.variant, n.kind(), n.name(), true, ""));
        return;
      }
      for (int j = i - 1; j >= Math.max(0, i - WINDOW) && !boundary(t.raw(j)); j--) {
        List<PiiDict.Named> near = PiiDict.DEFAULT.find(t.raw(j));
        if (!near.isEmpty()) {
          PiiDict.Named n = near.get(0);
          add(
              i,
              raw,
              new Hit(
                  Fact.EXTERNAL,
                  s.variant,
                  n.kind(),
                  n.name(),
                  false,
                  (i - j) + "줄 위 " + n.name()));
          return;
        }
      }
    }

    void add(int i, String raw, Hit h) {
      int line = i + 1;
      String id =
          PREFIX
              + spec.language
              + ":"
              + path
              + ":"
              + line
              + ":"
              + h.fact.id
              + (h.name == null ? "" : ":" + h.name);
      if (!seen.add(id)
          || h.kind != null && !seen.add(line + ":" + h.fact.id + ":" + h.kind.id())) {
        return; // 같은 줄·같은 사실·같은 종류는 하나
      }
      Map<String, String> a = new LinkedHashMap<>();
      a.put(FACT, h.fact.id);
      if (h.variant != null) {
        a.put(VARIANT, h.variant);
      }
      if (h.kind != null) {
        a.put(KIND, h.kind.id());
        a.put(NAME, h.name);
        a.put(CERTAINTY, h.statement ? "statement" : "inferred");
      }
      String ev = raw.strip();
      a.put(EVIDENCE, ev.length() > EVIDENCE_MAX ? ev.substring(0, EVIDENCE_MAX) + "…" : ev);
      if (!h.note.isEmpty()) {
        a.put(NOTE, h.note);
      }
      out.add(
          new CodeNode(
              id,
              NodeKind.CONTAINER,
              spec.language,
              h.fact.title,
              path + ":" + line,
              Map.copyOf(a)));
    }
  }

  private static List<PiiDict.Named> names(String expr, boolean lastOnly) {
    if (!lastOnly) {
      return PiiDict.DEFAULT.find(expr);
    }
    PiiKind k = PiiDict.DEFAULT.kind(expr);
    return k == null ? List.of() : List.of(new PiiDict.Named(expr.trim(), k));
  }

  private static final Pattern BOUNDARY =
      Pattern.compile(
          "^\\s*(?:(?:public|private|protected|static|final|async|export)\\s+)*(?:def|function|class)\\s"
              + "|^\\s*(?:public|private|protected)\\s+[\\w<>\\[\\], ]+\\s+\\w+\\s*\\(");

  private static boolean boundary(String line) {
    return BOUNDARY.matcher(line).find();
  }

  private static boolean window(SastText t, int i, int back, Pattern need) {
    for (int j = i; j >= Math.max(0, i - back); j--) {
      if (need.matcher(t.raw(j)).find()) {
        return true;
      }
    }
    return false;
  }

  /** 모양 하나. */
  record Sink(
      Fact fact,
      String variant,
      Pattern pattern,
      boolean code,
      boolean lastOnly,
      Pattern need,
      int needLines,
      Pattern unless) {}

  /** 언어 하나의 모양 묶음. */
  public static final class Spec {
    final String language;
    final SastText.Style style;
    final List<Sink> sinks = new ArrayList<>();

    public Spec(String language, SastText.Style style) {
      this.language = language;
      this.style = style;
    }

    /** 화면 출력: 무리 1 = 찍는 식(마지막 이름으로 종류를 본다). */
    public Spec screen(String variant, String regex) {
      sinks.add(new Sink(Fact.SCREEN, variant, Pattern.compile(regex), false, true, null, 0, null));
      return this;
    }

    /** 화면 출력이되 앞 줄에 조건이 있어야 할 때. */
    public Spec screen(String variant, String regex, String unless) {
      sinks.add(
          new Sink(
              Fact.SCREEN,
              variant,
              Pattern.compile(regex),
              false,
              true,
              null,
              0,
              Pattern.compile(unless)));
      return this;
    }

    /** URL 전달: 무리 1 = 매개변수 이름. {@code need} 가 있으면 그 줄 또는 앞 {@code back} 줄에 그 모양이 있어야 한다. */
    public Spec url(String variant, String regex, String need, int back) {
      sinks.add(
          new Sink(
              Fact.URL,
              variant,
              Pattern.compile(regex),
              false,
              true,
              need == null ? null : Pattern.compile(need),
              back,
              null));
      return this;
    }

    /** 외부 전송: 문자열을 지운 줄에서 호출 모양을 찾고, 개인정보 이름은 같은 줄·앞 줄에서 찾는다. */
    public Spec external(String variant, String regex) {
      sinks.add(
          new Sink(Fact.EXTERNAL, variant, Pattern.compile(regex), true, false, null, 0, null));
      return this;
    }

    /** 외부 전송이되 원문 줄(문자열 포함)에서 모양을 찾는다(절대 URL 등). */
    public Spec externalText(String variant, String regex) {
      sinks.add(
          new Sink(Fact.EXTERNAL, variant, Pattern.compile(regex), false, false, null, 0, null));
      return this;
    }
  }

  /** 사실 노드인가. */
  public static boolean isFact(CodeNode n) {
    return n.kind() == NodeKind.CONTAINER && n.id().startsWith(PREFIX);
  }

  static Fact factOf(CodeNode n) {
    return Fact.of(n.attributes().getOrDefault(FACT, ""));
  }
}
