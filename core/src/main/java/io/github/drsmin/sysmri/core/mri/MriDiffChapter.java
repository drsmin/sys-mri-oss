package io.github.drsmin.sysmri.core.mri;

import io.github.drsmin.sysmri.core.mri.MriDiff.Change;
import io.github.drsmin.sysmri.core.mri.MriDiff.Kind;
import io.github.drsmin.sysmri.core.mri.MriDiff.MetricChange;
import io.github.drsmin.sysmri.core.mri.MriReport.Block;
import io.github.drsmin.sysmri.core.mri.MriReport.Chapter;
import io.github.drsmin.sysmri.core.mri.MriReport.Finding;
import io.github.drsmin.sysmri.core.mri.MriReport.Heading;
import io.github.drsmin.sysmri.core.mri.MriReport.Text;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** 결과서 "지난 분석 대비" 장(D-074): 비교 대상 · 지표 변화 · 분야별 변화 수 · 분야마다 변화 표. */
final class MriDiffChapter {

  private MriDiffChapter() {}

  static Chapter of(MriDiff d, int limit) {
    return of(d, limit, MriCriteria.defaults());
  }

  /** 소개 문단·표 설명은 결과서 기준 {@code text.diff.*}(D-083). */
  static Chapter of(MriDiff d, int limit, MriCriteria k) {
    return of(d, limit, k, 0);
  }

  /** {@code top} > 0 이면 변화 표를 상위 top 행으로 간추리고 전체는 xlsx·md 로(D-100). */
  static Chapter of(MriDiff d, int limit, MriCriteria k, int top) {
    List<Block> b = new ArrayList<>();
    String intro = intro(d, k);
    if (!intro.isEmpty()) {
      b.add(new Text(intro));
    }
    b.add(
        MriChapters.table(
            "비교 대상", "", List.of("항목", "지난 분석", "이번 분석"), d.basis(), Integer.MAX_VALUE));
    if (!d.ruleGaps().isEmpty()) {
      b.add(new Heading("규칙 판 차이"));
      String rules = k.text("diff.rules", Map.of("areas", String.join("·", d.ruleAffectedAreas())));
      if (!rules.isEmpty()) {
        b.add(new Text(rules));
      }
      b.add(
          MriChapters.table(
              "규칙 판 차이",
              k.text("diff.rules.note"),
              List.of("항목", "지난 요지", "이번 분석", "영향 분야"),
              d.ruleGaps().stream()
                  .map(
                      g ->
                          List.of(
                              g.get(0),
                              g.get(1),
                              g.get(2),
                              String.join(
                                  "·", MriDigest.RULE_AREAS.getOrDefault(g.get(0), MriDiff.AREAS))))
                  .toList(),
              Integer.MAX_VALUE));
    }
    List<List<String>> ms = new ArrayList<>();
    for (MetricChange m : d.metrics()) {
      ms.add(List.of(m.label(), m.before(), m.after(), m.delta()));
    }
    b.add(
        MriChapters.table("주요 지표 변화", "", List.of("지표", "지난", "이번", "변화"), ms, Integer.MAX_VALUE));
    b.add(new Heading("변화 요약"));
    if (d.unchanged()) {
      String same = k.text("diff.same");
      if (!same.isEmpty()) {
        b.add(new Text(same));
      }
      return new Chapter(MriReports.DIFF_TITLE, b);
    }
    List<List<String>> sum = new ArrayList<>();
    for (String area : MriDiff.AREAS) {
      if (!d.in(area).isEmpty()) {
        sum.add(
            List.of(
                area,
                String.valueOf(d.count(area, Kind.ADDED)),
                String.valueOf(d.count(area, Kind.REMOVED)),
                String.valueOf(d.count(area, Kind.CHANGED))));
      }
    }
    b.add(
        MriChapters.table(
            "분야별 변화 수",
            k.text("diff.areas.note"),
            List.of("분야", "추가", "삭제", "변경"),
            sum,
            Integer.MAX_VALUE));
    for (String area : MriDiff.AREAS) {
      List<Change> cs = d.in(area);
      if (cs.isEmpty()) {
        continue;
      }
      b.add(new Heading(area));
      List<List<String>> rows = new ArrayList<>();
      for (Change c : cs) {
        rows.add(List.of(c.kind().label(), c.item(), dash(c.before()), dash(c.after())));
      }
      b.addAll(changes(area, rows, limit, top));
    }
    return new Chapter(MriReports.DIFF_TITLE, b);
  }

