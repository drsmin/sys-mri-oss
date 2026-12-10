package io.github.drsmin.sysmri.core.difficulty;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 난이도 가중치(FR-112, D-025). 기본값은 core 자원 {@value #DEFAULT_RESOURCE}, 은행·시스템 값은 같은 형식 파일을 {@link
 * #load} 로 위에 겹친다(같은 키는 뒤가 이긴다). 형식은 줄 단위 {@code 키 = 값}, {@code #} 뒤는 주석. 모르는 키·잘못된 값은 줄 번호와 함께 예외다
 * — 오타가 조용히 기본값으로 돌아가면 점수가 왜 그런지 설명할 수 없다.
 */
public final class DifficultyWeights {

  /** 기본값 자원(core jar 안). */
  public static final String DEFAULT_RESOURCE =
      "io/github/drsmin/sysmri/core/difficulty/default.weights";

  /** 형식 이름. */
  public static final String FORMAT = "sysmri-difficulty/1";

  /** 항목 키 → 한국어 이름(구성 요소 순, 표 순서). */
  static final Map<String, String> FACTORS = factors();

  /**
   * 항목 하나의 셈법.
   *
   * @param per 하나당 점수
   * @param cap 상한
   */
  public record Rule(int per, int cap) {

    /** min(개수 × 단위, 상한). */
    public int points(int count) {
      return (int) Math.min((long) count * per, cap);
    }
  }

  private final String version;
  private final List<String> sources;
  private final Map<Component, Integer> weights;
  private final Map<String, Rule> rules;
  private final List<String> markers;
  private final Map<String, Integer> numbers;

  private DifficultyWeights(Builder b) {
    this.version = b.version;
    this.sources = List.copyOf(b.sources);
    this.weights = Collections.unmodifiableMap(new EnumMap<>(b.weights));
    this.rules = Collections.unmodifiableMap(new LinkedHashMap<>(b.rules));
    this.markers = List.copyOf(b.markers);
    this.numbers = Collections.unmodifiableMap(new LinkedHashMap<>(b.numbers));
  }

  /** 기본값(core 자원). */
  public static DifficultyWeights defaults() {
    return load(List.of());
  }

  /**
   * 기본값 위에 파일들을 순서대로 겹친다.
   *
   * @throws IllegalArgumentException 형식 오류(파일·줄 번호)
   * @throws UncheckedIOException 읽기 실패
   */
  public static DifficultyWeights load(List<Path> overlays) {
    Builder b = new Builder();
    b.parse(bundled(), DEFAULT_RESOURCE);
    for (Path p : overlays) {
      try {
        b.parse(Files.readString(p, StandardCharsets.UTF_8), p.toString());
      } catch (IOException e) {
        throw new UncheckedIOException("가중치 파일을 못 읽었다: " + p, e);
      }
    }
    b.validate();
    return new DifficultyWeights(b);
  }

  /** 문자열 하나를 기본값 위에 겹친다(테스트·MCP 인자용). */
  public static DifficultyWeights parse(String text, String source) {
    Builder b = new Builder();
    b.parse(bundled(), DEFAULT_RESOURCE);
    b.parse(text, source);
    b.validate();
    return new DifficultyWeights(b);
  }

  /** 이름 붙은 판: 마지막으로 겹친 파일의 {@code version}. */
  public String version() {
    return version;
  }

  /** 읽은 순서대로 출처(기본 자원 → 덧붙인 파일). */
  public List<String> sources() {
    return sources;
  }

  /** 구성 요소 가중치. */
  public int weight(Component c) {
    return weights.get(c);
  }

  /** 항목 셈법. */
  public Rule rule(String key) {
    Rule r = rules.get(key);
    if (r == null) {
      throw new IllegalArgumentException("모르는 항목: " + key);
    }
    return r;
  }

  /** 모듈 표지 파일 이름. */
  public List<String> moduleMarkers() {
    return markers;
  }

  /** 공유 모듈 기준(거래 수). */
  public int sharedModule() {
    return numbers.get("module.shared");
  }

  /** 빠른 성과 상한(총점). */
  public int quickWin() {
    return numbers.get("order.quick_win");
  }

  /** 빠른 성과 상한(의존성). */
  public int quickWinDependency() {
    return numbers.get("order.quick_win_dependency");
  }

  /** 항목 키의 한국어 이름. */
  public static String label(String key) {
    if (key.startsWith("weight.")) {
      return "가중치: " + componentOf(key.substring("weight.".length()) + ".x").label();
    }
    return FACTORS.getOrDefault(key, key);
  }

  /** 항목 키({@code complexity.sql}) → 구성 요소. */
  static Component componentOf(String key) {
    String head = key.substring(0, key.indexOf('.'));
    return Component.valueOf(head.toUpperCase(Locale.ROOT));
  }

  /** 결과에 함께 싣는 설정 전부(키 → 값 문자열, 파일 순서). */
  public Map<String, String> asMap() {
    Map<String, String> m = new LinkedHashMap<>();
    m.put("version", version);
    for (Component c : Component.values()) {
      m.put("weight." + c.key(), String.valueOf(weights.get(c)));
    }
    rules.forEach((k, r) -> m.put(k, r.per() + ", " + r.cap()));
    m.put("module.markers", String.join(", ", markers));
    numbers.forEach((k, v) -> m.put(k, String.valueOf(v)));
    return m;
  }

  private static String bundled() {
    ClassLoader loader = DifficultyWeights.class.getClassLoader();
    try (InputStream in = loader.getResourceAsStream(DEFAULT_RESOURCE)) {
      if (in == null) {
        throw new IllegalStateException("기본 가중치 자원이 없다: " + DEFAULT_RESOURCE);
      }
      return new String(in.readAllBytes(), StandardCharsets.UTF_8);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  private static Map<String, String> factors() {
    Map<String, String> m = new LinkedHashMap<>();
    m.put("complexity.paths", "경로 수");
    m.put("complexity.length", "가장 긴 경로(홉)");
    m.put("complexity.functions", "메서드 수");
    m.put("complexity.sql", "SQL 수");
    m.put("complexity.dynamic", "동적 SQL 조건");
    m.put("complexity.writes", "쓰는 테이블");
    m.put("complexity.flows", "흐름 갈래(흐름 수-1)");
    m.put("irregularity.mismatch", "패턴 불일치(100-일치율)");
    m.put("irregularity.missing", "필수 단계 누락·순서");
    m.put("irregularity.unroled", "역할 모를 노드");
    m.put("dependency.external", "MCI 인터페이스");
    m.put("dependency.codes", "거래코드");
    m.put("dependency.layouts", "전문 레이아웃 의존");
    m.put("dependency.shared_tables", "공유 테이블");
    m.put("dependency.shared_code", "코드를 함께 쓰는 거래");
    m.put("debt.vulnerable", "취약 버전");
    m.put("debt.eol", "지원 종료");
    m.put("debt.legacy", "구식");
    m.put("debt.direct", "거래 파일에 직접");
    return Collections.unmodifiableMap(m);
  }

  /** 줄 단위 파서 겸 누적기. */
  private static final class Builder {
    private String version = "-";
    private final List<String> sources = new ArrayList<>();
    private final Map<Component, Integer> weights = new EnumMap<>(Component.class);
    private final Map<String, Rule> rules = new LinkedHashMap<>();
    private final List<String> markers = new ArrayList<>();
    private final Map<String, Integer> numbers = new LinkedHashMap<>();

    void parse(String text, String source) {
      sources.add(source);
      String before = version;
      String[] lines = text.split("\\R", -1);
      boolean format = false;
      for (int i = 0; i < lines.length; i++) {
        String line = strip(lines[i]);
        if (line.isEmpty()) {
          continue;
        }
        int eq = line.indexOf('=');
        if (eq <= 0) {
          throw error(source, i, "`키 = 값` 이 아니다: " + line);
        }
        String key = line.substring(0, eq).trim();
        String value = line.substring(eq + 1).trim();
        try {
          format |= put(key, value);
        } catch (IllegalArgumentException e) {
          throw error(source, i, e.getMessage());
        }
      }
      if (!format) {
        throw new IllegalArgumentException(source + ": `format = " + FORMAT + "` 줄이 없다");
      }
      if (sources.size() > 1 && version.equals(before)) {
        // 판 이름 없이 덮어쓴 파일도 결과에서 보이게 한다.
        version = before + "+" + Path.of(source).getFileName();
      }
    }

    /** 키 하나. format 줄이면 true. */
    private boolean put(String key, String value) {
      if (key.equals("format")) {
        if (!value.equals(FORMAT)) {
          throw new IllegalArgumentException("모르는 형식 " + value + " (" + FORMAT + " 만 읽는다)");
        }
        return true;
      }
      if (key.equals("version")) {
        version = value;
      } else if (key.startsWith("weight.")) {
        weights.put(component(key.substring("weight.".length())), number(key, value));
      } else if (FACTORS.containsKey(key)) {
        rules.put(key, rule(key, value));
      } else if (key.equals("module.markers")) {
        markers.clear();
        Arrays.stream(value.split(","))
            .map(String::trim)
            .filter(s -> !s.isEmpty())
            .forEach(markers::add);
      } else if (List.of("module.shared", "order.quick_win", "order.quick_win_dependency")
          .contains(key)) {
        numbers.put(key, number(key, value));
      } else {
        throw new IllegalArgumentException("모르는 키: " + key);
      }
      return false;
    }

    void validate() {
      for (Component c : Component.values()) {
        if (!weights.containsKey(c)) {
          throw new IllegalArgumentException("weight." + c.key() + " 가 없다");
        }
      }
      if (weights.values().stream().mapToInt(Integer::intValue).sum() == 0) {
        throw new IllegalArgumentException("가중치 합이 0 이다");
      }
      for (String k : FACTORS.keySet()) {
        if (!rules.containsKey(k)) {
          throw new IllegalArgumentException(k + " 가 없다");
        }
      }
    }

    private static Component component(String name) {
      for (Component c : Component.values()) {
        if (c.key().equals(name)) {
          return c;
        }
      }
      throw new IllegalArgumentException("모르는 구성 요소: weight." + name);
    }

    private static Rule rule(String key, String value) {
      String[] parts = value.split(",");
      if (parts.length != 2) {
        throw new IllegalArgumentException(key + " 는 `단위, 상한` 이어야 한다: " + value);
      }
      return new Rule(number(key, parts[0].trim()), number(key, parts[1].trim()));
    }

    private static int number(String key, String value) {
      try {
        int n = Integer.parseInt(value);
        if (n < 0) {
          throw new IllegalArgumentException(key + " 는 0 이상이어야 한다: " + value);
        }
        return n;
      } catch (NumberFormatException e) {
        throw new IllegalArgumentException(key + " 는 정수여야 한다: " + value, e);
      }
    }

    private static String strip(String line) {
      int hash = line.indexOf('#');
      return (hash >= 0 ? line.substring(0, hash) : line).trim();
    }

    private static IllegalArgumentException error(String source, int line, String message) {
      return new IllegalArgumentException(source + ":" + (line + 1) + ": " + message);
    }
  }
}
