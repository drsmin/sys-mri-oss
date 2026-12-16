package io.github.drsmin.sysmri.core.mri;

import io.github.drsmin.sysmri.core.agent.AgentPrices;
import io.github.drsmin.sysmri.core.agent.AgentRule;
import io.github.drsmin.sysmri.core.agent.AgentTuningConfig;
import io.github.drsmin.sysmri.core.mri.MriReport.Finding;
import io.github.drsmin.sysmri.core.privacy.PrivacyConfig;
import io.github.drsmin.sysmri.core.text.Tr;
import io.github.drsmin.sysmri.core.tuning.SqlRule;
import io.github.drsmin.sysmri.core.tuning.SqlTuningConfig;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 결과서 기준(D-076): 소견 문구·중요도·분야, 난이도 등급 경계·이름, 비정형 경계, 현대화 단계 이름·경계·설명. 기본값은 core 자원 {@value
 * #DEFAULT_RESOURCE} 이고 은행 파일을 {@link #load} 로 위에 겹친다(같은 키는 뒤가 이긴다). 형식은 줄 단위 {@code 키 = 값}. 모르는
 * 키·잘못된 값·모르는 자리 이름은 파일:줄 과 함께 예외다 — 오타가 조용히 기본값으로 돌아가면 결과서 문장이 왜 그런지 설명할 수 없다.
 *
 * <p>소견을 낼지(조건)와 그 안의 숫자·이름은 여전히 규칙 코드({@link MriReports})가 정한다. 이 파일은 그 결과를 어떤 말·중요도로 싣는지만 바꾼다.
 * 기본값과 다르면 {@link #edition()}(판 이름 · 해시)이 결과서 부록과 요지 파일의 규칙 판에 실린다.
 */
public final class MriCriteria {

  /** 기본값 자원(core jar 안). */
  public static final String DEFAULT_RESOURCE = "io/github/drsmin/sysmri/core/mri/default.criteria";

  /** 형식 이름. */
  public static final String FORMAT = "sysmri-mri-criteria/1";

  /** 소견 중요도(싣는 순서). */
  public static final List<String> LEVELS = List.of("높음", "중간", "참고");

  /** 소견 규칙 → 문장에 쓸 수 있는 자리 이름. */
  static final Map<String, Set<String>> VARS = vars();

  /** 지표 카드 설명(D-079) → 문장에 쓸 수 있는 자리 이름. 카드 이름은 요지·비교의 열쇠라 바꾸지 못한다. */
  static final Map<String, Set<String>> METRIC_VARS = metricVars();

  /** 장 본문 문장(소개·표 설명) 키와 자리 이름 — 지난 분석 대비·분석 추이 장(D-083). */
  static final Map<String, Set<String>> TEXT_VARS = MriTextKeys.textVars();

  private static final Set<String> PHASE_VARS = Set.of("hard", "top");
  private static final Pattern SLOT = Pattern.compile("\\{([^{}]*)}");
  private static volatile MriCriteria defaults;

  private final String version;
  private final List<String> sources;
  private final Map<String, String> values;
  private final String hash;
  private final MriGroupNames groupNames;
  private final Set<String> userKeys;
  private final MriCriteria plain;
  private final MriVoice voice;

  private MriCriteria(Builder b) {
    this.version = b.version;
    this.sources = List.copyOf(b.sources);
    this.values = Collections.unmodifiableMap(new LinkedHashMap<>(b.values));
    this.hash = hash(values, b.base);
    this.groupNames = MriGroupNames.none();
    this.userKeys = Set.copyOf(b.userKeys);
    this.plain = this;
    this.voice = null;
  }

  private MriCriteria(
      MriCriteria k, Map<String, String> values, MriGroupNames names, MriVoice voice) {
    this.version = k.version;
    this.sources = k.sources;
    this.values = values;
    this.hash = k.hash;
    this.groupNames = names;
    this.userKeys = k.userKeys;
    this.plain = k.plain;
    this.voice = voice;
  }

  /**
   * 결과서 말투(D-110)를 입힌 사본: 기준 파일로 바꾸지 않은 장 문장·소견 문구를 그 말투 값으로. 판·해시·{@link #isDefault()}·{@link
   * #changes()} 는 입히기 전 것 그대로다.
   */
  public MriCriteria voiced(MriVoice v) {
    Map<String, String> m = new LinkedHashMap<>(plain.values);
    v.criteria()
        .forEach(
            (k, x) -> {
              if (!userKeys.contains(k)) {
                m.put(k, x);
              }
            });
    return new MriCriteria(plain, Collections.unmodifiableMap(m), groupNames, v);
  }

  /** 입힌 말투. 입히지 않았으면 바탕만. */
  public MriVoice voice() {
    return voice == null ? MriVoice.none() : voice;
  }

  /** 말투를 입히기 전. */
  public MriCriteria plain() {
    return plain;
  }

  /** 말투 파일의 기준 키 한 줄 검사: 장 문장·소견 문구·지표 설명만, 기본값에 있는 키만. */
  static void checkVoiced(String key, String value) {
    if (!(key.startsWith("text.") || key.startsWith("finding.") || key.startsWith("metric."))
        || !defaults().values.containsKey(key)) {
      throw new IllegalArgumentException("말투로 바꿀 수 없는 키: " + key);
    }
    Builder.check(key, value);
  }

  /** 업무명 대응표(D-101)를 붙인 사본. 대응표는 기준 해시·판·{@link #isDefault()} 에 들어가지 않는다 — 묶음 이름만 바꾼다. */
  public MriCriteria withGroupNames(MriGroupNames names) {
    return new MriCriteria(this, values, names == null ? MriGroupNames.none() : names, voice);
  }

  /** 업무명 대응표(D-101). 없으면 빈 표. */
  public MriGroupNames groupNames() {
    return groupNames;
  }

  /** 기본값(core 자원). */
  public static MriCriteria defaults() {
    MriCriteria d = defaults;
    if (d == null) {
      d = load(List.of());
      defaults = d;
    }
    return d;
  }

  /**
   * 기본값 위에 파일들을 순서대로 겹친다.
   *
   * @throws IllegalArgumentException 형식 오류(파일:줄)
   * @throws UncheckedIOException 읽기 실패
   */
  public static MriCriteria load(List<Path> overlays) {
    Builder b = new Builder();
    b.parse(bundled(), DEFAULT_RESOURCE, true);
    for (Path p : overlays) {
      try {
        b.parse(Files.readString(p, StandardCharsets.UTF_8), p.toString(), false);
      } catch (IOException e) {
        throw new UncheckedIOException("결과서 기준 파일을 못 읽었다: " + p, e);
      }
    }
    b.validate();
    return new MriCriteria(b);
  }

  /** 문자열 하나를 기본값 위에 겹친다(테스트용). */
  public static MriCriteria parse(String text, String source) {
    Builder b = new Builder();
    b.parse(bundled(), DEFAULT_RESOURCE, true);
    b.parse(text, source, false);
    b.validate();
    return new MriCriteria(b);
  }

  /** 판 이름: 마지막으로 겹친 파일의 {@code version}(없으면 앞 판 + 파일 이름). */
  public String version() {
    return version;
  }

  /** 읽은 순서대로 출처(기본 자원 → 덧붙인 파일). */
  public List<String> sources() {
    return sources;
  }

  /** 겹친 뒤 값의 해시(SHA-256 앞 12자리, 키 순 {@code 키=값}). 판 이름이 같고 내용만 바뀐 파일도 가린다. */
  public String hash() {
    return hash;
  }

  /** 값이 기본값과 같은가(파일을 겹쳤어도 내용이 같으면 true) — 그러면 결과서·요지는 기준 파일이 없을 때와 바이트까지 같다. */
  public boolean isDefault() {
    return this == defaults() || hash.equals(defaults().hash);
  }

  /** 규칙 판에 싣는 이름: 판 이름 · 해시. */
  public String edition() {
    return version + " · " + hash;
  }

  /** 기본값과 다른 항목(키, 기본값, 적용값). 키 순. */
  public List<List<String>> changes() {
    Map<String, String> base = defaults().values;
    List<List<String>> out = new ArrayList<>();
    new TreeMap<>(plain.values)
        .forEach(
            (k, v) -> {
              if (!v.equals(base.get(k))) {
                out.add(List.of(k, base.get(k), v));
              }
            });
    return out;
  }

  // ── 등급·경계 ──

  public int gradeLow() {
    return Integer.parseInt(values.get("grade.low"));
  }

  public int gradeHigh() {
    return Integer.parseInt(values.get("grade.high"));
  }

  /** 등급 이름 세 개(낮은 쪽부터). */
  public List<String> gradeNames() {
    return list(values.get("grade.names"));
  }

  /** 등급 이름. */
  public String grade(int score) {
    List<String> n = gradeNames();
    if (score >= gradeHigh()) {
      return n.get(2);
    }
    return score >= gradeLow() ? n.get(1) : n.get(0);
  }

  /** 등급 색: high·mid·low. */
  public String tone(int score) {
    if (score >= gradeHigh()) {
      return "high";
    }
    return score >= gradeLow() ? "mid" : "low";
  }

  /** 등급 이름의 색. 등급 이름이 아니면 null. */
  String gradeTone(String name) {
    int i = gradeNames().indexOf(name);
    return i < 0 ? null : List.of("low", "mid", "high").get(i);
  }

  /** 요지 규칙 판의 "등급 경계" 값. */
  String gradeEdition() {
    List<String> n = gradeNames();
    return n.get(0) + " <" + gradeLow() + " · " + n.get(1) + " <" + gradeHigh() + " · " + n.get(2);
  }

  /** 비정형 거래 비율 경계(%): 이 값 이상이면 높음. */
  public int irregularHigh() {
    return Integer.parseInt(values.get("irregular.high"));
  }

  /** 은행 예외가 이 날수 안에 만료되면 만료 임박(D-080, 기본 30). */
  public int expiringDays() {
    return Integer.parseInt(values.get("vuln.expiring.days"));
  }

  // ── 현대화 단계 ──

  public List<String> phaseNames() {
    return list(values.get("phase.names"));
  }

  /** 3단계 경계 점수. */
  public int phaseHard() {
    String v = values.get("phase.hard");
    return v.equals("grade.high") ? gradeHigh() : Integer.parseInt(v);
  }

  public String phaseText() {
    return fill(
        values.get("phase.text"),
        Map.of("hard", String.valueOf(phaseHard()), "top", gradeNames().get(2)));
  }

  /** 종합 소견 표의 중요도 설명. */
  public String levelNote() {
    return values.get("level.note");
  }

  // ── 지표 카드(D-079) ──

  /**
   * 지표 카드 설명 한 줄.
   *
   * @param id 카드({@link #METRIC_VARS} 의 키)
   * @param vars 자리 값
   */
  public String metricNote(String id, Map<String, String> vars) {
    String v = values.get("metric." + id + ".note");
    if (v == null) {
      throw new IllegalArgumentException("모르는 지표 카드: " + id);
    }
    return fill(v, vars);
  }

  // ── 장 본문 문장(D-083) ──

  /**
   * 지난 분석 대비·분석 추이 장의 소개 문단·표 설명 한 줄. 빈 값이면 빈 문자열(문단은 빼고, 표 설명은 비운다).
   *
   * @param id {@link #TEXT_VARS} 의 키({@code text.} 뒤)
   * @param vars 자리 값
   */
  public String text(String id, Map<String, String> vars) {
    String v = values.get("text." + id);
    if (v == null) {
      throw new IllegalArgumentException("모르는 장 문장: text." + id);
    }
    return fill(v, vars);
  }

  /** 자리 없는 장 문장. */
  public String text(String id) {
    return text(id, Map.of());
  }

  // ── SQL 튜닝(D-102) ──

  /** SQL 튜닝 규칙 중요도·끄기·실측 경계({@code sql.*} 키). */
  public SqlTuningConfig sqlTuning() {
    return new SqlTuningConfig(prefixed("sql."));
  }

  /** 코드 보안 점검 규칙 중요도·끄기({@code sast.*} 키, D-119). */
  public io.github.drsmin.sysmri.core.security.SastConfig sast() {
    return new io.github.drsmin.sysmri.core.security.SastConfig(prefixed("sast."));
  }

  /** 개인정보 흐름(D-120, {@code privacy.*})·배치·스케줄(D-121, {@code batch.*} 아래) 점검 기준. */
  public PrivacyConfig privacy() {
    return new PrivacyConfig(prefixed("privacy."));
  }

  public io.github.drsmin.sysmri.core.batch.BatchConfig batch() {
    return new io.github.drsmin.sysmri.core.batch.BatchConfig(prefixed("batch."));
  }

  /** 접두로 시작하는 키(접두를 뗀 이름) → 값(인프라 기준 D-122 도 이것으로 읽는다). */
  public Map<String, String> prefixed(String prefix) {
    Map<String, String> m = new LinkedHashMap<>();
    values.forEach(
        (k, v) -> {
          if (k.startsWith(prefix)) {
            m.put(k.substring(prefix.length()), v);
          }
        });
    return m;
  }

  // ── 에이전트 튜닝(D-108) ──

  /** 에이전트 규칙 중요도·끄기·경계({@code agent.*} 키). */
  public AgentTuningConfig agentTuning() {
    return AgentTuningConfig.of(values);
  }

  // ── 소견 ──

  /**
   * 규칙 하나의 소견. 꺼 두었으면 null.
   *
   * @param key 소견 규칙({@link #VARS} 의 키)
   * @param variant 중요도 갈래(예: {@code eol}). 기본 갈래면 null
   * @param vars 자리 값
   */
  public Finding finding(String key, String variant, Map<String, String> vars) {
    String p = "finding." + key + ".";
    if (!values.containsKey(p + "text")) {
      throw new IllegalArgumentException("모르는 소견 규칙: " + key);
    }
    if (Boolean.parseBoolean(values.get(p + "off"))) {
      return null;
    }
    String level = variant == null ? values.get(p + "level") : values.get(p + "level." + variant);
    if (level == null) {
      throw new IllegalArgumentException("모르는 중요도 갈래: " + key + "." + variant);
    }
    return new Finding(
        level,
        values.get(p + "area"),
        fill(values.get(p + "text"), vars),
        fill(values.get(p + "action"), vars),
        key);
  }

  static String fill(String template, Map<String, String> vars) {
    Matcher m = SLOT.matcher(template);
    StringBuilder sb = new StringBuilder();
    while (m.find()) {
      String v = vars.get(m.group(1));
      if (v == null) {
        throw new IllegalArgumentException("자리 값이 없다: {" + m.group(1) + "}");
      }
      m.appendReplacement(sb, Matcher.quoteReplacement(v));
    }
    m.appendTail(sb);
    // 영어 판(D-148): 한국어 문장과 영어 사전 문장을 같은 값으로 채워 쌍을 남긴다
    return Tr.active() ? Tr.named(template, vars) : sb.toString();
  }

  private static List<String> list(String v) {
    return Arrays.stream(v.split(",")).map(String::trim).toList();
  }

  private static Map<String, Set<String>> vars() {
    Map<String, Set<String>> m = new LinkedHashMap<>();
    m.put("stack.flagged", Set.of("count", "names"));
    m.put("vuln", Set.of("total", "counts", "libs", "asOf", "notes"));
    m.put("vuln.excepted", Set.of("excepted"));
    m.put("vuln.expiring", Set.of("count", "days", "names", "first", "covers"));
    m.put("pattern.irregular", Set.of("total", "count", "percent", "names"));
    m.put("pattern.unclassified", Set.of("count", "names"));
    m.put("data.writers", Set.of("list"));
    m.put("difficulty.hard", Set.of("top", "high", "count", "names"));
    m.put("difficulty.quick", Set.of("count", "names"));
    m.put("confidence.low", Set.of("count"));
    m.put("diff", Set.of("previous", "counts", "findings", "added", "resolved", "rules"));
    m.put("diff.same", Set.of("previous"));
    m.put("trend", Set.of("rounds", "period", "metrics", "up", "rising", "breaks"));
    m.put("sql.tuning", Set.of("count", "sqls", "total", "high", "certainty", "rules", "measured"));
    m.put("agent.tuning", Set.of("agents", "count", "high", "certainty", "rules"));
    m.put("agent.guard", Set.of("agents", "count", "high", "rules"));
    SecurityKeys.findingVars(m); // sast·privacy·batch·infra
    m.put("front.secret", Set.of("count", "names"));
    m.put("front.fetch.loop", Set.of("count", "names"));
    m.put("front.client.large", Set.of("count", "names", "lines"));
    return Collections.unmodifiableMap(m);
  }

  private static Map<String, Set<String>> metricVars() {
    Map<String, Set<String>> m = new LinkedHashMap<>();
    for (String card : List.of("files", "entrypoints", "transactions", "tables")) {
      m.put(card, Set.of());
    }
    m.put("stack", Set.of("count", "total"));
    m.put("irregular", Set.of("percent", "high"));
    m.put("nodata", Set.of()); // 테이블 없는 시스템의 비정형 카드(D-126)
    m.put("difficulty", Set.of("score", "grade"));
    m.put("quick", Set.of("count"));
    m.put("grade", Set.of("score", "grade"));
    m.put("component", Set.of("score", "weight"));
    return Collections.unmodifiableMap(m);
  }

  /**
   * D-079 에 더한 키(지표 카드·지난 분석 대비·추이 소견)와 D-080 키(예외 만료 임박 날수·소견)·D-083 장 문장(text.). 값이 기본과 같으면 해시에
   * 넣지 않는다 — 그래야 D-076 때 만든 은행 기준 파일의 판·해시가 그대로라, 그때 요지와 견줄 때 "결과서 기준" 이 바뀌었다고 잘못 나오지 않는다.
   */
  static boolean later(String key) {
    return MriTextKeys.LATER.stream().anyMatch(key::startsWith);
  }

  private static String hash(Map<String, String> values, Map<String, String> base) {
    StringBuilder sb = new StringBuilder();
    new TreeMap<>(values)
        .forEach(
            (k, v) -> {
              if (!(later(k) && v.equals(base.get(k)))) {
                sb.append(k).append('=').append(v).append('\n');
              }
            });
    try {
      byte[] d =
          MessageDigest.getInstance("SHA-256")
              .digest(sb.toString().getBytes(StandardCharsets.UTF_8));
      return HexFormat.of().formatHex(d).substring(0, 12);
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }

  private static String bundled() {
    try (InputStream in =
        MriCriteria.class.getClassLoader().getResourceAsStream(DEFAULT_RESOURCE)) {
      if (in == null) {
        throw new IllegalStateException("기본 결과서 기준 자원이 없다: " + DEFAULT_RESOURCE);
      }
      return new String(in.readAllBytes(), StandardCharsets.UTF_8);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  /** 줄 단위 파서 겸 누적기. */
  private static final class Builder {
    private String version = "-";
    private final List<String> sources = new ArrayList<>();
    private final Map<String, String> values = new LinkedHashMap<>();

    /** 기본 자원 값(해시에서 D-079 키의 기본값을 뺄 때 쓴다). */
    private final Map<String, String> base = new LinkedHashMap<>();

    /** 기준 파일(기본 자원 밖)이 정한 키 — 말투가 덮지 않는다. */
    private final Set<String> userKeys = new java.util.HashSet<>();

    /** 키 → 마지막으로 정한 곳(파일:줄) — 겹친 뒤 검사 오류에 쓴다. */
    private final Map<String, String> where = new LinkedHashMap<>();

    void parse(String text, String source, boolean base) {
      sources.add(source);
      String before = version;
      String[] lines = text.split("\\R", -1);
      boolean format = false;
      Set<String> seen = new java.util.HashSet<>();
      for (int i = 0; i < lines.length; i++) {
        String line = strip(lines[i]);
        if (line.isEmpty()) {
          continue;
        }
        String at = source + ":" + (i + 1);
        int eq = line.indexOf('=');
        if (eq <= 0) {
          throw new IllegalArgumentException(at + ": `키 = 값` 이 아니다: " + line);
        }
        String key = line.substring(0, eq).trim();
        String value = line.substring(eq + 1).trim();
        if (!seen.add(key)) {
          throw new IllegalArgumentException(at + ": 같은 파일에서 " + key + " 를 두 번 정했다");
        }
        try {
          format |= put(key, value, at, base);
        } catch (IllegalArgumentException e) {
          throw new IllegalArgumentException(at + ": " + e.getMessage(), e);
        }
      }
      if (!format) {
        throw new IllegalArgumentException(source + ": `format = " + FORMAT + "` 줄이 없다");
      }
      if (!base && version.equals(before)) {
        // 판 이름 없이 덮어쓴 파일도 결과에서 보이게 한다.
        version = before + "+" + Path.of(source).getFileName();
      }
    }

    /** 키 하나. format 줄이면 true. */
    private boolean put(String key, String value, String at, boolean base) {
      if (key.equals("format")) {
        if (!value.equals(FORMAT)) {
          throw new IllegalArgumentException("모르는 형식 " + value + " (" + FORMAT + " 만 읽는다)");
        }
        return true;
      }
      if (key.equals("version")) {
        if (value.isEmpty()) {
          throw new IllegalArgumentException("version 이 비었다");
        }
        version = value;
        return false;
      }
      // 모델 단가(D-114)·외부 도구 대응표(D-144)는 기본값에 없는 키도 받는다
      if (!base && !values.containsKey(key) && !SecurityKeys.open(key)) {
        throw new IllegalArgumentException("모르는 키: " + key + hint(key));
      }
      check(key, value);
      values.put(key, value);
      if (base) {
        this.base.put(key, value);
      } else {
        userKeys.add(key);
      }
      where.put(key, at);
      return false;
    }

    /** 한 줄 값 검사(키 하나만 보고 알 수 있는 것). */
    static void check(String key, String value) {
      switch (key) {
        case "grade.low", "grade.high", "irregular.high" -> percent(key, value);
        case "grade.names", "phase.names" -> {
          List<String> n = list(value);
          if (n.size() != 3 || n.stream().anyMatch(String::isEmpty)) {
            throw new IllegalArgumentException(key + " 는 쉼표로 가른 이름 세 개여야 한다: " + value);
          }
          if (Set.copyOf(n).size() != 3) {
            throw new IllegalArgumentException(key + " 의 이름이 겹친다: " + value);
          }
        }
        case "phase.hard" -> {
          if (!value.equals("grade.high")) {
            percent(key, value);
          }
        }
        case "phase.text" -> slots(key, value, PHASE_VARS);
        case "level.note" -> {}
        case "vuln.expiring.days" -> days(key, value);
        default -> other(key, value);
      }
    }

    private static void other(String key, String value) {
      if (key.startsWith("sql.")) {
        SQL_KEYS.check(key, value);
      } else if (SecurityKeys.check(key, value)) {
        return; // 코드 보안(D-119)·개인정보(D-120)·배치(D-121)·인프라(D-122)
      } else if (key.startsWith("agent.price.")) {
        AgentPrices.parse(key, value, "기준 파일");
      } else if (key.startsWith("agent.")) {
        AGENT_KEYS.check(key, value);
      } else if (key.startsWith("metric.")) {
        metric(key, value);
      } else {
        findingOrText(key, value);
      }
    }

    private static void findingOrText(String key, String value) {
      if (!key.startsWith("text.")) {
        finding(key, value);
        return;
      }
      String id = key.substring("text.".length());
      if (!TEXT_VARS.containsKey(id)) {
        throw new IllegalArgumentException("모르는 장 문장 키: " + key);
      }
      slots(key, value, TEXT_VARS.get(id));
    }

    private static final RuleKeys SQL_KEYS =
        new RuleKeys(
            "sql",
            "SQL 튜닝",
            List.of("slow.ms", "scan.rows", "scan.ratio"),
            List.of(),
            SqlRule.ids());
    private static final RuleKeys AGENT_KEYS =
        new RuleKeys(
            "agent",
            "에이전트",
            java.util.stream.Stream.of(
                    AgentTuningConfig.LIMITS,
                    AgentTuningConfig.COST_NUMBERS,
                    AgentTuningConfig.EVAL_NUMBERS)
                .flatMap(List::stream)
                .toList(),
            java.util.stream.Stream.of(
                    AgentTuningConfig.WORDS,
                    AgentTuningConfig.COST_WORDS,
                    AgentTuningConfig.EVAL_WORDS)
                .flatMap(List::stream)
                .toList(),
            AgentRule.ids());

    private static void metric(String key, String value) {
      String rest = key.substring("metric.".length());
      int dot = rest.indexOf('.');
      String id = dot < 0 ? rest : rest.substring(0, dot);
      if (!METRIC_VARS.containsKey(id) || dot < 0 || !rest.substring(dot + 1).equals("note")) {
        throw new IllegalArgumentException(
            "모르는 지표 카드 키: " + key + " (metric.<카드>.note, 카드: " + METRIC_VARS.keySet() + ")");
      }
      nonEmpty(key, value);
      slots(key, value, METRIC_VARS.get(id));
    }

    private static void finding(String key, String value) {
      if (!key.startsWith("finding.")) {
        throw new IllegalArgumentException("모르는 키: " + key);
      }
      String rest = key.substring("finding.".length());
      String rule = null;
      for (String r : VARS.keySet()) {
        if (rest.startsWith(r + ".") && (rule == null || r.length() > rule.length())) {
          rule = r;
        }
      }
      if (rule == null) {
        throw new IllegalArgumentException("모르는 소견 규칙: " + key + " (있는 것: " + VARS.keySet() + ")");
      }
      field(key, rest.substring(rule.length() + 1), value, rule);
    }

    private static void field(String key, String field, String value, String rule) {
      switch (field.startsWith("level.") ? "level" : field) {
        case "level" -> {
          if (!LEVELS.contains(value)) {
            throw new IllegalArgumentException(
                key + " 는 " + String.join("·", LEVELS) + " 중 하나여야 한다: " + value);
          }
        }
        case "off" -> {
          if (!value.equals("true") && !value.equals("false")) {
            throw new IllegalArgumentException(key + " 는 true 또는 false: " + value);
          }
        }
        case "text", "action" -> {
          nonEmpty(key, value);
          slots(key, value, VARS.get(rule));
        }
        case "area" -> nonEmpty(key, value);
        default -> throw new IllegalArgumentException("모르는 키: " + key);
      }
    }

    private static void nonEmpty(String key, String value) {
      if (value.isEmpty()) {
        throw new IllegalArgumentException(key + " 가 비었다");
      }
    }

    private static void slots(String key, String value, Set<String> allowed) {
      Matcher m = SLOT.matcher(value);
      while (m.find()) {
        if (!allowed.contains(m.group(1))) {
          throw new IllegalArgumentException(
              key
                  + " 의 {"
                  + m.group(1)
                  + "} 는 모르는 자리다(쓸 수 있는 것: "
                  + String.join(", ", new java.util.TreeSet<>(allowed))
                  + ")");
        }
      }
    }

    private static int days(String key, String value) {
      try {
        int n = Integer.parseInt(value);
        if (n < 0 || n > 366) {
          throw new IllegalArgumentException(key + " 는 0~366 일이어야 한다: " + value);
        }
        return n;
      } catch (NumberFormatException e) {
        throw new IllegalArgumentException(key + " 는 정수(일)여야 한다: " + value, e);
      }
    }

    private static int percent(String key, String value) {
      try {
        int n = Integer.parseInt(value);
        if (n < 0 || n > 100) {
          throw new IllegalArgumentException(key + " 는 0~100 이어야 한다: " + value);
        }
        return n;
      } catch (NumberFormatException e) {
        throw new IllegalArgumentException(key + " 는 정수여야 한다: " + value, e);
      }
    }

    private String hint(String key) {
      if (key.startsWith("finding.")) {
        return " (소견 규칙: " + String.join(", ", VARS.keySet()) + ")";
      }
      if (key.startsWith("metric.")) {
        return " (지표 카드 metric.<카드>.note, 카드: " + String.join(", ", METRIC_VARS.keySet()) + ")";
      }
      if (key.startsWith("text.")) {
        return " (장 문장 text.<키>, 키: " + String.join(", ", TEXT_VARS.keySet()) + ")";
      }
      return "";
    }

    /** 겹친 뒤 여러 키를 함께 봐야 아는 것. */
    void validate() {
      int low = Integer.parseInt(values.get("grade.low"));
      int high = Integer.parseInt(values.get("grade.high"));
      if (low >= high) {
        String at = where.get("grade.low");
        String at2 = where.get("grade.high");
        throw new IllegalArgumentException(
            (!at.startsWith(DEFAULT_RESOURCE) && at2.startsWith(DEFAULT_RESOURCE) ? at : at2)
                + ": grade.low("
                + low
                + ") 는 grade.high("
                + high
                + ") 보다 작아야 한다 (grade.low "
                + at
                + ", grade.high "
                + at2
                + ")");
      }
    }

    private static String strip(String line) {
      String t = line.strip();
      if (t.startsWith("#")) {
        return "";
      }
      int hash = t.indexOf(" #");
      int tab = t.indexOf("\t#");
      int cut = hash < 0 ? tab : tab < 0 ? hash : Math.min(hash, tab);
      return (cut >= 0 ? t.substring(0, cut) : t).strip();
    }
  }
}