  private static List<Block> changes(String area, List<List<String>> rows, int limit, int top) {
    List<String> head = List.of("구분", "항목", "지난", "이번");
    return top > 0
        ? MriChapters.brief(area + " 변화", "", head, rows, Math.min(top, limit), -1)
        : List.of(MriChapters.table(area + " 변화", "", head, rows, limit));
  }

  private static String intro(MriDiff d, MriCriteria k) {
    Map<String, String> pair = Map.of("previous", d.previous(), "current", d.current());
    String id =
        !d.fromDigest()
            ? "diff.intro.graph"
            : d.ruleGaps().isEmpty() ? "diff.intro.digest" : "diff.intro.rules";
    return k.text(id, pair);
  }

  /**
   * 종합 소견에 넣는 한 줄: 분야별 추가·삭제·변경 수와 새 소견. 문구·중요도는 결과서 기준(D-079 {@code finding.diff.*}·{@code
   * finding.diff.same.*})이고, 꺼 두었으면 null.
   */
  static Finding finding(MriDiff d, MriCriteria k) {
    if (d.unchanged()) {
      return rekey(k.finding("diff.same", null, Map.of("previous", d.previous())));
    }
    String counts =
        MriDiff.AREAS.stream()
            .filter(a -> !a.equals("주요 소견") && !d.in(a).isEmpty())
            .map(a -> a + " " + counts(d, a))
            .collect(Collectors.joining(", "));
    List<String> fresh =
        d.in("주요 소견").stream()
            .filter(c -> c.kind() == Kind.ADDED)
            .map(c -> c.after().replaceFirst(" · .*$", "") + " " + c.item())
            .toList();
    long gone = d.count("주요 소견", Kind.REMOVED);
    String findings =
        (fresh.isEmpty() ? "" : " 새 소견 " + fresh.size() + "건(" + String.join(", ", fresh) + ").")
            + (gone == 0 ? "" : " 해소된 소견 " + gone + "건.");
    String rules =
        d.ruleGaps().isEmpty()
            ? ""
            : " 규칙 판이 다른 요지와 견준 것이라("
                + String.join("·", d.ruleGaps().stream().map(g -> g.get(0)).toList())
                + ") 규칙 탓 변화를 가리려면 지난 스냅샷 .db 로 다시 비교한다.";
    Map<String, String> vars = new HashMap<>();
    vars.put("previous", d.previous());
    vars.put("counts", counts.isEmpty() ? "소견만 바뀌었다" : counts);
    vars.put("findings", findings);
    vars.put("added", String.valueOf(fresh.size()));
    vars.put("resolved", String.valueOf(gone));
    vars.put("rules", rules);
    boolean severe = fresh.stream().anyMatch(s -> s.startsWith(MriCriteria.LEVELS.get(0)));
    return rekey(k.finding("diff", severe ? "severe" : null, vars));
  }

  /** 기준 규칙 이름(diff.same)과 상관없이 비교에서 빼는 열쇠 하나로. */
  private static Finding rekey(Finding f) {
    return f == null
        ? null
        : new Finding(f.level(), f.area(), f.finding(), f.action(), MriReports.DIFF_FINDING);
  }

  private static String counts(MriDiff d, String area) {
    List<String> p = new ArrayList<>();
    for (Kind k : Kind.values()) {
      long n = d.count(area, k);
      if (n > 0) {
        p.add(k.label() + " " + n);
      }
    }
    return String.join("·", p);
  }

  private static String dash(String s) {
    return s.isEmpty() ? "-" : s;
  }
}
