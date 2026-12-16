package io.github.drsmin.sysmri.core.mri;

import static io.github.drsmin.sysmri.core.text.Tr.f;
import static io.github.drsmin.sysmri.core.text.Tr.t;

import io.github.drsmin.sysmri.core.mri.MriReport.Block;
import io.github.drsmin.sysmri.core.mri.MriReport.Chapter;
import io.github.drsmin.sysmri.core.mri.MriReport.Heading;
import io.github.drsmin.sysmri.core.mri.MriReport.Text;
import io.github.drsmin.sysmri.core.mri.MriTrend.Round;
import io.github.drsmin.sysmri.core.mri.MriTrend.Series;
import io.github.drsmin.sysmri.core.mri.MriTrend.Step;
import io.github.drsmin.sysmri.core.text.Tr;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 결과서 "분석 추이" 장(D-077): 회차 · 작은 추이 그림(지표마다 칸 하나) · 지표 추이 · 규칙 판 변화 · 분야별 항목 수 · 회차 사이 변화 · 모듈 난이도
 * 추이. 그림은 D-073 그림 모델에 화살촉 없는 선·점·글({@link MriFigure.Mark})만 더해 그린다 — PDF 도 같은 SVG 그리개다.
 */
final class MriTrendChapter {

  private MriTrendChapter() {}

  static Chapter of(MriTrend t, int limit) {
    return of(t, limit, MriCriteria.defaults());
  }

  /** 소개 문단·표 설명은 결과서 기준 {@code text.trend.*}(D-083). */
  static Chapter of(MriTrend t, int limit, MriCriteria k) {
    return of(t, limit, k, 0);
  }

  /** {@code top} > 0 이면 거래 난이도 추이 표를 상위 top 행으로 간추리고 전체는 xlsx·md 로(D-100). */
  static Chapter of(MriTrend t, int limit, MriCriteria k, int top) {
    List<Block> b = new ArrayList<>();
    b.add(new Text(intro(t, k)));
    b.add(rounds(t, k));
    b.add(diagram(t, k));
    b.add(metrics(t, k));
    if (t.hasRuleBreaks()) {
      b.add(new Heading("규칙 판 변화"));
      String rules = k.text("trend.rules");
      if (!rules.isEmpty()) {
        b.add(new Text(rules));
      }
      b.add(ruleGaps(t, k));
    }
    b.add(new Heading("항목 변화"));
    b.add(areas(t));
    b.add(steps(t, k));
    if (!t.modules().isEmpty()) {
      b.add(modules(t, limit, k));
    }
    if (!t.transactions().isEmpty()) {
      b.addAll(transactions(t, limit, k, top));
    }
    return new Chapter(MriTrend.TITLE, b);
  }

  private static Block rounds(MriTrend t, MriCriteria k) {
    List<List<String>> rs = new ArrayList<>();
    for (int i = 0; i < t.rounds().size(); i++) {
      Round r = t.rounds().get(i);
      rs.add(
          List.of(
              (i + 1) + "회차",
              r.date().isEmpty() ? "-" : r.date(),
              r.target() + (r.current() ? " (이번 분석)" : ""),
              i == 0 ? "기준 회차" : ruleText(t.steps().get(i - 1))));
    }
    return MriChapters.table(
        "회차",
        k.text("trend.rounds.note"),
        List.of("회차", "작성일", "분석", "규칙 판"),
        rs,
        Integer.MAX_VALUE);
  }

  private static Block diagram(MriTrend t, MriCriteria k) {
    int left = t.series().size() - MriTrendFigure.panels(t).size();
    return new MriReport.Diagram(
        MriTrend.FIGURE,
        join(
            k.text("trend.figure.note"),
            left > 0 ? k.text("trend.figure.left", Map.of("left", String.valueOf(left))) : ""),
        figure(t),
        null);
  }

  private static Block metrics(MriTrend t, MriCriteria k) {
    List<List<String>> ms = new ArrayList<>();
    for (Series s : t.series()) {
      List<String> row = new ArrayList<>(List.of(s.name()));
      for (int i = 0; i < t.rounds().size(); i++) {
        row.add(s.text(i));
      }
      row.add(s.delta());
      ms.add(row);
    }
    return MriChapters.table(
        "지표 추이", k.text("trend.metrics.note"), head("지표", t, true), ms, Integer.MAX_VALUE);
  }

