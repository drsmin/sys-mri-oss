package io.github.drsmin.sysmri.core.size;

import io.github.drsmin.sysmri.core.batch.Batch;
import io.github.drsmin.sysmri.core.batch.BatchJob;
import io.github.drsmin.sysmri.core.model.CodeEdge;
import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.EdgeKind;
import io.github.drsmin.sysmri.core.model.NodeKind;
import io.github.drsmin.sysmri.core.quality.QualityScan;
import io.github.drsmin.sysmri.core.query.Confidence;
import io.github.drsmin.sysmri.core.query.CrudMatrix;
import io.github.drsmin.sysmri.core.query.GraphQuery;
import io.github.drsmin.sysmri.core.query.QueryOptions;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Pattern;

/**
 * 기능점수(FP) 근사(D-128) — SW사업 대가산정 가이드의 간이법(평균 복잡도) 틀을 그래프에 얹는다. 모두 추정이다.
 *
 * <ul>
 *   <li>단위 프로세스 = 거래 처리 메서드(진입점·거래코드가 ROUTES_TO 로 닿는 함수, {@code http.routes} 함수) · 라우트 없이 SQL 을 바로
 *       부르는 진입점 · 배치 작업(D-121). 같은 처리 메서드에 닿는 화면·API·거래코드는 하나로 센다
 *   <li>EI = 테이블을 쓴다(C·U·D) · EO = 읽기만 하는데 집계 SQL(GROUP BY·SUM·AVG·OVER)이거나 이름에 출력 낱말 · EQ = 나머지 읽기
 *       · 테이블에 닿지 않으면 뺀다({@code size.fp.nodata=eq} 면 EQ)
 *   <li>ILF = 이 시스템이 쓰는 테이블 · EIF = 읽기만 하는 테이블(다른 시스템이 관리한다고 본다) · 문장 없이 정의만 있으면 ILF
 * </ul>
 */
public final class SizeFp {

  /** 기능 유형과 간이법 기본 가중치. */
  public enum Type {
    ILF("내부 논리 파일", 7.5),
    EIF("외부 연계 파일", 5.4),
    EI("외부 입력", 4.0),
    EO("외부 출력", 5.2),
    EQ("외부 조회", 3.9),
    NONE("데이터 없음", 0);

    private final String label;
    private final double weight;

    Type(String label, double weight) {
      this.label = label;
      this.weight = weight;
    }

    public String label() {
      return label;
    }

    public double weight() {
      return weight;
    }
  }

  /**
   * 단위 프로세스 하나.
   *
   * @param id 처리 메서드·진입점 id(배치면 {@code batch:<이름>})
   * @param name 이름
   * @param kind 화면·API·거래코드·배치
   * @param entries 부르는 진입점·거래코드·라우트(최대 몇 개)
   * @param module 모듈
   * @param location 위치
   * @param type 기능 유형
   * @param writes 쓰는 테이블
   * @param reads 읽기만 하는 테이블
   * @param why 유형을 정한 근거
   */
  public record Unit(
      String id,
      String name,
      String kind,
      List<String> entries,
      String module,
      String location,
      Type type,
      List<String> writes,
      List<String> reads,
      String why) {}

  /** 데이터 기능 하나(테이블). */
  public record Data(String table, Type type, int writers, int readers, String why) {}

  private static final QueryOptions OPTIONS =
      new QueryOptions(10, Confidence.LOW, 100_000, Set.of());

  private static final Pattern AGGREGATE =
      Pattern.compile(
          "(?i)\\bgroup\\s+by\\b|\\bsum\\s*\\(|\\bavg\\s*\\(|\\bover\\s*\\(|\\brollup\\b");

  /** 같은 처리 메서드에 여러 종류가 닿으면 앞의 것(거래코드 > API > 배치 > 화면). */
  private static final List<String> KIND_ORDER = List.of("거래코드", "API", "배치", "화면");

  private SizeFp() {}

  /** 진입점 종류 → 사람 말. 에이전트는 null(FP 에서 뺀다). */
  public static String kindOf(CodeNode entry) {
    String t = entry.attributes().getOrDefault("entry.type", "");
    return switch (t) {
      case "agent" -> null;
      case "api" -> "API";
      case "batch" -> "배치";
      default -> "화면";
    };
  }

  static boolean test(CodeNode n) {
    String loc = n.location() == null ? "" : n.location();
    int c = loc.lastIndexOf(':');
    return QualityScan.testPath(c > 0 ? loc.substring(0, c) : loc);
  }

  private static final class B {
    final String id;
    final String name;
    String kind;
    final Set<String> entries = new TreeSet<>();
    final Set<String> seeds = new TreeSet<>();
    final String location;

    B(String id, String name, String kind, String location) {
      this.id = id;
      this.name = name;
      this.kind = kind;
      this.location = location == null ? "" : location;
    }

    void kind(String k) {
      if (KIND_ORDER.indexOf(k) < KIND_ORDER.indexOf(kind)) {
        kind = k;
      }
    }
  }

