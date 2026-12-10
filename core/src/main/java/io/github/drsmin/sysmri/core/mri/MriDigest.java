package io.github.drsmin.sysmri.core.mri;

import io.github.drsmin.sysmri.core.mri.MriReport.Finding;
import io.github.drsmin.sysmri.core.mri.MriReport.Metric;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * 결과서 요지(D-075): "지난 분석 대비"(D-074)에 필요한 이름·지표·소견만 담은 작은 텍스트. 결과서를 만들 때 옆에 저장해 두면 다음 분석에서 지난 스냅샷 .db
 * 나 원문이 없어도 {@code --prev <요지 파일>} 로 비교할 수 있다. 원문 코드·SQL 본문·접속 값은 담지 않는다 — 항목 값은 결과서 표에 이미 나오는
 * 이름·숫자·판정·소견 문장뿐이다.
 *
 * <p>형식은 줄 단위 탭 구분이고 줄 순서가 정해져 있어(분야 순 → 열쇠 순) 두 요지를 {@code diff} 로 바로 견줄 수 있다. 요지는 그것을 만든 규칙 판
 * ({@link #rules})으로 이미 계산된 값이라 다시 계산할 수 없다: 이번 규칙 판과 다르면 비교는 하되 결과서에 그 차이와 영향받는 분야를 밝힌다.
 *
 * @param meta 표지 머리 정보(시스템·분석 대상·작성일 등, 순서 유지)
 * @param rules 규칙 판(항목 → 판 이름, {@link #RULE_LABELS} 순)
 * @param nodes 그래프 노드 수
 * @param edges 그래프 연결 수
 * @param files 분석 파일 수
 * @param metrics 지표 카드(이름, 값)
 * @param items 분야({@link MriDiff#AREAS}) → 열쇠 → 항목
 */
public record MriDigest(
    Map<String, String> meta,
    Map<String, String> rules,
    long nodes,
    long edges,
    long files,
    List<Metric> metrics,
    Map<String, Map<String, Item>> items) {

  /** 첫 줄 형식 표지. */
  public static final String FORMAT = "sysmri-mri-digest/1";

  /** 결과서 계산 판: 지표·소견·항목 값을 만드는 코드 규칙이 바뀌면 올린다(같은 그래프라도 요지 값이 달라지므로 규칙 판의 하나로 본다). */
  public static final String LOGIC = "mri-1";

  /** 규칙 판 항목 순서. */
  public static final List<String> RULE_LABELS =
      List.of("결과서 계산", "패턴 규칙", "난이도 가중치", "등급 경계", "지원 종료 목록", "취약점 번들", "취약점 예외", "결과서 기준");

  /** 결과서 기준(D-076) 규칙 판 항목. 기본 기준이면 요지에 줄이 없고 "기본" 으로 읽는다. */
  public static final String CRITERIA = "결과서 기준";

  /** 규칙 판 항목 → 그 판이 다르면 값이 규칙 탓으로도 바뀔 수 있는 분야. */
  public static final Map<String, List<String>> RULE_AREAS = ruleAreas();

  /** 요지 파일 기본 이름: 결과서 {@code x.pdf} 옆 {@code x.mri-digest.txt}. */
  public static final String SUFFIX = ".mri-digest.txt";

  /**
   * 항목 하나.
   *
   * @param name 표에 보이는 이름
   * @param value 비교하는 값
   */
  public record Item(String name, String value) {}

  public MriDigest {
    meta = Collections.unmodifiableMap(new LinkedHashMap<>(meta));
    rules = Collections.unmodifiableMap(new LinkedHashMap<>(rules));
    metrics = metrics.stream().map(m -> new Metric(m.label(), m.value(), "", "")).toList();
    Map<String, Map<String, Item>> copy = new LinkedHashMap<>();
    for (String area : MriDiff.AREAS) {
      copy.put(
          area, Collections.unmodifiableMap(new TreeMap<>(items.getOrDefault(area, Map.of()))));
    }
    for (String area : items.keySet()) {
      if (!copy.containsKey(area)) {
        throw new IllegalArgumentException("모르는 분야: " + area);
      }
    }
    items = Collections.unmodifiableMap(copy);
  }

  /** 결과서 입력에서(지표·소견을 결과서와 같은 규칙으로 계산). 지난 분석은 담지 않는다 — 요지는 이번 분석 하나다. */
  public static MriDigest of(MriInput in) {
    return of(in, MriReports.metrics(in), MriReports.findings(in));
  }

  static MriDigest of(MriInput in, List<Metric> metrics, List<Finding> findings) {
    return new MriDigest(
        in.meta(),
        rules(in),
        in.graph().nodes().size(),
        in.graph().edges().size(),
        MriReports.files(in),
        metrics,
        MriDiff.items(in, findings));
  }

  /** 그 입력의 규칙 판. */
  static Map<String, String> rules(MriInput in) {
    Map<String, String> r = new LinkedHashMap<>();
    r.put("결과서 계산", LOGIC);
    r.put("패턴 규칙", in.patterns().rules().version());
    r.put("난이도 가중치", in.difficulty().weights().version());
    r.put("등급 경계", in.criteria().gradeEdition());
    List<String> eol = in.stack().eolAsOf();
    r.put("지원 종료 목록", eol.isEmpty() ? "없음" : "기준일 " + String.join(", ", eol));
    var bundle = in.stack().vulnBundle();
    r.put(
        "취약점 번들",
        bundle.isEmpty()
            ? "없음"
            : "기준일 " + bundle.asOf() + " · 공지 " + bundle.advisories().size() + "건");
    int ex = in.stack().exceptions().entries().size();
    r.put("취약점 예외", ex == 0 ? "없음" : ex + "건");
    if (!in.criteria().isDefault()) {
      // 기본 기준이면 줄을 두지 않는다 — 기존 요지와 바이트까지 같게(없는 줄 = 기본, {@link #ruleGaps}).
      r.put(CRITERIA, in.criteria().edition());
    }
    return r;
  }

  /** 작성일을 바꾼 사본({@code --prev-date}, 추이 회차 순서). */
  public MriDigest withDate(String date) {
    Map<String, String> m = new LinkedHashMap<>(meta);
    m.put("작성일", date);
    return new MriDigest(m, rules, nodes, edges, files, metrics, items);
  }

  /** 표지 이름: 스냅샷(없으면 분석 대상) · 작성일. */
  public String label() {
    String what =
        meta.containsKey("스냅샷") ? "스냅샷 " + meta.get("스냅샷") : meta.getOrDefault("분석 대상", "-");
    String date = meta.get("작성일");
    return date == null ? what : what + " · " + date;
  }

  /** 이번 규칙 판과 다른 항목(항목, 요지의 판, 이번 판). 같으면 빈 목록. */
  public List<List<String>> ruleGaps(MriDigest current) {
    List<List<String>> out = new ArrayList<>();
    for (String k : RULE_LABELS) {
      String none = k.equals(CRITERIA) ? "기본" : "-";
      String a = rules.getOrDefault(k, none);
      String b = current.rules().getOrDefault(k, none);
      if (!a.equals(b)) {
        out.add(List.of(k, a, b));
      }
    }
    return out;
  }

  // ── 쓰기·읽기 ─────────────────────────────────────────

  /** 요지 텍스트(UTF-8, 줄 끝 \n). 같은 요지면 같은 글자다. */
  public String write() {
    StringBuilder b = new StringBuilder();
    b.append("# ")
        .append(FORMAT)
        .append(" — SYS-MRI 결과서 요지(D-075). 다음 분석에서 --prev 로 주면 \"지난 분석 대비\"를 만든다.\n");
    b.append("# 이름·지표·소견만 담는다(원문 코드·SQL 본문·접속 값 없음). 줄: 종류<TAB>칸… · 탭·줄바꿈·\\ 는 \\t \\n \\\\ 로.\n");
    line(b, "format", FORMAT);
    meta.forEach((k, v) -> line(b, "meta", k, v));
    rules.forEach((k, v) -> line(b, "rule", k, v));
    line(b, "graph", "노드", String.valueOf(nodes));
    line(b, "graph", "연결", String.valueOf(edges));
    line(b, "graph", "분석 파일", String.valueOf(files));
    metrics.forEach(m -> line(b, "metric", m.label(), m.value()));
    items.forEach((area, m) -> m.forEach((k, i) -> line(b, "item", area, k, i.name(), i.value())));
    return b.toString();
  }

  /** 파일로. */
  public void writeTo(Path file) throws IOException {
    Files.writeString(file, write(), StandardCharsets.UTF_8);
  }

  /** 이 글이 요지 파일인가(첫 줄 표지). */
  public static boolean looksLike(String head) {
    return head.startsWith("# " + FORMAT) || head.startsWith("format\t" + FORMAT);
  }

  /** 파일이 요지 파일인가(앞부분만 읽는다). */
  public static boolean isDigest(Path file) {
    if (!Files.isRegularFile(file)) {
      return false;
    }
    try (var in = Files.newInputStream(file)) {
      byte[] head = in.readNBytes(64);
      return looksLike(new String(head, StandardCharsets.UTF_8));
    } catch (IOException e) {
      return false;
    }
  }

  /** 파일에서. */
  public static MriDigest load(Path file) throws IOException {
    return parse(Files.readString(file, StandardCharsets.UTF_8), file.toString());
  }

  /**
   * @param source 오류 문구용 출처
   * @throws IllegalArgumentException 형식이 다르거나 줄이 깨졌을 때(줄 번호를 밝힌다)
   */
  public static MriDigest parse(String text, String source) {
    Reader r = new Reader();
    String[] lines = text.split("\n", -1);
    for (int i = 0; i < lines.length; i++) {
      String raw =
          lines[i].endsWith("\r") ? lines[i].substring(0, lines[i].length() - 1) : lines[i];
      if (!raw.isBlank() && !raw.startsWith("#")) {
        r.line(fields(raw), source + ":" + (i + 1));
      }
    }
    if (r.format == null) {
      throw new IllegalArgumentException(source + ": 요지 파일이 아니다(format\t" + FORMAT + " 줄이 없다)");
    }
    return new MriDigest(
        r.meta,
        r.rules,
        r.graph.getOrDefault("노드", 0L),
        r.graph.getOrDefault("연결", 0L),
        r.graph.getOrDefault("분석 파일", 0L),
        r.metrics,
        r.items);
  }

  /** 읽는 중인 요지. */
  private static final class Reader {
    private final Map<String, String> meta = new LinkedHashMap<>();
    private final Map<String, String> rules = new LinkedHashMap<>();
    private final Map<String, Long> graph = new LinkedHashMap<>();
    private final List<Metric> metrics = new ArrayList<>();
    private final Map<String, Map<String, Item>> items = new LinkedHashMap<>();
    private String format;

    void line(List<String> f, String where) {
      switch (f.get(0)) {
        case "format" -> format(f, where);
        case "meta" -> pair(f, where, meta);
        case "rule" -> pair(f, where, rules);
        case "graph" -> graph(f, where);
        case "metric" -> {
          need(f, 3, where);
          metrics.add(new Metric(f.get(1), f.get(2), "", ""));
        }
        case "item" -> item(f, where);
        default -> throw new IllegalArgumentException(where + ": 모르는 줄 종류 " + f.get(0));
      }
    }

    private void format(List<String> f, String where) {
      need(f, 2, where);
      format = f.get(1);
      if (!format.equals(FORMAT)) {
        throw new IllegalArgumentException(
            where + ": 요지 형식 " + format + " 은 읽지 못한다(이 판은 " + FORMAT + ")");
      }
    }

    private static void pair(List<String> f, String where, Map<String, String> into) {
      need(f, 3, where);
      into.put(f.get(1), f.get(2));
    }

    private void graph(List<String> f, String where) {
      need(f, 3, where);
      try {
        graph.put(f.get(1), Long.parseLong(f.get(2)));
      } catch (NumberFormatException e) {
        throw new IllegalArgumentException(where + ": 숫자가 아니다: " + f.get(2), e);
      }
    }

    private void item(List<String> f, String where) {
      need(f, 5, where);
      if (!MriDiff.AREAS.contains(f.get(1))) {
        throw new IllegalArgumentException(where + ": 모르는 분야 " + f.get(1));
      }
      items
          .computeIfAbsent(f.get(1), k -> new TreeMap<>())
          .put(f.get(2), new Item(f.get(3), f.get(4)));
    }
  }

  private static void need(List<String> f, int n, String where) {
    if (f.size() != n) {
      throw new IllegalArgumentException(
          where + ": " + f.get(0) + " 줄은 칸이 " + n + "개여야 한다(지금 " + f.size() + "개)");
    }
  }

  private static void line(StringBuilder b, String... cells) {
    for (int i = 0; i < cells.length; i++) {
      if (i > 0) {
        b.append('\t');
      }
      b.append(escape(cells[i]));
    }
    b.append('\n');
  }

  static String escape(String s) {
    return s.replace("\\", "\\\\").replace("\t", "\\t").replace("\n", "\\n").replace("\r", "\\r");
  }

  private static List<String> fields(String line) {
    List<String> out = new ArrayList<>();
    StringBuilder cur = new StringBuilder();
    for (int i = 0; i < line.length(); i++) {
      char c = line.charAt(i);
      if (c == '\t') {
        out.add(cur.toString());
        cur.setLength(0);
      } else if (c == '\\' && i + 1 < line.length()) {
        char n = line.charAt(++i);
        cur.append(
            switch (n) {
              case 't' -> '\t';
              case 'n' -> '\n';
              case 'r' -> '\r';
              default -> n;
            });
      } else {
        cur.append(c);
      }
    }
    out.add(cur.toString());
    return out;
  }

  private static Map<String, List<String>> ruleAreas() {
    Map<String, List<String>> m = new LinkedHashMap<>();
    m.put("결과서 계산", MriDiff.AREAS);
    m.put("패턴 규칙", List.of("모듈", "거래 패턴", "현대화 난이도", "주요 소견"));
    m.put("난이도 가중치", List.of("모듈", "현대화 난이도", "주요 소견"));
    m.put("등급 경계", List.of("모듈", "현대화 난이도", "주요 소견"));
    m.put("지원 종료 목록", List.of("모듈", "현대화 난이도", "기술 스택", "주요 소견"));
    m.put("취약점 번들", List.of("모듈", "현대화 난이도", "기술 스택", "주요 소견"));
    m.put("취약점 예외", List.of("기술 스택", "주요 소견"));
    m.put(CRITERIA, List.of("모듈", "현대화 난이도", "주요 소견"));
    return Collections.unmodifiableMap(m);
  }
}
