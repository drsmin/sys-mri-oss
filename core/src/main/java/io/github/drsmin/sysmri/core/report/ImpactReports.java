package io.github.drsmin.sysmri.core.report;

import io.github.drsmin.sysmri.core.model.CodeEdge;
import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.EdgeKind;
import io.github.drsmin.sysmri.core.model.NodeKind;
import io.github.drsmin.sysmri.core.pattern.Classification;
import io.github.drsmin.sysmri.core.query.Change;
import io.github.drsmin.sysmri.core.query.ChangeImpact;
import io.github.drsmin.sysmri.core.query.ChangeImpactQuery;
import io.github.drsmin.sysmri.core.query.CrudMatrix;
import io.github.drsmin.sysmri.core.query.GraphQuery;
import io.github.drsmin.sysmri.core.query.ImpactResult;
import io.github.drsmin.sysmri.core.query.QueryOptions;
import io.github.drsmin.sysmri.core.text.Tr;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * 리포트 만들기(FR-101·102). 영향 계산은 core {@link ChangeImpactQuery} 그대로(AC-14 채점과 같은 답)이고, 여기서는 그 결과에
 * 패턴·MCI· 테스트 대상을 붙이기만 한다.
 *
 * <p>위험 점수(결정론, 구성 공개): 영향 화면 수 × 10(최대 30) + 데이터 변경(C·U·D) 40 + 비정형 거래 20 + 외부 연동(MCI) 10. 50 이상
 * 높음, 30 이상 중간. 쓰기가 가장 무겁다 — 잘못되면 데이터가 남는다.
 */
public final class ImpactReports {

  private final GraphQuery q;
  private final Classification patterns;

  /**
   * @param patterns 거래 패턴 분류. null 이면 패턴 칸을 비운다(비정형 가점 없음)
   */
  public ImpactReports(GraphQuery q, Classification patterns) {
    this.q = q;
    this.patterns = patterns;
  }

  /** 리포트. */
  public ImpactReport build(
      List<ChangeRequest> requests, QueryOptions o, Map<String, String> meta) {
    Set<Change> changes = new LinkedHashSet<>();
    requests.forEach(r -> changes.addAll(r.changes()));
    ChangeImpact impact = new ChangeImpactQuery(q).run(new ArrayList<>(changes), o);
    Set<String> affectedScreens = new TreeSet<>();
    impact.screens().forEach(i -> affectedScreens.add(i.id()));
    Set<String> affectedTables = new TreeSet<>();
    impact.tables().forEach(i -> affectedTables.add(i.id()));
    QueryOptions wide = o.withLimit(100_000);
    List<ImpactReport.Transaction> txs = new ArrayList<>();
    for (ChangeImpact.Item t : impact.transactions()) {
      txs.add(transaction(t, affectedScreens, affectedTables, wide));
    }
    List<ImpactReport.Screen> screens = new ArrayList<>();
    for (ChangeImpact.Item s : impact.screens()) {
      screens.add(screen(s, txs));
    }
    List<ImpactReport.TestTarget> tests = tests(impact, screens, txs, wide);
    return new ImpactReport(
        meta, requests, impact, screens, txs, tests, warnings(requests, impact, screens));
  }

  private ImpactReport.Transaction transaction(
      ChangeImpact.Item t,
      Set<String> affectedScreens,
      Set<String> affectedTables,
      QueryOptions o) {
    Set<String> screens = new TreeSet<>();
    String mci = "";
    for (CodeEdge e : q.graph().edges()) {
      if (e.kind() != EdgeKind.ROUTES_TO || !t.id().equals(code(e))) {
        continue;
      }
      if (mci.isEmpty() && e.attributes().containsKey("mci.id")) {
        mci =
            e.attributes().getOrDefault("mci.protocol", "?")
                + "/"
                + e.attributes().getOrDefault("mci.layout", "?");
      }
      CodeNode from = q.graph().nodes().get(e.from());
      if (from.kind() == NodeKind.ENTRYPOINT) {
        screens.add(from.id());
      }
      ImpactResult up = q.impactOf(from.id(), o.onlyKinds(Set.of(NodeKind.ENTRYPOINT)));
      up.hits().forEach(h -> screens.add(h.id()));
    }
    screens.retainAll(affectedScreens);
    CrudMatrix.Row row = CrudMatrix.transaction(q, t.id(), o);
    List<String> tables =
        row.cells().keySet().stream().filter(affectedTables::contains).sorted().toList();
    return new ImpactReport.Transaction(t, mci, new ArrayList<>(screens), tables);
  }

