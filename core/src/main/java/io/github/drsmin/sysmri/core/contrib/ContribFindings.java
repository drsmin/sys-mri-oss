package io.github.drsmin.sysmri.core.contrib;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** 담당자·지식 분포 소견 내기(D-127). 시스템 전체가 한 사람 몫이거나 아무도 활동하지 않으면 묶음마다 같은 소견을 늘어놓지 않고 시스템 한 줄로 낸다. */
final class ContribFindings {

  private final ContribConfig cfg;
  private final Contrib.Summary s;
  private final List<Contrib.Person> people;
  private final List<Contrib.Unit> units;
  private final List<Contrib.FileStat> files;
  private final List<ContribFinding> out = new ArrayList<>();

  /**
   * @param units 업무 묶음·모듈
   * @param files 최근 바뀐 원문 파일
   */
  ContribFindings(
      ContribConfig cfg,
      Contrib.Summary s,
      List<Contrib.Person> people,
      List<Contrib.Unit> units,
      List<Contrib.FileStat> files) {
    this.cfg = cfg;
    this.s = s;
    this.people = people;
    this.units = units;
    this.files = files;
  }

  List<ContribFinding> all() {
    boolean systemOne = system();
    boolean nobody = nobody();
    for (Contrib.Unit u : units) {
      if (u.known() >= cfg.unitLines()) {
        unit(u, systemOne, nobody);
      }
    }
    hotspots();
    scattered();
    history();
    out.sort(
        Comparator.comparingInt((ContribFinding f) -> Contrib.rank(f.level()))
            .thenComparing(f -> f.rule().ordinal())
            .thenComparing(ContribFinding::target));
    return out;
  }

  /** 활동 중인 사람이 아무도 없으면 묶음마다 내지 않고 시스템 한 줄. */
  private boolean nobody() {
    boolean none = s.knownLines() >= cfg.unitLines() && s.active() == 0;
    if (none) {
      add(
          ContribRule.KNOWLEDGE_GONE,
          "all",
          "시스템 전체",
          "최근 "
              + cfg.activeDays()
              + "일(기준 커밋 "
              + s.to()
              + ") 안에 커밋한 사람이 없다 · 지금 줄 "
              + s.knownLines(),
          "묶음별로 나누지 않고 한 줄로 낸다");
    }
    return none;
  }

  private void unit(Contrib.Unit u, boolean systemOne, boolean nobody) {
    Contrib.Share top = u.top();
    String writes = u.writes() ? "테이블을 쓰는 거래가 있다" : "";
    if (!systemOne && top != null && top.share() >= cfg.singleShare()) {
      add(
          ContribRule.KNOWLEDGE_SINGLE,
          u.writes() ? "write" : "",
          u.kind() + " " + u.name(),
          "주 담당 " + ContribMaps.share(top) + " · 지금 줄 " + u.lines() + " · 사람 " + u.people(),
          writes);
    }
    if (!nobody && u.activeShare() < cfg.goneShare()) {
      add(
          ContribRule.KNOWLEDGE_GONE,
          u.activeShare() == 0 ? "all" : "",
          u.kind() + " " + u.name(),
          "활동 중인 사람이 쓴 줄 "
              + pct(u.activeShare())
              + " · 지금 줄 "
              + u.lines()
              + (top == null ? "" : " · 주 담당 " + ContribMaps.share(top))
              + " · 묶음 마지막 변경 "
              + u.last(),
          writes);
    }
  }

  /** 시스템 버스 팩터. 1 이면 true(묶음별 "한 사람만" 소견은 내지 않는다). */
  private boolean system() {
    if (s.knownLines() < cfg.unitLines() || s.busFactor() == 0 || s.busFactor() > cfg.busMin()) {
      return false;
    }
    List<Contrib.Person> top = people.stream().limit(s.busFactor()).toList();
    StringBuilder ev = new StringBuilder("버스 팩터 " + s.busFactor() + " · ");
    for (int i = 0; i < top.size(); i++) {
      ev.append(i == 0 ? "" : ", ")
          .append(top.get(i).name())
          .append(' ')
          .append(pct(top.get(i).share()));
    }
    ev.append(" · 사람 ").append(s.people()).append("(활동 중 ").append(s.active()).append(")");
    add(
        ContribRule.KNOWLEDGE_SYSTEM,
        s.busFactor() == 1 ? "one" : "",
        "시스템 전체",
        ev.toString(),
        s.people() == 1 ? "한 사람이 만든 시스템" : "");
    return s.busFactor() == 1;
  }

  private void hotspots() {
    if (files.isEmpty()) {
      return;
    }
    List<Integer> cs =
        files.stream().map(Contrib.FileStat::commits).sorted(Comparator.reverseOrder()).toList();
    int idx = Math.max(0, (int) Math.ceil(cs.size() * cfg.churnTop()) - 1);
    int line = Math.max(cfg.churnMin(), cs.get(Math.min(idx, cs.size() - 1)));
    for (Contrib.FileStat f : files) {
      if (f.commits() >= line && f.complexity() >= cfg.complexity()) {
        add(
            ContribRule.CHURN_HOTSPOT,
            "",
            f.path(),
            "최근 "
                + cfg.churnDays()
                + "일 커밋 "
                + f.commits()
                + "번 · 사람 "
                + f.authors()
                + " · 최대 순환 복잡도 "
                + f.complexity(),
            f.owner() == null ? "" : "주 담당 " + f.owner().name() + " " + pct(f.owner().share()));
      }
    }
  }

  private void scattered() {
    for (Contrib.FileStat f : files) {
      if (f.authors() >= cfg.scatterAuthors()
          && f.owner() != null
          && f.owner().share() < cfg.scatterShare()
          && f.lines() >= 50) {
        add(
            ContribRule.CHURN_SCATTERED,
            "",
            f.path(),
            "최근 "
                + cfg.churnDays()
                + "일 사람 "
                + f.authors()
                + " · 가장 많이 쓴 "
                + f.owner().name()
                + " "
                + pct(f.owner().share()),
            "");
      }
    }
  }

  private void history() {
    double unknown = s.lines() == 0 ? 0 : (double) s.unknownLines() / s.lines();
    if (s.shallow()) {
      add(
          ContribRule.HISTORY_SHORT,
          "shallow",
          "형상 이력",
          "얕은 복제 · 커밋 " + s.commits() + "개만 보인다",
          "");
    } else if (s.lines() > 0 && unknown >= cfg.shortShare()) {
      add(
          ContribRule.HISTORY_SHORT,
          "",
          "형상 이력",
          "지금 줄 " + s.lines() + " 중 대량 변경·공용 계정 줄 " + s.unknownLines() + "(" + pct(unknown) + ")",
          "뺀 커밋 " + s.bulk() + "개");
    }
  }

  private void add(ContribRule r, String variant, String target, String evidence, String note) {
    if (cfg.off(r)) {
      return;
    }
    out.add(
        new ContribFinding(
            r, variant, cfg.level(r, variant), r.certainty(), target, evidence, note));
  }

  static String pct(double v) {
    return Math.round(v * 100) + "%";
  }
}
