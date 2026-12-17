package io.github.drsmin.sysmri.core.guide;

import io.github.drsmin.sysmri.core.difficulty.ModuleScore;
import io.github.drsmin.sysmri.core.difficulty.TransactionScore;
import io.github.drsmin.sysmri.core.fix.FixArea;
import io.github.drsmin.sysmri.core.fix.FixPlan;
import io.github.drsmin.sysmri.core.fix.FixTask;
import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.NodeKind;
import io.github.drsmin.sysmri.core.mri.MriGroupView;
import io.github.drsmin.sysmri.core.mri.MriInput;
import io.github.drsmin.sysmri.core.pattern.Flow;
import io.github.drsmin.sysmri.core.pattern.Step;
import io.github.drsmin.sysmri.core.pattern.Transaction;
import io.github.drsmin.sysmri.core.query.CrudMatrix;
import io.github.drsmin.sysmri.core.query.TraceResult;
import io.github.drsmin.sysmri.core.stack.StackItem;
import io.github.drsmin.sysmri.core.stack.TechStack;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * 코드 에이전트 지침 파일(D-152)의 재료: 결과서와 같은 분석 입력({@link MriInput})과 작업 지시서({@link FixPlan})에서 구조·거래 흐름·위험
 * 구역·빌드/시험 명령·건드리지 않을 곳을 뽑는다. 문장은 없다 — 문장은 {@link GuideMarkdown} 이 쓴다(영어 판도 그쪽에서).
 *
 * @param meta 시스템·스냅샷·작성일·도구 판·원문 인자
 * @param stack 분류 → 항목 이름·판(언어·프레임워크·영속성·DBMS·WAS 만)
 * @param size 거래·화면·테이블·SQL·모듈 수
 * @param build 빌드·시험 명령
 * @param modules 모듈(지나는 거래 많은 순)
 * @param groups 업무 묶음(거래 많은 순)
 * @param flows 묶음마다 대표 거래 흐름 하나
 * @param hotspots 소견이 몰린 파일
 * @param hard 어려운 거래(난이도 높은 순)
 * @param tables 여러 거래가 쓰는(생성·변경·삭제) 테이블
 * @param noTouch 건드리지 않을(또는 사람 확인 뒤에만 바꿀) 곳
 * @param open 고칠 소견 수(분야별)
 * @param high 고칠 소견 중 높음
 */