  private static String code(CodeEdge e) {
    String tx = e.attributes().get("tx.code");
    return tx != null ? tx : e.attributes().get("mci.id");
  }

  private ImpactReport.Screen screen(ChangeImpact.Item s, List<ImpactReport.Transaction> txs) {
    List<String> codes =
        txs.stream().filter(t -> t.screens().contains(s.id())).map(t -> t.item().id()).toList();
    String url = url(s.id());
    if (patterns == null) {
      return new ImpactReport.Screen(s, url, "", "", "", 0, false, codes);
    }
    var found = patterns.find(s.id());
    if (found.isEmpty()) {
      return new ImpactReport.Screen(s, url, "", "", "", 0, false, codes);
    }
    var t = found.get();
    int threshold = patterns.rules().threshold();
    boolean irregular =
        t.level() == io.github.drsmin.sysmri.core.pattern.Transaction.Level.NONE
            || t.level() == io.github.drsmin.sysmri.core.pattern.Transaction.Level.PARTIAL
            || t.rate() < threshold
            || t.exemption() != null;
    return new ImpactReport.Screen(
        s,
        url,
        t.pattern() == null ? "" : t.pattern().id(),
        t.pattern() == null ? "" : t.pattern().name(),
        t.level().name(),
        t.rate(),
        irregular,
        codes);
  }

  /** 화면이 부르는 첫 URL, 없으면 화면 경로. */
  private String url(String screen) {
    for (CodeEdge e : q.graph().edges()) {
      if (e.kind() == EdgeKind.ROUTES_TO
          && e.from().equals(screen)
          && e.attributes().containsKey("route.url")) {
        return e.attributes().get("route.url");
      }
    }
    CodeNode n = q.graph().nodes().get(screen);
    return n == null ? "" : n.attributes().getOrDefault("web.path", "");
  }

  private List<ImpactReport.TestTarget> tests(
      ChangeImpact impact,
      List<ImpactReport.Screen> screens,
      List<ImpactReport.Transaction> txs,
      QueryOptions o) {
    Map<String, ImpactReport.Screen> byId = new LinkedHashMap<>();
    screens.forEach(s -> byId.put(s.item().id(), s));
    List<ImpactReport.TestTarget> out = new ArrayList<>();
    Set<String> covered = new TreeSet<>();
    for (ImpactReport.Transaction t : txs) {
      List<ImpactReport.Screen> using = t.screens().stream().map(byId::get).toList();
      covered.addAll(t.screens());
      String target =
          t.item().evidence().hops().isEmpty() ? null : t.item().evidence().hops().get(0).to();
      out.add(target(t.item(), using, t.mci(), tableNames(t.tables()), existingTests(target, o)));
    }
    for (ImpactReport.Screen s : screens) {
      if (!covered.contains(s.item().id())) {
        out.add(target(s.item(), List.of(s), "", List.of(), existingTests(s.item().id(), o)));
      }
    }
    out.sort(
        Comparator.comparingInt(ImpactReport.TestTarget::risk)
            .reversed()
            .thenComparing(ImpactReport.TestTarget::id));
    return out;
  }

  private static ImpactReport.TestTarget target(
      ChangeImpact.Item item,
      List<ImpactReport.Screen> screens,
      String mci,
      List<String> tables,
      List<String> existing) {
    List<String> factors = new ArrayList<>();
    int risk = Math.min(30, 10 * screens.size());
    factors.add(Tr.f("영향 화면 {0}개 (+{1})", screens.size(), risk));
    if (item.crud().matches(".*[CUD].*")) {
      risk += 40;
      factors.add(Tr.f("데이터 변경 {0} (+40)", item.crud()));
    }
    List<String> irregular =
        screens.stream().filter(ImpactReport.Screen::irregular).map(s -> s.item().id()).toList();
    if (!irregular.isEmpty()) {
      risk += 20;
      factors.add(Tr.f("비정형 거래 {0}개 (+20)", irregular.size()));
    }
    if (!mci.isEmpty()) {
      risk += 10;
      factors.add(Tr.f("외부 연동 MCI {0} (+10)", mci));
    }
    if (item.candidate()) {
      factors.add(Tr.t("근거가 후보(낮음) — 원문으로 먼저 확인"));
    }
    String level = risk >= 50 ? "높음" : risk >= 30 ? "중간" : "낮음";
    List<String> scenarios = new ArrayList<>();
    for (ImpactReport.Screen s : screens) {
      scenarios.add(scenario(s, item, tables));
    }
    return new ImpactReport.TestTarget(
        item.id(),
        item.name(),
        item.crud(),
        risk,
        level,
        factors,
        scenarios,
        existing,
        item.candidate());
  }

