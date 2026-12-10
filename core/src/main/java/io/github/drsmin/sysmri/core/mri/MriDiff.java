package io.github.drsmin.sysmri.core.mri;

import io.github.drsmin.sysmri.core.difficulty.ModuleScore;
import io.github.drsmin.sysmri.core.difficulty.TransactionScore;
import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.NodeKind;
import io.github.drsmin.sysmri.core.mri.MriDigest.Item;
import io.github.drsmin.sysmri.core.mri.MriReport.Finding;
import io.github.drsmin.sysmri.core.mri.MriReport.Metric;
import io.github.drsmin.sysmri.core.pattern.Transaction;
import io.github.drsmin.sysmri.core.query.CrudMatrix;
import io.github.drsmin.sysmri.core.stack.EolStatus;
import io.github.drsmin.sysmri.core.stack.StackItem;
import io.github.drsmin.sysmri.core.stack.TechStack;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 지난 분석 대비(D-074): 같은 시스템을 다른 시점에 분석한 두 결과를 항목 열쇠로 짝지어 추가·삭제·변경을 가른다. 두 입력은 같은 규칙·가중치·목록으로 계산된 것이라
 * 변화는 원문 변화에서만 나온다. 열쇠는 위치 줄 번호가 아니라 이름(모듈 폴더·진입점 id·거래코드·테이블 id·스택 분류와 이름·소견 규칙)이고, 출력은 분야 → 구분 →
 * 항목 이름 순이라 같은 두 입력이면 같은 결과다.
 *
 * @param previous 지난 분석 이름(표지 머리 정보에서)
 * @param current 이번 분석 이름
 * @param basis 비교 대상 표(항목, 지난, 이번)
 * @param metrics 주요 지표 변화(지표 이름 순서는 결과서와 같다)
 * @param changes 항목 변화
 * @param fromDigest 지난 쪽이 요지 파일(D-075)이라 다시 계산하지 않은 값인가(거짓 = 지난 그래프를 이번 규칙으로 다시 계산)
 * @param ruleGaps 요지의 규칙 판이 이번과 다른 항목(항목, 지난 판, 이번 판). 그래프로 비교했거나 같으면 빈 목록
 */
