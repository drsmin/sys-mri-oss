package io.github.drsmin.sysmri.core.size;

import io.github.drsmin.sysmri.core.batch.Batch;
import io.github.drsmin.sysmri.core.model.CodeEdge;
import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.EdgeKind;
import io.github.drsmin.sysmri.core.stack.TechStack;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * 시스템 규모(D-128): 소스량(언어·모듈·쓰임새별 줄 수) · 기능 수(화면·API·거래코드·배치·테이블·SQL·클래스·메서드) · 기능점수 근사(간이법) · 개발원가
 * 참고값. 그래프만 본다 — 소스량은 분석 때 실은 {@link SizeFact}, 나머지는 이미 있는 노드·연결.
 *
 * @param rows 소스량 사실(쓰임새·모듈·언어)
 * @param features 기능 수(이름 → 수, 표 순서)
 * @param units 단위 프로세스
 * @param data 데이터 기능
 * @param cfg 기준
 */
public record Size(
    List<SizeFact.Row> rows,
    Map<String, Long> features,
    List<SizeFp.Unit> units,
    List<SizeFp.Data> data,
    SizeConfig cfg) {

  public Size {
    rows = List.copyOf(rows);
    features = java.util.Collections.unmodifiableMap(new LinkedHashMap<>(features));
    units = List.copyOf(units);
    data = List.copyOf(data);
  }

  /** 그래프 → 규모. {@code batch} 는 배치 작업(D-121, 없으면 null). */
  public static Size of(CodeGraph g, SizeConfig cfg, Batch batch) {
    List<SizeFact.Row> rows = new ArrayList<>();
    for (CodeNode n : new TreeMap<>(g.nodes()).values()) {
      if (SizeFact.is(n)) {
        rows.add(SizeFact.read(n));
      }
    }
    List<SizeFp.Unit> units = SizeFp.units(g, batch, cfg);
    return new Size(rows, features(g, batch, units), units, SizeFp.data(g, units), cfg);
  }

  /** 그래프 → 규모(배치 작업도 그래프에서). */
  public static Size of(CodeGraph g, SizeConfig cfg) {
    return of(g, cfg, Batch.of(g, io.github.drsmin.sysmri.core.batch.BatchConfig.defaults()));
  }

  /** 소스량 사실이 있나(규모 측정 D-128 전 스냅샷이면 없다). */
  public boolean scanned() {
    return !rows.isEmpty();
  }

  /** 이 쓰임새의 합. */
  public SizeCount total(String role) {
    SizeCount t = SizeCount.ZERO;
    for (SizeFact.Row r : rows) {
      if (r.role().equals(role)) {
        t = t.plus(r.n());
      }
    }
    return t;
  }

  /** 이 쓰임새의 파일 수. */
  public int files(String role) {
    return rows.stream().filter(r -> r.role().equals(role)).mapToInt(SizeFact.Row::files).sum();
  }

  /** 업무 코드 묶음(코드·화면·SQL·설정)별 합. */
  public Map<String, SizeCount> byGroup() {
    Map<String, SizeCount> out = new LinkedHashMap<>();
    SizeLang.GROUPS.forEach(gr -> out.put(gr, SizeCount.ZERO));
    for (SizeFact.Row r : rows) {
      if (r.role().equals(SizeFact.MAIN)) {
        out.merge(r.group(), r.n(), SizeCount::plus);
      }
    }
    return out;
  }

  /** 기능 유형별 수(데이터 없음 포함). */
  public Map<SizeFp.Type, Long> byType() {
    Map<SizeFp.Type, Long> out = new EnumMap<>(SizeFp.Type.class);
    for (SizeFp.Type t : SizeFp.Type.values()) {
      out.put(t, 0L);
    }
    units.forEach(u -> out.merge(u.type(), 1L, Long::sum));
    data.forEach(d -> out.merge(d.type(), 1L, Long::sum));
    return out;
  }

  /** 기능 유형의 점수(수 × 가중치). */
  public double points(SizeFp.Type t) {
    return t == SizeFp.Type.NONE ? 0 : byType().get(t) * cfg.weight(t);
  }

  /** 데이터 기능 점수. */
  public double dataPoints() {
    return points(SizeFp.Type.ILF) + points(SizeFp.Type.EIF);
  }

  /** 트랜잭션 기능 점수. */
  public double transactionPoints() {
    return points(SizeFp.Type.EI) + points(SizeFp.Type.EO) + points(SizeFp.Type.EQ);
  }

  /** 기능점수(간이법, 소수 첫째 자리). */
  public double fp() {
    return Math.round((dataPoints() + transactionPoints()) * 10) / 10.0;
  }

  /** 개발원가 참고값 = FP × 단가 × 보정계수 곱(원). */
  public long cost() {
    return Math.round(fp() * cfg.price() * cfg.adjust());
  }

  /** 업무 코드 줄 / FP(기능점수 하나에 든 코드 줄, FP 가 0 이면 0). */
  public double locPerFp() {
    double fp = fp();
    return fp == 0 ? 0 : Math.round(total(SizeFact.MAIN).code() / fp * 10) / 10.0;
  }

  /** 모듈 하나의 규모. */
  public record Module(
      String name,
      int files,
      int code,
      int comment,
      int testCode,
      Map<String, Long> kinds,
      double fp) {}

  /** 모듈별 규모(업무 코드 줄 순). FP 는 트랜잭션 기능만(데이터 기능은 모듈에 나누지 않는다). */
  public List<Module> modules() {
    Map<String, int[]> src = new TreeMap<>();
    for (SizeFact.Row r : rows) {
      int[] v = src.computeIfAbsent(r.module(), k -> new int[4]);
      if (r.role().equals(SizeFact.MAIN)) {
        v[0] += r.files();
        v[1] += r.n().code();
        v[2] += r.n().comment();
      } else if (r.role().equals(SizeFact.TEST)) {
        v[3] += r.n().code();
      }
    }
    Map<String, Map<String, Long>> kinds = new TreeMap<>();
    Map<String, Double> fps = new TreeMap<>();
    for (SizeFp.Unit u : units) {
      src.computeIfAbsent(u.module(), k -> new int[4]);
      kinds.computeIfAbsent(u.module(), k -> new TreeMap<>()).merge(u.kind(), 1L, Long::sum);
      if (u.type() != SizeFp.Type.NONE) {
        fps.merge(u.module(), cfg.weight(u.type()), Double::sum);
      }
    }
    List<Module> out = new ArrayList<>();
    src.forEach(
        (m, v) ->
            out.add(
                new Module(
                    m,
                    v[0],
                    v[1],
                    v[2],
                    v[3],
                    kinds.getOrDefault(m, Map.of()),
                    Math.round(fps.getOrDefault(m, 0.0) * 10) / 10.0)));
    out.sort(
        (a, b) ->
            a.code() != b.code()
                ? Integer.compare(b.code(), a.code())
                : a.name().compareTo(b.name()));
    return out;
  }

  /** 기능 수: 진입점 종류·거래코드·처리 단위·배치·테이블·SQL·클래스·메서드(시험 코드 뺌). */
  static Map<String, Long> features(CodeGraph g, Batch batch, List<SizeFp.Unit> units) {
    Map<String, Long> n = nodeCounts(g);
    Set<String> codes = new TreeSet<>();
    for (CodeEdge e : g.edges()) {
      String c =
          e.kind() == EdgeKind.ROUTES_TO
              ? e.attributes().getOrDefault("tx.code", e.attributes().get("mci.id"))
              : null;
      if (c != null) {
        codes.add(c);
      }
    }
    Map<String, Long> out = new LinkedHashMap<>();
    out.put("화면", n.getOrDefault("화면", 0L));
    out.put("API", n.getOrDefault("API", 0L));
    if (!codes.isEmpty()) {
      out.put("거래코드", (long) codes.size());
    }
    long batchJobs = batch == null ? 0 : batch.jobs().size();
    out.put("배치 작업", Math.max(batchJobs, n.getOrDefault("배치", 0L)));
    if (n.containsKey("에이전트")) {
      out.put("에이전트", n.get("에이전트"));
    }
    out.put("처리 단위", (long) units.size());
    for (String k : List.of("테이블", "SQL 문", "클래스", "메서드·함수")) {
      out.put(k, n.getOrDefault(k, 0L));
    }
    return out;
  }

  /** 노드 종류별 수(진입점은 화면·API·배치·에이전트로, 클래스·메서드는 시험 코드 뺌). */
  private static Map<String, Long> nodeCounts(CodeGraph g) {
    Map<String, Long> out = new TreeMap<>();
    for (CodeNode n : g.nodes().values()) {
      String k =
          TechStack.isStackNode(n)
              ? null
              : switch (n.kind()) {
                case ENTRYPOINT -> SizeFp.kindOf(n) == null ? "에이전트" : SizeFp.kindOf(n);
                case TYPE -> SizeFp.test(n) ? null : "클래스";
                case FUNCTION -> SizeFp.test(n) ? null : "메서드·함수";
                case QUERY -> "SQL 문";
                case TABLE -> "테이블";
                default -> null;
              };
      if (k != null) {
        out.merge(k, 1L, Long::sum);
      }
    }
    return out;
  }
}