public record AgentGuide(
    Map<String, String> meta,
    Map<String, List<String>> stack,
    Map<String, Integer> size,
    GuideBuild build,
    List<Module> modules,
    List<Group> groups,
    List<FlowLine> flows,
    List<Hotspot> hotspots,
    List<Hard> hard,
    List<TableUse> tables,
    List<NoTouch> noTouch,
    Map<String, Long> open,
    long high) {

  /** 형식 이름(JSON 답). */
  public static final String FORMAT = "sysmri-agent-guide/1";

  /** 모듈: 지나는 거래 수·공유 모듈(바꾸면 영향 큼)·난이도 평균. */
  public record Module(String name, int transactions, boolean shared, int score) {}

  /** 업무 묶음: 이름·대표 폴더·거래 수·대표 패턴·쓰는 테이블 수. */
  public record Group(String name, String folder, int transactions, String pattern, int writes) {}

  /** 대표 흐름: 묶음·진입점·위치·단계(역할 이름 = 노드 이름)·끝 테이블(CRUD). */
  public record FlowLine(
      String group, String entry, String location, List<String> steps, List<String> tables) {}

  /** 소견이 몰린 파일: 높음 수·전체 수·분야. */
  public record Hotspot(String path, int high, int total, List<String> areas) {}

  /** 어려운 거래: 이름·위치·점수·지나는 모듈. */
  public record Hard(String name, String location, int score, List<String> modules) {}

  /** 여러 거래·화면이 쓰는 테이블. */
  public record TableUse(String table, int writers, int readers) {}

  /** 건드리지 않을 곳의 종류. */
  public enum NoTouchKind {
    /** 빌드 산출물·반입 라이브러리 */
    OUTPUT,
    /** 비밀값이 든 파일 */
    SECRET,
    /** 다른 시스템과의 약속: 거래코드·MCI 인터페이스 ID */
    CODES,
    /** DB 스키마(테이블·컬럼 이름) */
    SCHEMA,
    /** 공개 URL·화면 경로 */
    URLS
  }

  /** 건드리지 않을 곳: 종류·예(경로·코드·테이블)·전체 수. */
  public record NoTouch(NoTouchKind kind, List<String> examples, int total) {}

  private static final int MAX_GROUPS = 12;
  private static final int MAX_HOT = 10;
  private static final int MAX_HARD = 8;
  private static final int MAX_TABLES = 10;
  private static final int MAX_EXAMPLES = 8;
  private static final int MAX_STEPS = 8;
  private static final List<String> STACK =
      List.of("LANGUAGE", "FRAMEWORK", "PERSISTENCE", "DBMS", "WAS", "SCREEN");

  /** 결과서 입력·작업 지시서·빌드 정보로. */
  public static AgentGuide of(
      MriInput in, FixPlan plan, GuideBuild build, Map<String, String> meta) {
    List<MriGroupView.Group> gs = MriGroupView.of(in);
    return new AgentGuide(
        new LinkedHashMap<>(meta),
        stack(in.stack()),
        size(in),
        build,
        modules(in),
        groups(gs),
        flows(in, gs),
        hotspots(plan),
        hard(in),
        tables(in.crud()),
        noTouch(in, plan, build),
        plan.open().stream()
            .collect(
                java.util.stream.Collectors.groupingBy(
                    t -> t.area().id(), TreeMap::new, java.util.stream.Collectors.counting())),
        plan.open().stream().filter(t -> t.level().equals("높음")).count());
  }

  static Map<String, List<String>> stack(TechStack s) {
    Map<String, List<String>> out = new LinkedHashMap<>();
    for (String c : STACK) {
      List<String> items =
          s.items(c).stream()
              .filter(i -> !i.name().contains("문법"))
              .map(StackItem::label)
              .limit(4)
              .toList();
      if (!items.isEmpty()) {
        out.put(c, items);
      }
    }
    return out;
  }

  static Map<String, Integer> size(MriInput in) {
    Map<String, Integer> m = new LinkedHashMap<>();
    m.put("transactions", in.patterns().transactions().size());
    m.put("screens", in.crud().screens().size());
    m.put("tables", count(in, NodeKind.TABLE));
    m.put("queries", count(in, NodeKind.QUERY));
    m.put("modules", in.difficulty().modules().size());
    return m;
  }

  private static int count(MriInput in, NodeKind k) {
    return (int) in.graph().nodes().values().stream().filter(n -> n.kind() == k).count();
  }

  static List<Module> modules(MriInput in) {
    return in.difficulty().modules().stream()
        .sorted(
            Comparator.comparingInt((ModuleScore m) -> -m.transactions())
                .thenComparing(ModuleScore::module))
        .limit(MAX_GROUPS)
        .map(m -> new Module(m.module(), m.transactions(), m.shared(), m.score()))
        .toList();
  }

  static List<Group> groups(List<MriGroupView.Group> gs) {
    List<Group> out = new ArrayList<>();
    for (MriGroupView.Group g : gs.stream().limit(MAX_GROUPS).toList()) {
      Map<String, Integer> pats = new TreeMap<>();
      Set<String> writes = new TreeSet<>();
      for (Transaction t : g.transactions()) {
        pats.merge(t.pattern() == null ? "" : t.pattern().id(), 1, Integer::sum);
        t.endpoints().stream()
            .filter(e -> e.crud().matches(".*[CUD].*"))
            .forEach(e -> writes.add(e.table()));
      }
      String top =
          pats.entrySet().stream()
              .max(
                  Map.Entry.<String, Integer>comparingByValue()
                      .thenComparing(Map.Entry.comparingByKey(Comparator.reverseOrder())))
              .map(Map.Entry::getKey)
              .orElse("");
      out.add(new Group(g.name(), g.folder(), g.transactions().size(), top, writes.size()));
    }
    return out;
  }

  /** 묶음마다 흐름이 가장 긴(단계가 많은) 분류된 거래 하나. */
  static List<FlowLine> flows(MriInput in, List<MriGroupView.Group> gs) {
    Map<String, CodeNode> nodes = in.graph().nodes();
    List<FlowLine> out = new ArrayList<>();
    for (MriGroupView.Group g : gs.stream().limit(MAX_GROUPS).toList()) {
      g.transactions().stream()
          .filter(t -> !t.flows().isEmpty())
          .max(
              Comparator.comparingInt((Transaction t) -> t.flows().get(0).steps().size())
                  .thenComparing(Transaction::entry, Comparator.reverseOrder()))
          .ifPresent(t -> out.add(line(g.name(), t, t.flows().get(0), nodes)));
    }
    return out;
  }

  private static FlowLine line(String group, Transaction t, Flow f, Map<String, CodeNode> nodes) {
    List<String> steps = new ArrayList<>();
    for (Step s : f.steps()) {
      if (steps.size() >= MAX_STEPS || s.stage().equals("TABLE")) {
        continue;
      }
      CodeNode n = nodes.get(s.ref());
      String name = n == null ? "" : n.name();
      steps.add(
          s.stage().startsWith("{") ? s.stage() : s.stage() + (name.isEmpty() ? "" : " " + name));
    }
    List<String> tables =
        t.endpoints().stream()
            .map((TraceResult.Endpoint e) -> table(e.table()) + "(" + e.crud() + ")")
            .distinct()
            .limit(6)
            .toList();
    return new FlowLine(group, t.name(), t.location(), steps, tables);
  }

  /** 소견(취약점 라이브러리 빼고)이 몰린 파일: 높음 많은 순 → 전체 많은 순. */
  static List<Hotspot> hotspots(FixPlan plan) {
    Map<String, List<FixTask>> by = new TreeMap<>();
    for (FixTask t : plan.open()) {
      if (t.area() != FixArea.VULN && !t.path().isEmpty()) {
        by.computeIfAbsent(t.path(), k -> new ArrayList<>()).add(t);
      }
    }
    List<Hotspot> out = new ArrayList<>();
    by.forEach(
        (p, ts) ->
            out.add(
                new Hotspot(
                    p,
                    (int) ts.stream().filter(t -> t.level().equals("높음")).count(),
                    ts.size(),
                    ts.stream().map(t -> t.area().id()).distinct().sorted().toList())));
    out.sort(
        Comparator.comparingInt((Hotspot h) -> -h.high())
            .thenComparingInt(h -> -h.total())
            .thenComparing(Hotspot::path));
    return out.stream().filter(h -> h.total() > 1 || h.high() > 0).limit(MAX_HOT).toList();
  }

  static List<Hard> hard(MriInput in) {
    int high = in.criteria().gradeHigh();
    return in.difficulty().transactions().stream()
        .filter(t -> t.score() >= high)
        .sorted(
            Comparator.comparingInt((TransactionScore t) -> -t.score())
                .thenComparing(TransactionScore::entry))
        .limit(MAX_HARD)
        .map(t -> new Hard(t.name(), t.location(), t.score(), t.modules()))
        .toList();
  }

  /** 거래(없으면 화면) 행 둘 이상이 쓰는 테이블. */
  static List<TableUse> tables(CrudMatrix crud) {
    List<CrudMatrix.Row> rows =
        crud.transactions().isEmpty() ? crud.screens() : crud.transactions();
    Map<String, int[]> use = new TreeMap<>();
    for (CrudMatrix.Row r : rows) {
      r.cells()
          .forEach(
              (table, c) -> {
                int[] u = use.computeIfAbsent(table, k -> new int[2]);
                if (c.crud().matches(".*[CUD].*")) {
                  u[0]++;
                } else {
                  u[1]++;
                }
              });
    }
    return use.entrySet().stream()
        .filter(e -> e.getValue()[0] >= 2)
        .sorted(
            Comparator.comparingInt((Map.Entry<String, int[]> e) -> -e.getValue()[0])
                .thenComparing(Map.Entry::getKey))
        .limit(MAX_TABLES)
        .map(e -> new TableUse(table(e.getKey()), e.getValue()[0], e.getValue()[1]))
        .toList();
  }

  static List<NoTouch> noTouch(MriInput in, FixPlan plan, GuideBuild build) {
    List<NoTouch> out = new ArrayList<>();
    if (!build.generated().isEmpty()) {
      out.add(new NoTouch(NoTouchKind.OUTPUT, head(build.generated()), build.generated().size()));
    }
    Set<String> secrets = new TreeSet<>();
    plan.tasks().stream()
        .filter(t -> t.rule().contains("secret") && !t.path().isEmpty())
        .forEach(t -> secrets.add(t.path()));
    if (!secrets.isEmpty()) {
      out.add(new NoTouch(NoTouchKind.SECRET, head(new ArrayList<>(secrets)), secrets.size()));
    }
    Set<String> codes = new TreeSet<>();
    in.patterns().transactions().forEach(t -> t.flows().forEach(f -> codes.addAll(f.codes())));
    in.crud().transactions().forEach(r -> codes.add(r.id()));
    if (!codes.isEmpty()) {
      out.add(new NoTouch(NoTouchKind.CODES, head(new ArrayList<>(codes)), codes.size()));
    }
    List<String> tables = in.crud().tables();
    if (!tables.isEmpty()) {
      out.add(
          new NoTouch(
              NoTouchKind.SCHEMA,
              head(tables.stream().map(AgentGuide::table).toList()),
              tables.size()));
    }
    List<String> urls =
        in.graph().nodes().values().stream()
            .filter(n -> n.kind() == NodeKind.ENTRYPOINT && n.name().startsWith("/"))
            .map(CodeNode::name)
            .distinct()
            .sorted()
            .toList();
    if (!urls.isEmpty()) {
      out.add(new NoTouch(NoTouchKind.URLS, head(urls), urls.size()));
    }
    return out;
  }

  /** 테이블 id({@code table:ORDERS}) → 이름. */
  static String table(String id) {
    int c = id.indexOf(':');
    return c < 0 ? id : id.substring(c + 1);
  }

  private static List<String> head(List<String> l) {
    return l.stream().limit(MAX_EXAMPLES).toList();
  }

  public AgentGuide {
    meta = java.util.Collections.unmodifiableMap(new LinkedHashMap<>(meta));
    stack = java.util.Collections.unmodifiableMap(new LinkedHashMap<>(stack));
    size = java.util.Collections.unmodifiableMap(new LinkedHashMap<>(size));
    modules = List.copyOf(modules);
    groups = List.copyOf(groups);
    flows = List.copyOf(flows);
    hotspots = List.copyOf(hotspots);
    hard = List.copyOf(hard);
    tables = List.copyOf(tables);
    noTouch = List.copyOf(noTouch);
    open = java.util.Collections.unmodifiableMap(new LinkedHashMap<>(open));
  }

  /** 고칠 소견 전체 수. */
  public long openTotal() {
    return open.values().stream().mapToLong(Long::longValue).sum();
  }
}