  /** 단위 프로세스 모두(이름 순). */
  static List<Unit> units(CodeGraph g, Batch batch, SizeConfig cfg) {
    Map<String, B> bs = new TreeMap<>();
    Set<String> routed = routes(g, bs);
    for (CodeNode n : g.nodes().values()) {
      String routes = n.attributes().get("http.routes");
      if (n.kind() == NodeKind.FUNCTION && routes != null && !test(n)) {
        B b = bs.computeIfAbsent(n.id(), k -> new B(n.id(), n.name(), "API", n.location()));
        b.kind("API");
        b.entries.addAll(List.of(routes.split("\n")));
        b.seeds.add(n.id());
      }
    }
    for (CodeNode n : g.nodes().values()) {
      if (n.kind() == NodeKind.ENTRYPOINT && !routed.contains(n.id()) && kindOf(n) != null) {
        B b = new B(n.id(), n.name(), kindOf(n), n.location());
        b.entries.add(n.name());
        b.seeds.add(n.id());
        bs.putIfAbsent(n.id(), b);
      }
    }
    GraphQuery q = new GraphQuery(g);
    delegated(q, bs);
    Pattern eo = cfg.eoWords();
    List<Unit> out = new ArrayList<>();
    for (B b : bs.values()) {
      out.add(classify(q, b, eo, cfg));
    }
    batchUnits(batch, bs.keySet(), out, cfg);
    out.sort((a, c) -> a.kind().equals(c.kind()) ? a.name().compareTo(c.name()) : rank(a, c));
    return out;
  }

  /** 진입점·거래코드 ROUTES_TO → 처리 메서드. 라우트가 나간 진입점 id 를 돌려준다. */
  private static Set<String> routes(CodeGraph g, Map<String, B> bs) {
    Map<String, CodeNode> nodes = g.nodes();
    Set<String> routed = new TreeSet<>();
    for (CodeEdge e : g.edges()) {
      CodeNode from = nodes.get(e.from());
      CodeNode to = nodes.get(e.to());
      if (e.kind() != EdgeKind.ROUTES_TO
          || to == null
          || to.kind() != NodeKind.FUNCTION
          || test(to)) {
        continue;
      }
      String code = e.attributes().getOrDefault("tx.code", e.attributes().get("mci.id"));
      boolean entry = from != null && from.kind() == NodeKind.ENTRYPOINT;
      String kind = code != null ? "거래코드" : entry ? kindOf(from) : null;
      if (kind == null) {
        continue;
      }
      if (from != null) {
        routed.add(from.id());
      }
      B b = bs.computeIfAbsent(to.id(), k -> new B(to.id(), to.name(), kind, to.location()));
      b.kind(kind);
      b.entries.add(code != null ? code : from.name());
      b.seeds.add(to.id());
    }
    return routed;
  }

  /** 순방향으로 닿는 테이블 칸으로 기능 유형을 정한다. */
  private static Unit classify(GraphQuery q, B b, Pattern eo, SizeConfig cfg) {
    CrudMatrix.Row r = CrudMatrix.from(q, b.id, b.name, b.seeds, OPTIONS);
    Set<String> w = new TreeSet<>();
    Set<String> rd = new TreeSet<>();
    boolean agg = false;
    for (Map.Entry<String, CrudMatrix.Cell> c : r.cells().entrySet()) {
      String t = table(c.getKey());
      (c.getValue().crud().matches(".*[CUD].*") ? w : rd).add(t);
      agg |= c.getValue().queries().stream().anyMatch(qid -> aggregate(q.graph().nodes().get(qid)));
    }
    rd.removeAll(w);
    String words = b.name + " " + String.join(" ", b.entries);
    return unit(b, w, rd, agg, eo.matcher(words).find(), cfg);
  }

  private static boolean aggregate(CodeNode qn) {
    return qn != null && AGGREGATE.matcher(qn.attributes().getOrDefault("text.sql", "")).find();
  }

  /**
   * 다른 처리 단위가 부르는 처리 단위는 뺀다 — 채널 컨트롤러가 MCI·거래코드로 계정계 서비스를 부르면 사용자에게는 기능 하나다(바깥 것을 남기고, 안쪽 것의 테이블은
   * 바깥 것의 순방향 탐색에 이미 든다). 서로 부르면 id 가 앞선 것을 남긴다.
   */
  private static void delegated(GraphQuery q, Map<String, B> bs) {
    Map<String, Set<String>> reach = new TreeMap<>();
    bs.forEach((id, b) -> reach.put(id, q.reachable(b.seeds, OPTIONS)));
    Set<String> drop = new TreeSet<>();
    for (B inner : bs.values()) {
      for (B outer : bs.values()) {
        if (outer == inner || drop.contains(outer.id)) {
          continue;
        }
        boolean outerReaches = inner.seeds.stream().anyMatch(reach.get(outer.id)::contains);
        if (!outerReaches) {
          continue;
        }
        boolean mutual = outer.seeds.stream().anyMatch(reach.get(inner.id)::contains);
        if (!mutual || outer.id.compareTo(inner.id) < 0) {
          drop.add(inner.id);
          outer.entries.addAll(inner.entries);
          break;
        }
      }
    }
    drop.forEach(bs::remove);
  }

