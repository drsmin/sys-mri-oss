package io.github.drsmin.sysmri.core.mri;

import io.github.drsmin.sysmri.core.mri.MriDigest.Item;
import io.github.drsmin.sysmri.core.mri.MriReport.Metric;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 여러 회차 분석 추이(D-077): 분기마다 남긴 결과서 요지(D-075) 여러 개(와 이번 분석)를 작성일 순으로 늘어놓고 지표·분야 항목 수·모듈 난이도·회차 사이 변화
 * 수를 회차별로 편다. 값은 각 요지가 그때 규칙 판으로 이미 계산한 것이라 다시 계산하지 않는다 — 앞 회차와 규칙 판이 다른 회차는 {@link #breaks} 에 밝히고,
 * 그 사이 변화에는 규칙 탓도 섞일 수 있다고 적는다. 같은 요지들이면 같은 추이다.
 *
 * @param rounds 회차(작성일 순, 이번 분석이 있으면 마지막)
 * @param series 회차별 값(지표 카드 순 → 모듈 수·취약 기술·높음 소견). 그 회차에 없으면 null
 * @param steps 회차 사이 변화(앞 회차 → 이 회차, {@link MriDiff} 와 같은 짝짓기)
 * @param areas 분야({@link MriDiff#AREAS}) → 회차별 항목 수
 * @param modules 모듈 → 회차별 난이도 점수(그 회차에 없으면 null)
 * @param transactions 거래(화면·진입점)별 난이도 추이(D-079) — 마지막 회차 점수 높은 순, 같으면 열쇠 순
 */
public record MriTrend(
    List<Round> rounds,
    List<Series> series,
    List<Step> steps,
    Map<String, List<Long>> areas,
    Map<String, List<Long>> modules,
    List<Transaction> transactions) {

  /** 추이로 보는 최소 회차(둘이면 "지난 분석 대비"(D-074) 로 충분하다). */
  public static final int MIN_ROUNDS = 3;

  /** 결과서 장 제목. */
  public static final String TITLE = "분석 추이";

  /** 거래별 난이도가 실린 요지 분야. */
  static final String AREA_TX = "현대화 난이도";

  /** 그림 제목(웹 {@code /api/mri-figure?name=trend} 이 이 제목으로 찾는다). */
  public static final String FIGURE = "주요 지표 추이";

  private static final Pattern NUMBER = Pattern.compile("^(-?\\d+)(.*)$");
  private static final Pattern MODULE_SCORE = Pattern.compile("^난이도 (-?\\d+)점");

  /** 요지 "현대화 난이도" 항목 값 머리: {@code 28점(낮음)}. D-075 첫 판부터 있던 값이라 요지 판을 올리지 않는다. */
  private static final Pattern TX_SCORE = Pattern.compile("^(-?\\d+)점\\(([^)]*)\\)");

  public MriTrend {
    rounds = List.copyOf(rounds);
    series = List.copyOf(series);
    steps = List.copyOf(steps);
    areas = frozen(areas);
    modules = frozen(modules);
    transactions = List.copyOf(transactions);
  }

  /**
   * 거래 하나의 회차별 난이도(D-079).
   *
   * @param key 요지 항목 열쇠(화면·진입점)
   * @param name 이름(그 거래가 있던 마지막 회차의 이름)
   * @param scores 회차별 점수(그 회차에 없으면 null)
   * @param grades 회차별 등급 이름(그 회차 결과서의 등급 이름 그대로, 없으면 null)
   */
  public record Transaction(String key, String name, List<Long> scores, List<String> grades) {

    public Transaction {
      scores = Collections.unmodifiableList(new ArrayList<>(scores));
      grades = Collections.unmodifiableList(new ArrayList<>(grades));
    }

    /** 점수 값(단위 점)으로 — 표·처음 대비에 같은 글자를 쓴다. */
    public Series series() {
      return new Series(name, "점", scores);
    }

    /** 마지막 회차 점수(없으면 null). */
    public Long last() {
      return scores.get(scores.size() - 1);
    }

    /** 처음 값이 있는 회차 → 마지막 회차 점수 차(한쪽이 없으면 null). */
    public Long rise() {
      Long first = scores.stream().filter(java.util.Objects::nonNull).findFirst().orElse(null);
      Long last = last();
      return first == null || last == null ? null : last - first;
    }

    /** 등급 변화("보통→높음"), 같거나 한쪽이 없으면 "같음"·"-". */
    public String gradeChange() {
      String first = grades.stream().filter(java.util.Objects::nonNull).findFirst().orElse(null);
      String last = grades.get(grades.size() - 1);
      if (first == null || last == null) {
        return "-";
      }
      return first.equals(last) ? "같음" : first + "→" + last;
    }
  }

  /**
   * 회차 하나.
   *
   * @param label 이름(스냅샷 또는 분석 대상 · 작성일)
   * @param date 작성일(없으면 빈 값)
   * @param target 분석 대상(스냅샷이 있으면 스냅샷)
   * @param current 이번 분석인가(아니면 지난 요지 파일)
   */
  public record Round(String label, String date, String target, boolean current) {}

  /**
   * 회차별 값 하나.
   *
   * @param name 이름
   * @param unit 단위(점·%·건·개, 없으면 빈 값)
   * @param values 회차별 값(없으면 null)
   */
  public record Series(String name, String unit, List<Long> values) {

    public Series {
      values = Collections.unmodifiableList(new ArrayList<>(values));
    }

    /** 그 회차 값 글자(없으면 "-"). */
    public String text(int round) {
      Long v = values.get(round);
      return v == null ? "-" : v + unit;
    }

    /** 처음 값이 있는 회차 → 마지막 회차의 변화("+3점"·"-7%p"·"같음"). 한쪽이 없으면 "-". */
    public String delta() {
      Long first = values.stream().filter(java.util.Objects::nonNull).findFirst().orElse(null);
      Long last = values.get(values.size() - 1);
      if (first == null || last == null) {
        return "-";
      }
      return MriDiff.delta(first + unit, last + unit);
    }
  }

  /**
   * 회차 사이 변화.
   *
   * @param to 이 회차 번호(0부터, 앞 회차 = to-1)
   * @param added 추가 수
   * @param removed 삭제 수
   * @param changed 변경 수
   * @param areas 바뀐 분야(분야 순)
   * @param ruleGaps 규칙 판이 다른 항목(항목, 앞 회차 판, 이 회차 판). 같으면 빈 목록
   */
  public record Step(
      int to,
      long added,
      long removed,
      long changed,
      List<String> areas,
      List<List<String>> ruleGaps) {

    public Step {
      areas = List.copyOf(areas);
      ruleGaps = ruleGaps.stream().map(List::copyOf).toList();
    }

    /** 규칙 판 탓 변화가 섞일 수 있는 분야. */
    public List<String> ruleAreas() {
      Set<String> hit = new java.util.HashSet<>();
      ruleGaps.forEach(g -> hit.addAll(MriDigest.RULE_AREAS.getOrDefault(g.get(0), MriDiff.AREAS)));
      return MriDiff.AREAS.stream().filter(hit::contains).toList();
    }
  }

  /** 작성일 순(같으면 준 순서, 작성일이 없으면 맨 앞). */
  public static List<MriDigest> ordered(List<MriDigest> ds) {
    List<MriDigest> out = new ArrayList<>(ds);
    out.sort(Comparator.comparing(d -> d.meta().getOrDefault("작성일", "")));
    return List.copyOf(out);
  }

  /**
   * 결과서 입력에서: {@code in.trend()} 의 지난 회차들 + 이번 분석. 지난 회차가 없으면 null.
   *
   * @throws IllegalArgumentException 회차가 {@link #MIN_ROUNDS} 보다 적을 때
   */
  static MriTrend of(MriInput in, List<Metric> metrics, List<MriReport.Finding> findings) {
    if (!in.hasTrend()) {
      return null;
    }
    return of(in.trend(), MriDigest.of(in, metrics, findings));
  }

  /** 결과서 입력에서(지표·소견을 결과서와 같은 규칙으로). 지난 회차가 없으면 null. */
  public static MriTrend of(MriInput in) {
    return in.hasTrend() ? of(in, MriReports.metrics(in), MriReports.findings(in)) : null;
  }

  /**
   * @param past 지난 회차 요지(작성일 순으로 정렬한다)
   * @param current 이번 분석 요지(마지막 회차). 없으면 null — 요지만으로 추이
   * @throws IllegalArgumentException 회차가 {@link #MIN_ROUNDS} 보다 적을 때
   */
  public static MriTrend of(List<MriDigest> past, MriDigest current) {
    List<MriDigest> ds = new ArrayList<>(ordered(past));
    if (current != null) {
      ds.add(current);
    }
    if (ds.size() < MIN_ROUNDS) {
      throw new IllegalArgumentException(
          "추이는 "
              + MIN_ROUNDS
              + "회차 이상이어야 한다(지금 "
              + ds.size()
              + "회차). 지난 요지가 하나면 --prev 로 \"지난 분석 대비\"를 본다");
    }
    List<Round> rounds = new ArrayList<>();
    for (int i = 0; i < ds.size(); i++) {
      MriDigest d = ds.get(i);
      rounds.add(
          new Round(
              d.label(),
              d.meta().getOrDefault("작성일", ""),
              d.meta().containsKey("스냅샷")
                  ? "스냅샷 " + d.meta().get("스냅샷")
                  : d.meta().getOrDefault("분석 대상", "-"),
              current != null && i == ds.size() - 1));
    }
    List<Step> steps = new ArrayList<>();
    for (int i = 1; i < ds.size(); i++) {
      MriDiff diff = MriDiff.of(ds.get(i - 1), ds.get(i), true);
      long add = 0;
      long rem = 0;
      long chg = 0;
      List<String> hit = new ArrayList<>();
      for (String area : MriDiff.AREAS) {
        long a = diff.count(area, MriDiff.Kind.ADDED);
        long r = diff.count(area, MriDiff.Kind.REMOVED);
        long c = diff.count(area, MriDiff.Kind.CHANGED);
        if (a + r + c > 0) {
          hit.add(area);
        }
        add += a;
        rem += r;
        chg += c;
      }
      steps.add(new Step(i, add, rem, chg, hit, diff.ruleGaps()));
    }
    Map<String, List<Long>> areas = new LinkedHashMap<>();
    for (String area : MriDiff.AREAS) {
      areas.put(area, ds.stream().map(d -> (Long) (long) d.items().get(area).size()).toList());
    }
    return new MriTrend(rounds, series(ds), steps, areas, modules(ds), transactions(ds));
  }

  /** 회차 표 머리: 작성일이 모두 있고 서로 다르면 작성일, 아니면 "N회차". */
  public List<String> columns() {
    Set<String> dates = new TreeSet<>();
    rounds.forEach(r -> dates.add(r.date()));
    boolean byDate = dates.size() == rounds.size() && !dates.contains("");
    List<String> out = new ArrayList<>();
    for (int i = 0; i < rounds.size(); i++) {
      out.add(byDate ? rounds.get(i).date() : (i + 1) + "회차");
    }
    return out;
  }

  /** 앞 회차와 규칙 판이 다른 회차가 있나. */
  public boolean hasRuleBreaks() {
    return steps.stream().anyMatch(s -> !s.ruleGaps().isEmpty());
  }

  /** 이름으로 값 찾기(없으면 null). */
  public Series series(String name) {
    return series.stream().filter(s -> s.name().equals(name)).findFirst().orElse(null);
  }

  // ── 값 모으기 ─────────────────────────────────────────

  private static List<Series> series(List<MriDigest> ds) {
    // 지표 이름: 마지막 회차의 카드 순, 그 앞 회차에만 있는 지표는 뒤에.
    Set<String> labels = new LinkedHashSet<>();
    for (int i = ds.size() - 1; i >= 0; i--) {
      ds.get(i).metrics().forEach(m -> labels.add(m.label()));
    }
    List<Series> out = new ArrayList<>();
    for (String label : labels) {
      List<Long> vs = new ArrayList<>();
      String unit = "";
      for (MriDigest d : ds) {
        String v =
            d.metrics().stream()
                .filter(m -> m.label().equals(label))
                .map(Metric::value)
                .findFirst()
                .orElse(null);
        Matcher m = v == null ? null : NUMBER.matcher(v);
        if (m != null && m.matches()) {
          vs.add(Long.parseLong(m.group(1)));
          unit = m.group(2);
        } else {
          vs.add(null);
        }
      }
      out.add(new Series(label, unit, vs));
    }
    out.add(
        new Series(
            "모듈 수", "개", ds.stream().map(d -> (Long) (long) d.items().get("모듈").size()).toList()));
    out.add(new Series("취약 기술", "건", ds.stream().map(MriTrend::vulnerable).toList()));
    out.add(new Series("높음 소견", "건", ds.stream().map(MriTrend::severe).toList()));
    return out;
  }

  /** 기술 스택 항목 중 판정에 "취약"이 든 것(D-066 번들이 있으면 CVE 가 걸린 라이브러리). */
  private static Long vulnerable(MriDigest d) {
    long n = 0;
    for (Item i : d.items().get("기술 스택").values()) {
      int cut = i.value().lastIndexOf(" · ");
      if (cut >= 0 && i.value().substring(cut + 3).contains("취약")) {
        n++;
      }
    }
    return n;
  }

  /** 중요도 "높음" 소견 수(중요도 이름은 기준 파일로도 바꾸지 못한다, D-076). */
  private static Long severe(MriDigest d) {
    return d.items().get("주요 소견").values().stream()
        .filter(i -> i.value().startsWith(MriCriteria.LEVELS.get(0) + " · "))
        .count();
  }

  private static Map<String, List<Long>> modules(List<MriDigest> ds) {
    Set<String> names = new TreeSet<>();
    ds.forEach(d -> names.addAll(d.items().get("모듈").keySet()));
    Map<String, List<Long>> out = new TreeMap<>();
    for (String name : names) {
      List<Long> vs = new ArrayList<>();
      for (MriDigest d : ds) {
        Item i = d.items().get("모듈").get(name);
        Matcher m = i == null ? null : MODULE_SCORE.matcher(i.value());
        vs.add(m != null && m.find() ? Long.parseLong(m.group(1)) : null);
      }
      out.put(name, vs);
    }
    return out;
  }

  private static List<Transaction> transactions(List<MriDigest> ds) {
    Set<String> keys = new TreeSet<>();
    ds.forEach(d -> keys.addAll(d.items().get(AREA_TX).keySet()));
    List<Transaction> out = new ArrayList<>();
    for (String key : keys) {
      List<Long> scores = new ArrayList<>();
      List<String> grades = new ArrayList<>();
      String name = key;
      for (MriDigest d : ds) {
        Item i = d.items().get(AREA_TX).get(key);
        Matcher m = i == null ? null : TX_SCORE.matcher(i.value());
        boolean hit = m != null && m.find();
        scores.add(hit ? Long.parseLong(m.group(1)) : null);
        grades.add(hit ? m.group(2) : null);
        if (i != null) {
          name = i.name();
        }
      }
      out.add(new Transaction(key, name, scores, grades));
    }
    out.sort(
        Comparator.comparing(
                (Transaction t) -> t.last() == null ? Long.MIN_VALUE : t.last(),
                Comparator.reverseOrder())
            .thenComparing(Transaction::key));
    return out;
  }

  private static Map<String, List<Long>> frozen(Map<String, List<Long>> m) {
    Map<String, List<Long>> out = new LinkedHashMap<>();
    m.forEach((k, v) -> out.put(k, Collections.unmodifiableList(new ArrayList<>(v))));
    return Collections.unmodifiableMap(out);
  }
}