  private static String scenario(ImpactReport.Screen s, ChangeImpact.Item tx, List<String> tables) {
    String where = s.item().name() + (s.url().isEmpty() ? "" : " (" + s.url() + ")");
    String what = actions(tx.crud());
    String check = Tr.f("{0} 확인", what.isEmpty() ? Tr.t("결과") : what);
    String on = tables.isEmpty() ? "" : ": " + String.join(", ", tables);
    if (tx.id().equals(s.item().id())) {
      return where + " → " + check + on;
    }
    return Tr.f("{0} 에서 {1} 실행", where, tx.id()) + " → " + check + on;
  }

  static String actions(String crud) {
    List<String> out = new ArrayList<>();
    for (char c : crud.toCharArray()) {
      switch (c) {
        case 'C' -> out.add(Tr.t("등록"));
        case 'R' -> out.add(Tr.t("조회"));
        case 'U' -> out.add(Tr.t("변경"));
        case 'D' -> out.add(Tr.t("삭제"));
        default -> {}
      }
    }
    return String.join("·", out);
  }

  private List<String> tableNames(List<String> ids) {
    return ids.stream().map(i -> q.graph().nodes().get(i).name()).toList();
  }

  /** 그 노드에 닿는 테스트 코드({@code src/test/} 아래 메서드). 그래프에 테스트가 없으면 빈 목록. */
  private List<String> existingTests(String node, QueryOptions o) {
    if (node == null || !q.graph().nodes().containsKey(node)) {
      return List.of();
    }
    Set<String> out = new TreeSet<>();
    for (ImpactResult.Impacted h :
        q.impactOf(node, o.onlyKinds(Set.of(NodeKind.FUNCTION))).hits()) {
      if (h.location().replace('\\', '/').contains("/src/test/")) {
        out.add(h.id());
      }
    }
    return new ArrayList<>(out);
  }

  private static List<String> warnings(
      List<ChangeRequest> requests, ChangeImpact impact, List<ImpactReport.Screen> screens) {
    List<String> out = new ArrayList<>();
    for (ChangeRequest r : requests) {
      if (!r.resolved()) {
        out.add(Tr.f("추적 불가: {0} — {1}", r.spec(), r.note()));
      }
    }
    impact.unresolved().forEach(u -> out.add(Tr.f("추적 불가: {0} — 그래프에 없다", u)));
    long candidates =
        impact.screens().stream().filter(ChangeImpact.Item::candidate).count()
            + impact.transactions().stream().filter(ChangeImpact.Item::candidate).count()
            + impact.tables().stream().filter(ChangeImpact.Item::candidate).count()
            + impact.code().stream().filter(ChangeImpact.Item::candidate).count();
    if (candidates > 0) {
      out.add(Tr.f("후보 {0}건: 근거가 약한(낮음) 경로로만 이어졌다 — 원문으로 확인한다", candidates));
    }
    long irregular = screens.stream().filter(ImpactReport.Screen::irregular).count();
    if (irregular > 0) {
      out.add(Tr.f("비정형 거래 {0}건: 표준 패턴과 다른 흐름이라 숨은 경로가 있을 수 있다", irregular));
    }
    boolean anyResolved = requests.stream().anyMatch(ChangeRequest::resolved);
    if (anyResolved && impact.screens().isEmpty()) {
      out.add(Tr.t("영향 화면이 없다: 배치·외부 호출만 있거나 그래프에서 흐름이 끊겼을 수 있다"));
    }
    return out;
  }
}