  private static int rank(Unit a, Unit c) {
    return Integer.compare(KIND_ORDER.indexOf(a.kind()), KIND_ORDER.indexOf(c.kind()));
  }

  private static Unit unit(
      B b, Set<String> w, Set<String> rd, boolean agg, boolean eoWord, SizeConfig cfg) {
    Type type;
    String why;
    if (!w.isEmpty()) {
      type = Type.EI;
      why = "테이블 쓰기 " + w.size();
    } else if (!rd.isEmpty() && agg) {
      type = Type.EO;
      why = "집계 SQL";
    } else if (!rd.isEmpty() && eoWord) {
      type = Type.EO;
      why = "출력 낱말";
    } else if (!rd.isEmpty()) {
      type = Type.EQ;
      why = "읽기만";
    } else if (cfg.nodataAsEq()) {
      type = Type.EQ;
      why = "테이블 없음(fp.nodata=eq)";
    } else {
      type = Type.NONE;
      why = "테이블에 닿지 않음";
    }
    return new Unit(
        b.id,
        b.name,
        b.kind,
        b.entries.stream().limit(5).toList(),
        QualityScan.module(file(b.location)),
        b.location,
        type,
        List.copyOf(w),
        List.copyOf(rd),
        why);
  }

  /** 배치 작업 중 처리 메서드로 이미 센 것은 빼고 더한다(쓰면 EI, 읽기만 하면 EO — 파일·보고서를 낸다고 본다). */
  private static void batchUnits(Batch batch, Set<String> seen, List<Unit> out, SizeConfig cfg) {
    if (batch == null) {
      return;
    }
    for (BatchJob j : batch.jobs()) {
      if (j.targets().stream().anyMatch(seen::contains)) {
        continue;
      }
      Set<String> w = new TreeSet<>(j.writes());
      Set<String> rd = new TreeSet<>(j.reads());
      rd.removeAll(w);
      Type type;
      String why;
      if (!w.isEmpty()) {
        type = Type.EI;
        why = "배치 테이블 쓰기 " + w.size();
      } else if (!rd.isEmpty()) {
        type = Type.EO;
        why = "배치 읽기만(출력으로 봄)";
      } else {
        type = cfg.nodataAsEq() ? Type.EQ : Type.NONE;
        why = "테이블에 닿지 않음";
      }
      out.add(
          new Unit(
              "batch:" + j.name(),
              j.name(),
              "배치",
              List.of(j.kind()),
              QualityScan.module(file(j.location())),
              j.location(),
              type,
              List.copyOf(w),
              List.copyOf(rd),
              why));
    }
  }

  /** 데이터 기능: 테이블마다 ILF·EIF. */
  static List<Data> data(CodeGraph g, List<Unit> units) {
    Map<String, int[]> use = new TreeMap<>(); // [쓰는 처리, 읽는 처리]
    for (Unit u : units) {
      u.writes().forEach(t -> use.computeIfAbsent(t, k -> new int[2])[0]++);
      u.reads().forEach(t -> use.computeIfAbsent(t, k -> new int[2])[1]++);
    }
    Set<String> written = new TreeSet<>();
    Set<String> read = new TreeSet<>();
    for (CodeEdge e : g.edges()) {
      CodeNode t = g.nodes().get(e.to());
      if (t == null || t.kind() != NodeKind.TABLE) {
        continue;
      }
      if (e.kind() == EdgeKind.WRITES) {
        written.add(table(t.id()));
      } else if (e.kind() == EdgeKind.READS) {
        read.add(table(t.id()));
      }
    }
    List<Data> out = new ArrayList<>();
    for (CodeNode n : new TreeMap<>(g.nodes()).values()) {
      if (n.kind() != NodeKind.TABLE) {
        continue;
      }
      String t = table(n.id());
      int[] u = use.getOrDefault(t, new int[2]);
      if (written.contains(t)) {
        out.add(new Data(t, Type.ILF, u[0], u[1], "이 시스템 SQL 이 씀"));
      } else if (read.contains(t)) {
        out.add(new Data(t, Type.EIF, u[0], u[1], "읽기만(다른 시스템이 관리한다고 봄)"));
      } else {
        out.add(new Data(t, Type.ILF, u[0], u[1], "정의만(DDL·매핑)"));
      }
    }
    return out;
  }

  static String table(String id) {
    return id.startsWith("table:") ? id.substring("table:".length()) : id;
  }

  static String file(String location) {
    return location == null ? "" : location.replaceFirst(":\\d+(?::\\d+)?$", "");
  }
}
