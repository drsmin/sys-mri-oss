package io.github.drsmin.sysmri.core.mri;

import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.mri.MriReport.Diagram;
import io.github.drsmin.sysmri.core.pattern.Flow;
import io.github.drsmin.sysmri.core.pattern.Step;
import io.github.drsmin.sysmri.core.pattern.Transaction;
import io.github.drsmin.sysmri.core.query.TraceResult;
import io.github.drsmin.sysmri.core.report.Sheet;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * 거래 흐름 지도(D-073): 모든 거래의 단계를 네 열 — 채널(화면·컨트롤러) → 연계(거래코드·MCI) → 백엔드(서비스·DAO·SQL) → DB(테이블) — 에 모아
 * 한 그림으로. 채널·백엔드 상자 = 모듈, 연계 상자 = 연계 방식, DB 상자 = 테이블. 선의 숫자 = 그 구간을 지나는 거래 수. 연계 단계 없이 백엔드를 바로 부르면
 * 연계 열의 "직접 호출" 상자를 지난다. 큰 시스템 규칙: 열마다 상자 {@link #MAX_PER_COL} 개(테이블은 {@link #MAX_TABLES} 개)까지, 거래가
 * 적은 나머지는 "기타" 하나로 접는다. 전체 구간은 표(xlsx)에 남는다.
 */
final class MriFlowMap {

  static final int MAX_PER_COL = 7;
  static final int MAX_TABLES = 8;
  static final String DIRECT = "직접 호출";

  /** 열 수(진입점·연계·처리·DB). */
  static final int COLUMN_COUNT = 4;

  private static final Set<String> GATEWAY = Set.of("{TX}", "{MCI_HTTP}", "{MCI_TCP}");
  private static final Set<String> CHANNEL = Set.of("CH_CONTROLLER", "API_CLIENT");

  /** 상자 열쇠: 열 번호 + 이름. */
  record Key(int col, String name) {}

  /** 상자 하나에 모인 것. */
  static final class Cell {
    final Set<String> transactions = new TreeSet<>();
    final Map<String, Set<String>> parts = new TreeMap<>();
    final Set<String> crud = new TreeSet<>();
  }

  private final MriInput in;

  /** 열 이름(결과서 말투 D-110: Java 는 채널·연계·백엔드·DB). */
  private final List<String> columns;

  private final MriModuleOf moduleOf;
  private final Map<Key, Cell> cells = new LinkedHashMap<>();
  private final Map<List<Key>, Set<String>> hops = new LinkedHashMap<>();
  private final Set<List<Key>> strong = new LinkedHashSet<>();

  private MriFlowMap(MriInput in) {
    this.columns =
        java.util.Arrays.stream(in.criteria().voice().term("flowmap.columns").split(","))
            .map(String::strip)
            .toList();
    if (columns.size() != COLUMN_COUNT) {
      throw new IllegalStateException(
          "term.flowmap.columns 는 이름 " + COLUMN_COUNT + "개: " + columns);
    }
    this.in = in;
    this.moduleOf = new MriModuleOf(in.difficulty().modules());
  }

  /** 흐름이 하나도 없으면 null. */
  static Diagram build(MriInput in) {
    return new MriFlowMap(in).diagram();
  }

  private Diagram diagram() {
    for (Transaction t : in.patterns().transactions()) {
      for (Flow f : t.flows()) {
        flow(t, f);
      }
    }
    if (hops.isEmpty()) {
      return null;
    }
    MriFlowFold fold =
        new MriFlowFold(
            cells,
            hops,
            strong,
            Map.of(
                "DAO",
                in.criteria().voice().term("part.dao"),
                "컨트롤러",
                in.criteria().voice().term("part.controller")));
    MriFigure fig = MriColumns.layout(columns, fold.boxes(), fold.links());
    return new Diagram("거래 흐름 지도", note(fold), fig, data());
  }

  // ── 모으기 ──

  private void flow(Transaction t, Flow f) {
    List<Key> path = path(t, f);
    for (int i = 1; i < path.size(); i++) {
      hop(path.get(i - 1), path.get(i), t, true);
    }
    Key last = path.isEmpty() ? null : path.get(path.size() - 1);
    if (last != null && last.col() < 3) {
      ends(t, last);
    }
  }

  /** 흐름 단계 → 지나는 상자 순서(같은 상자 연달아는 하나로). */
  private List<Key> path(Transaction t, Flow f) {
    List<Key> path = new ArrayList<>();
    for (Step s : f.steps()) {
      Key k = key(s);
      if (k == null) {
        continue;
      }
      Key prev = path.isEmpty() ? null : path.get(path.size() - 1);
      if (prev != null && prev.col() > k.col()) {
        continue; // 뒤 열로 돌아가는 단계(콜백 등)는 그림에서 뺀다
      }
      if (prev != null && prev.col() == 0 && k.col() == 2) {
        path.add(touch(new Key(1, DIRECT), t, "", ""));
      }
      if (prev == null || !prev.equals(k)) {
        path.add(k);
      }
      touch(k, t, part(s), s.ref());
    }
    return path;
  }

  /** 거래 끝점(테이블)을 흐름의 마지막 상자에 잇는다. */
  private void ends(Transaction t, Key last) {
    for (TraceResult.Endpoint e : t.endpoints()) {
      Key table = new Key(3, table(e.table()));
      touch(table, t, "", "");
      cells.get(table).crud.addAll(letters(e.crud()));
      hop(last, table, t, !e.confidence().name().equals("LOW"));
    }
  }

  /** 단계 → 상자 열쇠. 테이블 단계는 빼고(거래 끝점으로 잇는다) 나머지는 열과 이름으로. */
  private Key key(Step s) {
    String st = s.stage();
    if (st.equals("TABLE")) {
      return null;
    }
    if (GATEWAY.contains(st)) {
      return new Key(1, MriFlowChapters.stage(in, st));
    }
    CodeNode n = in.graph().nodes().get(s.ref());
    String m = moduleOf.of(n);
    if (m.isEmpty()) {
      m = MriChapters.fileOf(s.location()).isEmpty() ? "(위치 없음)" : MriChapters.fileOf(s.location());
    }
    int col = st.startsWith("SCREEN_") || CHANNEL.contains(st) ? 0 : 2;
    return new Key(col, m);
  }

  private Key touch(Key k, Transaction t, String part, String ref) {
    Cell c = cells.computeIfAbsent(k, x -> new Cell());
    c.transactions.add(t.entry());
    if (!part.isEmpty()) {
      c.parts.computeIfAbsent(part, x -> new TreeSet<>()).add(ref);
    }
    return k;
  }

  private void hop(Key a, Key b, Transaction t, boolean high) {
    List<Key> h = List.of(a, b);
    hops.computeIfAbsent(h, x -> new TreeSet<>()).add(t.entry());
    if (high) {
      strong.add(h);
    }
  }

  /** 상자 둘째 줄에 셀 부품 이름. 연계 상자는 거래코드 자체. */
  private static String part(Step s) {
    String st = s.stage();
    if (st.startsWith("SCREEN_")) {
      return "화면";
    }
    return switch (st) {
      case "CH_CONTROLLER" -> "컨트롤러";
      case "SERVICE" -> "서비스";
      case "DAO" -> "DAO";
      case "QUERY" -> "SQL";
      case "BATCH_JOB" -> "배치";
      case "API_ENDPOINT" -> "API";
      case "API_CLIENT" -> "API 호출";
      case "SERVER_ACTION" -> "서버 액션";
      case "ROUTE_HANDLER" -> "핸들러";
      default -> GATEWAY.contains(st) ? "코드" : "기타";
    };
  }

  static String table(String id) {
    return id.startsWith("table:") ? id.substring(6) : id;
  }

  private static List<String> letters(String crud) {
    List<String> out = new ArrayList<>();
    for (char c : crud.toCharArray()) {
      if ("CRUD".indexOf(c) >= 0) {
        out.add(String.valueOf(c));
      }
    }
    return out;
  }

  // ── 설명·표 ──

  private String note(MriFlowFold fold) {
    return in.criteria().voice().term("flowmap.note") + fold.note(columns);
  }

  private Sheet data() {
    List<List<String>> rows = new ArrayList<>();
    List<Map.Entry<List<Key>, Set<String>>> es = new ArrayList<>(hops.entrySet());
    es.sort(
        Comparator.comparingInt((Map.Entry<List<Key>, Set<String>> e) -> e.getKey().get(0).col())
            .thenComparing(e -> -e.getValue().size())
            .thenComparing(e -> e.getKey().get(0).name() + "\t" + e.getKey().get(1).name()));
    for (Map.Entry<List<Key>, Set<String>> e : es) {
      Key a = e.getKey().get(0);
      Key b = e.getKey().get(1);
      rows.add(
          List.of(
              columns.get(a.col()),
              a.name(),
              columns.get(b.col()),
              b.name(),
              String.valueOf(e.getValue().size()),
              strong.contains(e.getKey()) ? "" : "후보",
              String.join(", ", e.getValue())));
    }
    return new Sheet(
        "거래 흐름 구간",
        "구간 = 흐름 지도의 선 하나(접기 전). 거래 = 그 구간을 지나는 거래 진입점.",
        List.of("출발 열", "출발", "도착 열", "도착", "거래 수", "신뢰도", "거래"),
        rows);
  }
}
