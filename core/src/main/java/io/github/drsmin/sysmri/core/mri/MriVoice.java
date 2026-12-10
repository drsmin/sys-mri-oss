package io.github.drsmin.sysmri.core.mri;

import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.NodeKind;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * 결과서 말투(D-110): 분석 대상 언어·환경에 맞는 용어·장 문장·소견 권고. core 의 {@value #DEFAULT_RESOURCE} 가 언어 중립 바탕을 깔고,
 * 언어 플러그인이 {@value #RESOURCE} 로 프로필(예: {@code [python] when = language:python})을 더한다. 그래프에 맞는 프로필
 * 값이 하나로 모이면 그것을, 여러 프로필이 다르게 말하면(섞인 시스템) 중립 바탕을 쓴다. 사용자 결과서 기준 파일(--criteria)의 값은 늘 이긴다. 새 언어는 문구
 * 파일만 더하면 된다.
 */
public final class MriVoice {

  /** 플러그인 jar 마다 하나(getResources 로 모두 모은다). */
  public static final String RESOURCE = "META-INF/sysmri/report.voice";

  /** 언어 중립 바탕(늘 깔린다). */
  public static final String DEFAULT_RESOURCE = "io/github/drsmin/sysmri/core/mri/default.voice";

  static final String FORMAT = "sysmri-report-voice/1";

  /** 프로필 하나. {@code when} 이 비면 바탕. */
  record Section(
      String name,
      String source,
      Set<String> when,
      String label,
      List<String> patterns,
      Map<String, String> values) {}

  private static volatile List<Section> loaded;

  private final List<String> profiles;
  private final Map<String, String> values;
  private final List<String> patterns;
  private final Map<String, String> labels;

  private MriVoice(
      List<String> profiles,
      Map<String, String> values,
      List<String> patterns,
      Map<String, String> labels) {
    this.profiles = List.copyOf(profiles);
    this.values = Collections.unmodifiableMap(values);
    this.patterns = patterns;
    this.labels = labels;
  }

  /** 바탕만(그래프 없음). */
  public static MriVoice none() {
    return of(Set.of());
  }

  /** 언어를 보는 노드 종류 — 테이블·SQL 은 SQL 파일만 있어도 생겨 언어 근거로 삼지 않는다. */
  private static final Set<NodeKind> CODE =
      Set.of(NodeKind.ENTRYPOINT, NodeKind.TYPE, NodeKind.FUNCTION);

  /** 그래프 코드 노드(진입점·클래스·함수)의 언어로 프로필을 고른다. */
  public static MriVoice of(CodeGraph g) {
    Set<String> tokens = new TreeSet<>();
    if (g != null) {
      for (CodeNode n : g.nodes().values()) {
        if (CODE.contains(n.kind()) && n.language() != null && !n.language().isEmpty()) {
          tokens.add("language:" + n.language());
        }
      }
    }
    return of(tokens);
  }

  /** 근거 표지(예: {@code language:java})로 프로필을 고른다. */
  static MriVoice of(Set<String> tokens) {
    Section base = null;
    List<Section> active = new ArrayList<>();
    Map<String, String> labels = new LinkedHashMap<>();
    for (Section s : sections()) {
      if (s.when().isEmpty()) {
        base = s;
      } else {
        if (!s.label().isEmpty()) {
          s.when().forEach(w -> labels.putIfAbsent(w, s.label()));
        }
        if (s.when().stream().anyMatch(tokens::contains)) {
          active.add(s);
        }
      }
    }
    if (base == null) {
      throw new IllegalStateException("결과서 말투 바탕이 없다: " + DEFAULT_RESOURCE);
    }
    Map<String, String> v = new LinkedHashMap<>(base.values());
    Map<String, Set<String>> said = new LinkedHashMap<>();
    for (Section s : active) {
      s.values().forEach((k, x) -> said.computeIfAbsent(k, y -> new LinkedHashSet<>()).add(x));
    }
    said.forEach(
        (k, xs) -> {
          // 섞인 시스템에서 프로필끼리 다르면 바탕 그대로. 패턴 이름은 다른 언어 패턴에 걸쳐 있어 모두 같게 말할 때만
          boolean all =
              !k.startsWith("term.pattern.")
                  || active.stream().allMatch(s -> s.values().containsKey(k));
          if (xs.size() == 1 && all) {
            v.put(k, xs.iterator().next());
          }
        });
    List<String> globs = new ArrayList<>();
    active.forEach(s -> globs.addAll(s.patterns()));
    return new MriVoice(
        active.stream().map(Section::name).toList(),
        v,
        globs.isEmpty() ? null : List.copyOf(globs),
        labels);
  }

  /** 고른 프로필 이름(파일 순). */
  public List<String> profiles() {
    return profiles;
  }

  /**
   * 용어 하나({@code term.} 뒤).
   *
   * @throws IllegalArgumentException 바탕에 없는 용어
   */
  public String term(String id) {
    String v = values.get("term." + id);
    if (v == null) {
      throw new IllegalArgumentException("모르는 결과서 용어: term." + id);
    }
    return v;
  }

  /** 단계 표시 이름(역할 코드 → 이름). 모르면 코드 그대로. */
  public String stage(String code) {
    return values.getOrDefault("term.stage." + code, code);
  }

  /** 패턴 표시 이름: 말투가 {@code term.pattern.<id>} 로 바꿨으면 그것(규칙 파일 이름은 그대로). */
  public String pattern(String id, String name) {
    return values.getOrDefault("term.pattern." + id, name);
  }

  /** 부록 용어 표({@code glossary.} 순, 빈 값은 뺀다). 행 = [용어, 뜻]. */
  public List<List<String>> glossary() {
    List<List<String>> out = new ArrayList<>();
    values.forEach(
        (k, v) -> {
          int bar = v.indexOf('|');
          if (k.startsWith("glossary.") && bar > 0) {
            out.add(List.of(v.substring(0, bar).strip(), v.substring(bar + 1).strip()));
          }
        });
    return out;
  }

  /** 패턴 표에 실을 패턴인가: 쓰인 패턴, 고른 프로필이 제 것이라 한 패턴, 아무 프로필도 패턴을 말하지 않으면 전부. */
  public boolean shows(String patternId, int transactions) {
    if (transactions > 0 || patterns == null) {
      return true;
    }
    return patterns.stream()
        .anyMatch(
            g ->
                g.endsWith("*")
                    ? patternId.startsWith(g.substring(0, g.length() - 1))
                    : g.equals(patternId));
  }

  /** 언어 id 들의 표시 이름(프로필 {@code label}, 없으면 첫 글자 대문자)을 가운뎃점으로. */
  public String languages(Set<String> ids) {
    List<String> out = new ArrayList<>();
    for (String id : new TreeSet<>(ids)) {
      String l = labels.get("language:" + id);
      out.add(l != null ? l : id.substring(0, 1).toUpperCase(Locale.ROOT) + id.substring(1));
    }
    return String.join("·", out);
  }

  /** 결과서 기준 키(장 문장·소견 등)로 겹칠 값. */
  Map<String, String> criteria() {
    Map<String, String> out = new LinkedHashMap<>();
    values.forEach(
        (k, v) -> {
          if (!k.startsWith("term.") && !k.startsWith("glossary.")) {
            out.put(k, v);
          }
        });
    return out;
  }

  // ── 파일 읽기 ──

  static List<Section> sections() {
    List<Section> s = loaded;
    if (s == null) {
      s = load();
      loaded = s;
    }
    return s;
  }

  private static List<Section> load() {
    ClassLoader cl = MriVoice.class.getClassLoader();
    List<Section> out =
        new ArrayList<>(parse(read(cl.getResource(DEFAULT_RESOURCE)), DEFAULT_RESOURCE));
    if (out.size() != 1 || !out.get(0).when().isEmpty()) {
      throw new IllegalStateException(DEFAULT_RESOURCE + ": 바탕 프로필 하나(when 없음)만 둔다");
    }
    Set<String> known = out.get(0).values().keySet();
    try {
      Enumeration<URL> urls = cl.getResources(RESOURCE);
      List<URL> list = Collections.list(urls);
      list.sort((a, b) -> a.toString().compareTo(b.toString()));
      for (URL u : list) {
        for (Section s : parse(read(u), u.toString())) {
          if (s.when().isEmpty()) {
            throw new IllegalArgumentException(u + ": [" + s.name() + "] 에 when 이 없다");
          }
          s.values().forEach((k, v) -> check(k, v, known, u + " [" + s.name() + "]"));
          out.add(s);
        }
      }
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    out.get(0).values().forEach((k, v) -> check(k, v, known, DEFAULT_RESOURCE));
    return List.copyOf(out);
  }

  private static void check(String key, String value, Set<String> known, String at) {
    if (key.startsWith("term.") || key.startsWith("glossary.")) {
      if (!known.contains(key) && !key.startsWith("term.pattern.")) {
        throw new IllegalArgumentException(at + ": 바탕에 없는 용어 키 " + key);
      }
      return;
    }
    try {
      MriCriteria.checkVoiced(key, value);
    } catch (IllegalArgumentException e) {
      throw new IllegalArgumentException(at + ": " + e.getMessage(), e);
    }
  }

  private static String read(URL u) {
    if (u == null) {
      throw new IllegalStateException("결과서 말투 자원이 없다: " + DEFAULT_RESOURCE);
    }
    try (InputStream in = u.openStream()) {
      return new String(in.readAllBytes(), StandardCharsets.UTF_8);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  /** {@code [이름]} 절마다 {@code when}·{@code label}·{@code patterns} 와 값들. */
  static List<Section> parse(String text, String source) {
    List<Section> out = new ArrayList<>();
    String[] lines = text.split("\\R", -1);
    boolean format = false;
    Draft d = null;
    for (int i = 0; i < lines.length; i++) {
      String l = lines[i].strip();
      if (l.isEmpty() || l.startsWith("#")) {
        continue;
      }
      String at = source + ":" + (i + 1);
      if (l.startsWith("[") && l.endsWith("]")) {
        if (d != null) {
          out.add(d.build());
        }
        d = new Draft(l.substring(1, l.length() - 1).strip(), source);
      } else if (d == null) {
        format = format(l, at);
      } else {
        String[] kv = keyValue(l, at);
        d.put(kv[0], kv[1], at);
      }
    }
    if (!format) {
      throw new IllegalArgumentException(source + ": `format = " + FORMAT + "` 줄이 없다");
    }
    if (d != null) {
      out.add(d.build());
    }
    return out;
  }

  private static boolean format(String l, String at) {
    String[] kv = keyValue(l, at);
    if (!kv[0].equals("format") || !kv[1].equals(FORMAT)) {
      throw new IllegalArgumentException(at + ": 첫 줄은 `format = " + FORMAT + "`");
    }
    return true;
  }

  private static String[] keyValue(String l, String at) {
    int eq = l.indexOf('=');
    if (eq <= 0) {
      throw new IllegalArgumentException(at + ": `키 = 값` 이 아니다: " + l);
    }
    return new String[] {l.substring(0, eq).strip(), l.substring(eq + 1).strip()};
  }

  private static final class Draft {
    private final String name;
    private final String source;
    private final Set<String> when = new LinkedHashSet<>();
    private String label = "";
    private final List<String> patterns = new ArrayList<>();
    private final Map<String, String> values = new LinkedHashMap<>();

    Draft(String name, String source) {
      this.name = name;
      this.source = source;
    }

    void put(String key, String value, String at) {
      switch (key) {
        case "when" -> when.addAll(split(value));
        case "label" -> label = value;
        case "patterns" -> patterns.addAll(split(value));
        default -> {
          if (values.put(key, value) != null) {
            throw new IllegalArgumentException(at + ": 같은 절에서 " + key + " 를 두 번 정했다");
          }
        }
      }
    }

    private static List<String> split(String v) {
      return java.util.Arrays.stream(v.split(","))
          .map(String::strip)
          .filter(x -> !x.isEmpty())
          .toList();
    }

    Section build() {
      return new Section(name, source, Set.copyOf(when), label, List.copyOf(patterns), values);
    }
  }
}
