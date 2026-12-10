package io.github.drsmin.sysmri.core.bench;

import io.github.drsmin.sysmri.core.model.EdgeKind;
import io.github.drsmin.sysmri.core.model.NodeKind;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 사람이 만든 정답셋({@code benchmark/expected/}). 형식은 그 폴더 README. {@code #} 줄과 머리 줄은 건너뛴다.
 *
 * @param nodes nodes.tsv
 * @param edges edges.tsv
 * @param notEdges not-edges.tsv — 만들면 오탐인 엣지
 * @param paths paths.tsv — 화면 → 테이블 경로(AC-2)
 * @param impact impact.tsv — 테이블별 영향 화면(AC-3)
 * @param notImpact not-impact.tsv — 영향 결과에 나오면 오탐인 화면
 * @param changeImpact change-impact.tsv — 변경 시나리오별 기대 영향(AC-14)
 * @param patternDefs pattern-defs.tsv — 기대 패턴 id → 단계 순서(AC-12)
 * @param patterns patterns.tsv — 진입점별 기대 분류(AC-12)
 * @param stack stack.tsv — 기술 스택과 근거 위치(AC-13)
 * @param difficultyOrder difficulty-order.tsv — 난이도 상대 순서쌍(AC-15)
 */
public record ExpectedSet(
    List<Node> nodes,
    List<Edge> edges,
    List<NotEdge> notEdges,
    List<Path> paths,
    List<Impact> impact,
    List<Impact> notImpact,
    List<ChangeRow> changeImpact,
    Map<String, List<String>> patternDefs,
    List<PatternRow> patterns,
    List<StackRow> stack,
    List<OrderPair> difficultyOrder) {

  /**
   * 난이도 순서쌍 하나: {@code easier} 의 점수가 {@code harder} 보다 낮아야 한다(같으면 실패).
   *
   * @param easier 쉬운 거래 진입점
   * @param harder 어려운 거래 진입점
   * @param reason 사람이 쓴 이유
   */
  public record OrderPair(String easier, String harder, String reason) {}

  /**
   * 기술 스택 근거 한 줄.
   *
   * @param category 분류
   * @param name 이름
   * @param version 버전({@code -} = 모름)
   * @param file 근거 파일
   * @param line 근거 줄
   */
  public record StackRow(String category, String name, String version, String file, int line) {}

  /**
   * 진입점 하나의 기대 분류.
   *
   * @param entry 진입점 id
   * @param pattern 기대 패턴 id({@code -} = 미분류)
   * @param match FULL·PARTIAL·NONE
   * @param review 검토 대기열에 떠야 하나
   * @param deviation 사람이 쓴 어긋남 설명
   */
  public record PatternRow(
      String entry, String pattern, String match, boolean review, String deviation) {}

  /**
   * 변경 시나리오의 기대 한 줄.
   *
   * @param scenario 시나리오 id(C1…)
   * @param change 변경 입력({@code column:…}·{@code method:…}·{@code file:…})
   * @param kind SCREEN·TXCODE·TABLE·CODE
   * @param id 노드 id 또는 거래코드
   * @param crud 기대 CRUD({@code -} = 묻지 않음)
   * @param affected Y 면 나와야 하고 N 이면 나오면 오탐
   */
  public record ChangeRow(
      String scenario, String change, String kind, String id, String crud, boolean affected) {}

  /** 기대 노드와 선언 위치. */
  public record Node(String id, NodeKind kind, String file, int line) {}

  /** 기대 엣지와 근거 위치. */
  public record Edge(String from, EdgeKind kind, String to, String file, int line, String note) {}

  /** 나오면 안 되는 엣지. */
  public record NotEdge(String from, EdgeKind kind, String to, String reason) {}

  /** 화면 → 테이블 경로 하나. {@code hops} 는 화면부터 테이블까지 노드 id. */
  public record Path(String screen, String table, String access, List<String> hops) {}

  /** 테이블 → 화면 한 쌍. */
  public record Impact(String table, String screen) {}

  public static ExpectedSet load(java.nio.file.Path dir) throws IOException {
    List<Node> nodes = new ArrayList<>();
    for (String[] r : rows(dir.resolve("nodes.tsv"))) {
      nodes.add(new Node(r[0], NodeKind.valueOf(r[1]), r[2], Integer.parseInt(r[3])));
    }
    List<Edge> edges = new ArrayList<>();
    for (String[] r : rows(dir.resolve("edges.tsv"))) {
      edges.add(
          new Edge(
              r[0],
              EdgeKind.valueOf(r[1]),
              r[2],
              r[3],
              Integer.parseInt(r[4]),
              r.length > 6 ? r[6] : ""));
    }
    List<NotEdge> notEdges = new ArrayList<>();
    for (String[] r : rows(dir.resolve("not-edges.tsv"))) {
      // not-edges.tsv 에는 노드 함정(종류 칸이 NodeKind)도 섞일 수 있다 — 엣지 종류만 읽는다.
      if (Arrays.stream(EdgeKind.values()).anyMatch(k -> k.name().equals(r[1]))) {
        notEdges.add(new NotEdge(r[0], EdgeKind.valueOf(r[1]), r[2], r.length > 3 ? r[3] : ""));
      }
    }
    List<Path> paths = new ArrayList<>();
    for (String[] r : rows(dir.resolve("paths.tsv"))) {
      paths.add(new Path(r[0], r[1], r[2], List.of(r[3].split("\\s*>\\s*"))));
    }
    return new ExpectedSet(
        List.copyOf(nodes),
        List.copyOf(edges),
        List.copyOf(notEdges),
        List.copyOf(paths),
        impacts(dir.resolve("impact.tsv")),
        impacts(dir.resolve("not-impact.tsv")),
        changes(dir.resolve("change-impact.tsv")),
        patternDefs(dir.resolve("pattern-defs.tsv")),
        patternRows(dir.resolve("patterns.tsv")),
        stackRows(dir.resolve("stack.tsv")),
        orderPairs(dir.resolve("difficulty-order.tsv")));
  }

  private static List<OrderPair> orderPairs(java.nio.file.Path file) throws IOException {
    List<OrderPair> out = new ArrayList<>();
    for (String[] r : rows(file)) {
      out.add(new OrderPair(r[0], r[1], r.length > 2 ? r[2] : ""));
    }
    return List.copyOf(out);
  }

  private static List<ChangeRow> changes(java.nio.file.Path file) throws IOException {
    List<ChangeRow> out = new ArrayList<>();
    for (String[] r : rows(file)) {
      out.add(new ChangeRow(r[0], r[1], r[2], r[3], r[4], r[5].equals("Y")));
    }
    return List.copyOf(out);
  }

  private static Map<String, List<String>> patternDefs(java.nio.file.Path file) throws IOException {
    Map<String, List<String>> out = new LinkedHashMap<>();
    for (String[] r : rows(file)) {
      out.put(r[0], List.of(r[2].trim().split("\\s*>\\s*")));
    }
    return Map.copyOf(out);
  }

  private static List<PatternRow> patternRows(java.nio.file.Path file) throws IOException {
    List<PatternRow> out = new ArrayList<>();
    for (String[] r : rows(file)) {
      out.add(new PatternRow(r[0], r[1], r[2], r[3].equals("Y"), r.length > 4 ? r[4] : ""));
    }
    return List.copyOf(out);
  }

  private static List<StackRow> stackRows(java.nio.file.Path file) throws IOException {
    List<StackRow> out = new ArrayList<>();
    for (String[] r : rows(file)) {
      out.add(new StackRow(r[0], r[1], r[2], r[3], Integer.parseInt(r[4])));
    }
    return List.copyOf(out);
  }

  private static List<Impact> impacts(java.nio.file.Path file) throws IOException {
    List<Impact> out = new ArrayList<>();
    for (String[] r : rows(file)) {
      out.add(new Impact(r[0], r[1]));
    }
    return List.copyOf(out);
  }

  private static List<String[]> rows(java.nio.file.Path file) throws IOException {
    List<String[]> out = new ArrayList<>();
    if (!Files.exists(file)) {
      return out;
    }
    boolean header = true;
    for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
      if (line.isBlank() || line.startsWith("#")) {
        continue;
      }
      if (header) {
        header = false;
        continue;
      }
      out.add(line.split("\t", -1));
    }
    return out;
  }
}