  private static Block ruleGaps(MriTrend t, MriCriteria k) {
    List<List<String>> gs = new ArrayList<>();
    for (Step s : t.steps()) {
      for (List<String> g : s.ruleGaps()) {
        gs.add(
            List.of(
                (s.to() + 1) + "회차",
                g.get(0),
                g.get(1),
                g.get(2),
                String.join("·", MriDigest.RULE_AREAS.getOrDefault(g.get(0), MriDiff.AREAS))));
      }
    }
    return MriChapters.table(
        "규칙 판 변화",
        k.text("trend.rules.note"),
        List.of("회차", "항목", "앞 회차 판", "이 회차 판", "영향 분야"),
        gs,
        Integer.MAX_VALUE);
  }

  private static Block areas(MriTrend t) {
    List<List<String>> as = new ArrayList<>();
    t.areas()
        .forEach(
            (area, vs) -> {
              List<String> row = new ArrayList<>(List.of(area));
              vs.forEach(v -> row.add(String.valueOf(v)));
              as.add(row);
            });
    return MriChapters.table("분야별 항목 수", "", head("분야", t, false), as, Integer.MAX_VALUE);
  }

  private static Block steps(MriTrend t, MriCriteria k) {
    List<List<String>> ss = new ArrayList<>();
    for (Step s : t.steps()) {
      ss.add(
          List.of(
              s.to() + "→" + (s.to() + 1) + "회차",
              String.valueOf(s.added()),
              String.valueOf(s.removed()),
              String.valueOf(s.changed()),
              s.areas().isEmpty() ? "없음" : String.join("·", s.areas()),
              s.ruleGaps().isEmpty() ? "같음" : "바뀜"));
    }
    return MriChapters.table(
        "회차 사이 변화",
        k.text("trend.steps.note"),
        List.of("구간", "추가", "삭제", "변경", "바뀐 분야", "규칙 판"),
        ss,
        Integer.MAX_VALUE);
  }

  private static Block modules(MriTrend t, int limit, MriCriteria k) {
    List<List<String>> mods = new ArrayList<>();
    t.modules()
        .forEach(
            (name, vs) -> {
              List<String> row = new ArrayList<>(List.of(name));
              vs.forEach(v -> row.add(v == null ? "-" : String.valueOf(v)));
              row.add(new Series(name, "점", vs).delta());
              mods.add(row);
            });
    return MriChapters.table(
        "모듈 난이도 추이",
        k.text("trend.modules.note"),
        head("모듈", t, true),
        mods,
        limit,
        t.rounds().size());
  }

  private static List<Block> transactions(MriTrend t, int limit, MriCriteria k, int top) {
    List<List<String>> rows = new ArrayList<>();
    for (MriTrend.Transaction x : t.transactions()) {
      Series s = x.series();
      List<String> row = new ArrayList<>(List.of(x.name()));
      for (int i = 0; i < t.rounds().size(); i++) {
        row.add(s.values().get(i) == null ? "-" : String.valueOf(s.values().get(i)));
      }
      row.add(s.delta());
      row.add(x.gradeChange());
      rows.add(row);
    }
    List<String> head = head("거래", t, true);
    head.add("등급");
    String note = k.text("trend.transactions.note");
    if (top > 0) {
      return MriChapters.brief(
          "거래 난이도 추이", note, head, rows, Math.min(top, limit), t.rounds().size());
    }
    return List.of(MriChapters.table("거래 난이도 추이", note, head, rows, limit, t.rounds().size()));
  }

  /**
   * 종합 소견에 넣는 한 줄(D-079): 처음 대비 바뀐 지표·난이도가 오른 거래·규칙 판이 바뀐 회차. 문구·중요도는 결과서 기준 {@code
   * finding.trend.*}, 꺼 두었으면 null.
   */
  static MriReport.Finding finding(MriTrend t, MriCriteria k) {
    List<Series> movedSeries =
        t.series().stream().filter(s -> !s.delta().equals("-") && !s.delta().equals("같음")).toList();
    List<MriTrend.Transaction> up =
        t.transactions().stream()
            .filter(x -> x.rise() != null && x.rise() > 0)
            .sorted(
                java.util.Comparator.comparing(
                        (MriTrend.Transaction x) -> x.rise(), java.util.Comparator.reverseOrder())
                    .thenComparing(MriTrend.Transaction::key))
            .toList();
    String rising =
        up.isEmpty()
            ? ""
            : Tr.both(
                () ->
                    " "
                        + f(
                            "난이도가 오른 거래 {0}건: {1}.",
                            up.size(),
                            String.join(
                                    ", ",
                                    up.stream()
                                        .limit(RISING_SHOWN)
                                        .map(x -> x.name() + " " + f("+{0}점", x.rise()))
                                        .toList())
                                + (up.size() > RISING_SHOWN
                                    ? " " + f("외 {0}건", up.size() - RISING_SHOWN)
                                    : "")));
    long breaks = t.steps().stream().filter(st -> !st.ruleGaps().isEmpty()).count();
    java.util.Map<String, String> vars = new java.util.HashMap<>();
    vars.put("rounds", String.valueOf(t.rounds().size()));
    vars.put("period", Tr.both(() -> period(t)));
    vars.put(
        "metrics",
        movedSeries.isEmpty()
            ? t("지표 변화 없음")
            : Tr.both(
                () ->
                    String.join(
                        ", ",
                        movedSeries.stream()
                            .map(s -> t(s.name()) + " " + delta(s.delta()))
                            .toList())));
    vars.put("up", String.valueOf(up.size()));
    vars.put("rising", rising);
    vars.put(
        "breaks",
        breaks == 0
            ? ""
            : Tr.both(() -> " " + f("앞 회차와 규칙 판이 다른 회차가 {0}곳이라 그 구간 변화에는 규칙 탓도 섞일 수 있다.", breaks)));
    MriReport.Finding f = k.finding("trend", worse(t) ? "worse" : null, vars);
    return f == null
        ? null
        : new MriReport.Finding(
            f.level(), f.area(), f.finding(), f.action(), MriReports.TREND_FINDING);
  }