public record MriDiff(
    String previous,
    String current,
    List<List<String>> basis,
    List<MetricChange> metrics,
    List<Change> changes,
    boolean fromDigest,
    List<List<String>> ruleGaps) {

  /** 분야 순서(표·요약의 순서). */
  public static final List<String> AREAS =
      List.of("모듈", "화면·진입점", "거래코드", "테이블", "데이터 접근(CRUD)", "거래 패턴", "현대화 난이도", "기술 스택", "주요 소견");

  private static final Pattern NUMBER = Pattern.compile("^(-?\\d+)(.*)$");

  public MriDiff {
    basis = basis.stream().map(List::copyOf).toList();
    metrics = List.copyOf(metrics);
    changes = List.copyOf(changes);
    ruleGaps = ruleGaps.stream().map(List::copyOf).toList();
  }

  /** 규칙 판이 달라 규칙 탓의 변화가 섞일 수 있는 분야(분야 순). 규칙 판이 같으면 빈 목록. */
  public List<String> ruleAffectedAreas() {
    java.util.Set<String> hit = new java.util.HashSet<>();
    ruleGaps.forEach(g -> hit.addAll(MriDigest.RULE_AREAS.getOrDefault(g.get(0), AREAS)));
    return AREAS.stream().filter(hit::contains).toList();
  }

  /** 변화 구분. */
  public enum Kind {
    ADDED("추가"),
    REMOVED("삭제"),
    CHANGED("변경");

    private final String label;

    Kind(String label) {
      this.label = label;
    }

    public String label() {
      return label;
    }
  }

  /**
   * 항목 하나의 변화.
   *
   * @param area 분야({@link #AREAS})
   * @param kind 추가·삭제·변경
   * @param item 항목 이름
   * @param before 지난 값(추가면 빈 값)
   * @param after 이번 값(삭제면 빈 값)
   */
  public record Change(String area, Kind kind, String item, String before, String after) {}

  /** 지표 하나의 지난·이번 값과 차이(숫자로 시작하는 값만 차이를 셈, 아니면 "같음"·"바뀜"). */
  public record MetricChange(String label, String before, String after, String delta) {}

  /** 그 분야의 변화. */
  public List<Change> in(String area) {
    return changes.stream().filter(c -> c.area().equals(area)).toList();
  }

  /** 그 분야·구분의 변화 수. */
  public long count(String area, Kind kind) {
    return changes.stream().filter(c -> c.area().equals(area) && c.kind() == kind).count();
  }

  /** 변화가 하나도 없나. */
  public boolean unchanged() {
    return changes.isEmpty();
  }

  /**
   * 두 요지를 견준다(D-075). 지난 그래프가 있으면 {@code MriDigest.of(지난 입력)} 이 이번 규칙으로 다시 계산한 요지라 그래프 비교와 같은 결과다.
   *
   * @param prev 지난 분석 요지
   * @param cur 이번 분석 요지
   * @param fromDigest 지난 요지를 파일에서 읽었나(다시 계산하지 않은 값)
   */
  static MriDiff of(MriDigest prev, MriDigest cur, boolean fromDigest) {
    List<Change> out = new ArrayList<>();
    for (String area : AREAS) {
      compare(
          out,
          area,
          prev.items().get(area),
          cur.items().get(area),
          !area.equals("거래 패턴") && !area.equals("현대화 난이도"));
    }
    return new MriDiff(
        prev.label(),
        cur.label(),
        basis(prev, cur),
        metrics(prev.metrics(), cur.metrics()),
        out,
        fromDigest,
        fromDigest ? prev.ruleGaps(cur) : List.of());
  }

  /** 분야 → 열쇠 → 항목(요지의 몸통). */
  static Map<String, Map<String, Item>> items(MriInput in, List<Finding> findings) {
    Map<String, Map<String, Item>> m = new LinkedHashMap<>();
    m.put("모듈", modules(in));
    m.put("화면·진입점", entries(in));
    m.put("거래코드", codes(in));
    m.put("테이블", tables(in));
    m.put("데이터 접근(CRUD)", cells(in));
    m.put("거래 패턴", patterns(in));
    m.put("현대화 난이도", scores(in));
    m.put("기술 스택", stack(in));
    m.put("주요 소견", findings(findings));
    return m;
  }

  /**
   * @param both 추가·삭제도 싣나(거짓이면 양쪽에 다 있는 것의 변경만 — 추가·삭제는 다른 분야가 이미 싣는다)
   */
  private static void compare(
      List<Change> out, String area, Map<String, Item> a, Map<String, Item> b, boolean both) {
    List<Change> found = new ArrayList<>();
    for (var e : b.entrySet()) {
      Item was = a.get(e.getKey());
      Item now = e.getValue();
      if (was == null) {
        if (both) {
          found.add(new Change(area, Kind.ADDED, now.name(), "", now.value()));
        }
      } else if (!was.value().equals(now.value())) {
        found.add(new Change(area, Kind.CHANGED, now.name(), was.value(), now.value()));
      }
    }
    if (both) {
      for (var e : a.entrySet()) {
        if (!b.containsKey(e.getKey())) {
          found.add(new Change(area, Kind.REMOVED, e.getValue().name(), e.getValue().value(), ""));
        }
      }
    }
    found.sort(
        Comparator.comparing(Change::kind)
            .thenComparing(Change::item)
            .thenComparing(Change::before)
            .thenComparing(Change::after));
    out.addAll(found);
  }

  private static Map<String, Item> modules(MriInput in) {
    Map<String, Item> m = new TreeMap<>();
    for (ModuleScore s : in.difficulty().modules()) {
      m.put(
          s.module(),
          new Item(
              s.module(),
              "난이도 "
                  + s.score()
                  + "점("
                  + in.criteria().grade(s.score())
                  + ") · 거래 "
                  + s.transactions()
                  + "건"));
    }
    return m;
  }

  private static Map<String, Item> entries(MriInput in) {
    Map<String, Item> m = new TreeMap<>();
    for (Transaction t : in.patterns().transactions()) {
      m.put(t.entry(), new Item(t.name(), MriChapters.fileOf(t.location())));
    }
    return names(m);
  }

  private static Map<String, Item> codes(MriInput in) {
    Map<String, Item> m = new TreeMap<>();
    for (CrudMatrix.Row r : in.crud().transactions()) {
      String name =
          r.name().equals(r.id()) || r.name().isBlank() ? r.id() : r.id() + " · " + r.name();
      m.put(r.id(), new Item(name, tablesOf(r)));
    }
    return names(m);
  }

  private static String tablesOf(CrudMatrix.Row r) {
    List<String> ts = new ArrayList<>(new TreeMap<>(r.cells()).keySet());
    return ts.isEmpty()
        ? "테이블 없음"
        : String.join(", ", ts.stream().map(t -> t.replaceFirst("^table:", "")).toList());
  }

  private static Map<String, Item> tables(MriInput in) {
    Map<String, Item> m = new TreeMap<>();
    for (CodeNode n : in.graph().nodes().values()) {
      if (n.kind() == NodeKind.TABLE && !TechStack.isStackNode(n)) {
        m.put(n.id(), new Item(n.name(), writers(in, n.id())));
      }
    }
    return m;
  }

  /** 테이블 값 = 그 테이블에 닿는 거래 수(읽기·쓰기). 거래가 없으면 "거래 없음". */
  private static String writers(MriInput in, String table) {
    int read = 0;
    int write = 0;
    for (CrudMatrix.Row r : in.crud().transactions()) {
      CrudMatrix.Cell c = r.cells().get(table);
      if (c != null) {
        if (c.crud().matches(".*[CUD].*")) {
          write++;
        } else {
          read++;
        }
      }
    }
    return read + write == 0 ? "거래 없음" : "쓰는 거래 " + write + " · 읽기만 " + read;
  }

  private static Map<String, Item> cells(MriInput in) {
    Map<String, Item> m = new TreeMap<>();
    for (CrudMatrix.Row r : in.crud().transactions()) {
      r.cells()
          .forEach(
              (table, cell) ->
                  m.put(
                      r.id() + " " + table,
                      new Item(
                          r.id() + " × " + table.replaceFirst("^table:", ""),
                          cell.crud() + (cell.candidate() ? "?" : ""))));
    }
    return m;
  }

  private static Map<String, Item> patterns(MriInput in) {
    Map<String, Item> m = new TreeMap<>();
    for (Transaction t : in.patterns().transactions()) {
      String v =
          t.pattern() == null
              ? "미분류"
              : t.pattern().name()
                  + " · "
                  + MriFlowChapters.LEVEL.get(t.level())
                  + " "
                  + t.rate()
                  + "%";
      m.put(t.entry(), new Item(t.name(), v));
    }
    return names(m);
  }

  private static Map<String, Item> scores(MriInput in) {
    Map<String, Item> m = new TreeMap<>();
    for (TransactionScore t : in.difficulty().transactions()) {
      m.put(
          t.entry(),
          new Item(
              t.name(),
              t.score()
                  + "점("
                  + in.criteria().grade(t.score())
                  + ")"
                  + (t.quickWin() ? " · 빠른 성과" : "")));
    }
    return names(m);
  }

  private static Map<String, Item> stack(MriInput in) {
    Map<String, Item> m = new TreeMap<>();
    for (StackItem i : in.stack().items()) {
      String status =
          i.eol().stream()
              .map(EolStatus::status)
              .distinct()
              .sorted()
              .map(
                  s ->
                      switch (s) {
                        case "EOL" -> "지원 종료";
                        case "VULNERABLE" -> "취약";
                        case "LEGACY" -> "구식";
                        default -> s;
                      })
              .toList()
              .toString();
      String v =
          (i.versions().isEmpty() ? "버전 모름" : String.join(", ", i.versions()))
              + (i.eol().isEmpty() ? "" : " · " + status.substring(1, status.length() - 1));
      m.put(
          i.category() + "|" + i.name(),
          new Item(
              MriChapters.CATEGORY.getOrDefault(i.category(), i.category()) + " · " + i.name(), v));
    }
    return m;
  }

  private static Map<String, Item> findings(List<Finding> fs) {
    Map<String, Item> m = new TreeMap<>();
    for (Finding f : fs) {
      if (f.key().equals(MriReports.DIFF_FINDING) || f.key().equals(MriReports.TREND_FINDING)) {
        continue;
      }
      m.put(f.key(), new Item(f.area() + "(" + f.key() + ")", f.level() + " · " + f.finding()));
    }
    return m;
  }

  /** 같은 이름이 둘 이상이면 이름 뒤에 열쇠를 붙인다(화면 이름이 겹칠 때). */
  private static Map<String, Item> names(Map<String, Item> m) {
    Map<String, Integer> seen = new TreeMap<>();
    m.values().forEach(i -> seen.merge(i.name(), 1, Integer::sum));
    Map<String, Item> out = new TreeMap<>();
    m.forEach(
        (k, i) ->
            out.put(
                k, seen.get(i.name()) > 1 ? new Item(i.name() + " [" + k + "]", i.value()) : i));
    return out;
  }

  /** 표지 머리 정보에서 분석 이름: 스냅샷(없으면 분석 대상) · 작성일. */
  static String label(MriInput in) {
    return new MriDigest(in.meta(), Map.of(), 0, 0, 0, List.of(), Map.of()).label();
  }

  private static List<List<String>> basis(MriDigest prev, MriDigest cur) {
    List<List<String>> rows = new ArrayList<>();
    Map<String, String> keys = new LinkedHashMap<>();
    prev.meta().keySet().forEach(k -> keys.put(k, k));
    cur.meta().keySet().forEach(k -> keys.put(k, k));
    for (String k : keys.keySet()) {
      if (k.equals("분석 도구") || k.equals("작성 기관")) {
        continue;
      }
      rows.add(List.of(k, prev.meta().getOrDefault(k, "-"), cur.meta().getOrDefault(k, "-")));
    }
    rows.add(
        List.of(
            "그래프",
            "노드 " + prev.nodes() + " · 연결 " + prev.edges(),
            "노드 " + cur.nodes() + " · 연결 " + cur.edges()));
    rows.add(List.of("분석 파일", prev.files() + "개", cur.files() + "개"));
    return rows;
  }

  private static List<MetricChange> metrics(List<Metric> a, List<Metric> b) {
    Map<String, String> was = new LinkedHashMap<>();
    a.forEach(m -> was.put(m.label(), m.value()));
    List<MetricChange> out = new ArrayList<>();
    for (Metric m : b) {
      String before = was.getOrDefault(m.label(), "-");
      out.add(new MetricChange(m.label(), before, m.value(), delta(before, m.value())));
    }
    return out;
  }

  /** "39점"·"43%"·"5" 처럼 숫자로 시작하면 차이(+3점), 아니면 같음·바뀜. */
  static String delta(String before, String after) {
    Matcher x = NUMBER.matcher(before);
    Matcher y = NUMBER.matcher(after);
    if (x.matches() && y.matches() && x.group(2).equals(y.group(2))) {
      long d = Long.parseLong(y.group(1)) - Long.parseLong(x.group(1));
      if (d == 0) {
        return "같음";
      }
      return (d > 0 ? "+" : "") + d + (y.group(2).equals("%") ? "%p" : y.group(2));
    }
    return before.equals(after) ? "같음" : "바뀜";
  }
}