  /** 소견에 이름을 싣는 오른 거래 수(나머지는 "외 N건", 전체는 "거래 난이도 추이" 표). */
  static final int RISING_SHOWN = 5;

  /** 처음 대비 시스템 난이도나 높음 소견이 늘었나. */
  private static boolean worse(MriTrend t) {
    for (String name : List.of("현대화 난이도", "높음 소견")) {
      Series s = t.series(name);
      if (s == null) {
        continue;
      }
      Long first = s.values().stream().filter(java.util.Objects::nonNull).findFirst().orElse(null);
      Long last = s.values().get(s.values().size() - 1);
      if (first != null && last != null && last > first) {
        return true;
      }
    }
    return false;
  }

  private static String period(MriTrend t) {
    String a = t.rounds().get(0).date();
    String b = t.rounds().get(t.rounds().size() - 1).date();
    return (a.isEmpty() ? f("{0}회차", 1) : a)
        + " ~ "
        + (b.isEmpty() ? f("{0}회차", t.rounds().size()) : b);
  }

  /** 표 머리: 첫 칸 · 회차들 · (처음 대비). */
  private static List<String> head(String first, MriTrend t, boolean delta) {
    List<String> h = new ArrayList<>(List.of(first));
    h.addAll(t.columns());
    if (delta) {
      h.add("처음 대비");
    }
    return h;
  }

  private static String intro(MriTrend t, MriCriteria k) {
    int past = (int) t.rounds().stream().filter(r -> !r.current()).count();
    boolean cur = t.rounds().get(t.rounds().size() - 1).current();
    Map<String, String> vars =
        Map.of(
            "past", String.valueOf(past),
            "rounds", String.valueOf(t.rounds().size()),
            "period",
                t.rounds().get(0).date() + " ~ " + t.rounds().get(t.rounds().size() - 1).date());
    String s = k.text(cur ? "trend.intro.current" : "trend.intro", vars);
    long breaks = t.steps().stream().filter(st -> !st.ruleGaps().isEmpty()).count();
    return join(
        s,
        breaks == 0
            ? k.text("trend.intro.same")
            : k.text("trend.intro.breaks", Map.of("breaks", String.valueOf(breaks))));
  }

  /** 처음 대비 값("+3점"·"-7%p"·"같음")의 영어(단위만). */
  static String delta(String d) {
    java.util.regex.Matcher m = java.util.regex.Pattern.compile("([+-]?\\d+)(.*)").matcher(d);
    if (!m.matches()) {
      return t(d);
    }
    return switch (m.group(2)) {
      case "점" -> f("{0}점", m.group(1));
      case "건" -> f("{0}건", m.group(1));
      case "개" -> f("{0}개", m.group(1));
      default -> d;
    };
  }

  /** 두 문장을 빈칸 하나로 잇는다. 한쪽이 비면 다른 쪽만. */
  static String join(String a, String b) {
    return a.isEmpty() ? b : b.isEmpty() ? a : a + " " + b;
  }

  private static String ruleText(Step s) {
    if (s.ruleGaps().isEmpty()) {
      return "같음";
    }
    return "바뀜: " + String.join("·", s.ruleGaps().stream().map(g -> g.get(0)).toList());
  }

  /** 작은 추이 그림(D-077). */
  static MriFigure figure(MriTrend t) {
    return MriTrendFigure.of(t);
  }
}
