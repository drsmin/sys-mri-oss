package io.github.drsmin.sysmri.lang.java;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.drsmin.sysmri.core.model.EdgeKind;
import io.github.drsmin.sysmri.core.model.NodeKind;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * 벤치마크 앱(benchmark/)과 정답셋(benchmark/expected/)이 서로 맞는지 검사한다. 분석기 정확도 테스트(AC-1~3)의 전제라서 분석기보다 먼저 있다.
 */
class BenchmarkFixtureTest {

  private static final Path ROOT = Path.of("..", "benchmark").normalize();
  private static final Path EXPECTED = ROOT.resolve("expected");

  /** Java 7 이후 문법. 벤치마크는 1.6 문법만 쓴다(NFR-08). */
  private static final Map<String, Pattern> FORBIDDEN =
      Map.of(
          "다이아몬드 <>", Pattern.compile("new\\s+\\w+(\\.\\w+)*\\s*<>"),
          "람다 ->", Pattern.compile("\\)\\s*->|\\w\\s*->"),
          "try-with-resources", Pattern.compile("\\btry\\s*\\("),
          "멀티 catch", Pattern.compile("catch\\s*\\([^)]*\\|"),
          "메서드 참조 ::", Pattern.compile("\\w::\\w"),
          "java.nio.file", Pattern.compile("java\\.nio\\.file"),
          "숫자 밑줄", Pattern.compile("\\b\\d+_\\d+"),
          "var", Pattern.compile("\\bvar\\s+\\w+\\s*="));

  @Test
  void 벤치마크_Java_소스는_1_6_문법만_쓴다() throws IOException {
    List<String> violations = new ArrayList<>();
    try (Stream<Path> files = Files.walk(ROOT)) {
      for (Path file : files.filter(p -> p.toString().endsWith(".java")).toList()) {
        List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
        for (int i = 0; i < lines.size(); i++) {
          String code = stripComment(lines.get(i));
          for (Map.Entry<String, Pattern> rule : FORBIDDEN.entrySet()) {
            if (rule.getValue().matcher(code).find()) {
              violations.add(ROOT.relativize(file) + ":" + (i + 1) + " " + rule.getKey());
            }
          }
        }
      }
    }
    assertThat(violations).isEmpty();
  }

  @Test
  void 노드의_선언_위치에_snippet_이_있다() throws IOException {
    for (List<String> row : rows("nodes.tsv")) {
      assertThat(NodeKind.valueOf(row.get(1))).isNotNull();
      assertSnippetAt(row.get(2), Integer.parseInt(row.get(3)), row.get(4), row.get(0));
    }
  }

  @Test
  void 엣지는_알려진_노드를_잇고_근거_위치에_snippet_이_있다() throws IOException {
    Set<String> nodes = nodeIds();
    for (List<String> row : rows("edges.tsv")) {
      assertThat(nodes).as("from").contains(row.get(0));
      assertThat(nodes).as("to").contains(row.get(2));
      assertThat(EdgeKind.valueOf(row.get(1))).isNotNull();
      assertSnippetAt(row.get(3), Integer.parseInt(row.get(4)), row.get(5), row.toString());
    }
  }

  @Test
  void 오탐_목록은_정답_엣지와_겹치지_않는다() throws IOException {
    Set<String> edges = edgeKeys();
    for (List<String> row : rows("not-edges.tsv")) {
      assertThat(EdgeKind.valueOf(row.get(1))).isNotNull();
      assertThat(edges).doesNotContain(row.get(0) + " " + row.get(1) + " " + row.get(2));
    }
  }

  @Test
  void 경로는_화면에서_테이블까지_정답_엣지로만_이어진다() throws IOException {
    Map<String, String> kinds = nodeKinds();
    Map<String, String> edgeKind = new HashMap<>();
    for (List<String> row : rows("edges.tsv")) {
      edgeKind.put(row.get(0) + " > " + row.get(2), row.get(1));
    }
    for (List<String> row : rows("paths.tsv")) {
      List<String> hops = List.of(row.get(3).split(" > "));
      assertThat(hops.get(0)).isEqualTo(row.get(0));
      assertThat(hops.get(hops.size() - 1)).isEqualTo(row.get(1));
      assertThat(kinds.get(row.get(0))).isEqualTo("ENTRYPOINT");
      assertThat(kinds.get(row.get(1))).isEqualTo("TABLE");
      for (int i = 0; i + 1 < hops.size(); i++) {
        assertThat(edgeKind).as(row.get(3)).containsKey(hops.get(i) + " > " + hops.get(i + 1));
      }
      String last = hops.get(hops.size() - 2) + " > " + hops.get(hops.size() - 1);
      assertThat(edgeKind.get(last)).isEqualTo(row.get(2));
    }
  }

  @Test
  void 영향도는_경로에서_유도한_것과_같다() throws IOException {
    Set<String> fromPaths =
        rows("paths.tsv").stream()
            .map(r -> r.get(1) + " " + r.get(0))
            .collect(Collectors.toCollection(TreeSet::new));
    Set<String> impact =
        rows("impact.tsv").stream()
            .map(r -> r.get(0) + " " + r.get(1))
            .collect(Collectors.toCollection(TreeSet::new));
    assertThat(impact).isEqualTo(fromPaths);
  }

  @Test
  void 영향도_오탐_목록은_정답_영향도와_겹치지_않는다() throws IOException {
    Set<String> impact =
        rows("impact.tsv").stream().map(r -> r.get(0) + " " + r.get(1)).collect(Collectors.toSet());
    Set<String> nodes = nodeIds();
    for (List<String> row : rows("not-impact.tsv")) {
      assertThat(nodes).contains(row.get(0), row.get(1));
      assertThat(impact).doesNotContain(row.get(0) + " " + row.get(1));
    }
  }

  @Test
  void 모든_진입점에_기대_패턴이_있고_비정형은_검토_대기열에_간다() throws IOException {
    Set<String> defs =
        rows("pattern-defs.tsv").stream().map(r -> r.get(0)).collect(Collectors.toSet());
    Set<String> entries = new TreeSet<>();
    for (List<String> row : rows("patterns.tsv")) {
      entries.add(row.get(0));
      String match = row.get(2);
      assertThat(match).isIn("FULL", "PARTIAL", "NONE");
      assertThat(row.get(3)).as(row.get(0)).isEqualTo("FULL".equals(match) ? "N" : "Y");
      if ("NONE".equals(match)) {
        assertThat(row.get(1)).isEqualTo("-");
      } else {
        assertThat(defs).contains(row.get(1));
      }
    }
    Set<String> screens =
        nodeKinds().entrySet().stream()
            .filter(e -> "ENTRYPOINT".equals(e.getValue()))
            .map(Map.Entry::getKey)
            .collect(Collectors.toCollection(TreeSet::new));
    assertThat(entries).isEqualTo(screens);
  }

  @Test
  void 기술_스택_근거_위치에_snippet_이_있다() throws IOException {
    for (List<String> row : rows("stack.tsv")) {
      assertSnippetAt(row.get(3), Integer.parseInt(row.get(4)), row.get(5), row.get(1));
    }
  }

  @Test
  void 변경_영향_정답은_알려진_노드와_거래코드를_가리키고_메서드_변경은_경로와_맞다() throws IOException {
    Map<String, String> kinds = nodeKinds();
    String txCodes =
        Files.readString(ROOT.resolve("bank-core/src/main/resources/tx/tx-mapping.xml"))
            + Files.readString(ROOT.resolve("bank-core/src/main/resources/mci/mci-interface.xml"));
    Map<String, Set<String>> methodScreens = new HashMap<>();
    Set<String> seen = new HashSet<>();
    for (List<String> row : rows("change-impact.tsv")) {
      String change = row.get(1);
      String kind = row.get(2);
      String id = row.get(3);
      assertThat(seen.add(row.get(0) + " " + kind + " " + id)).as("중복 " + row).isTrue();
      assertThat(row.get(5)).isIn("Y", "N");
      switch (kind) {
        case "SCREEN" -> assertThat(kinds.get(id)).as(id).isEqualTo("ENTRYPOINT");
        case "TABLE" -> assertThat(kinds.get(id)).as(id).isEqualTo("TABLE");
        case "CODE" -> assertThat(kinds.get(id)).as(id).isEqualTo("FUNCTION");
        case "TXCODE" ->
            assertThat(txCodes).as(id).containsAnyOf("code=\"" + id + "\"", "id=\"" + id + "\"");
        default -> throw new AssertionError("알 수 없는 kind " + kind);
      }
      if (change.startsWith("file:")) {
        assertThat(ROOT.resolve(change.substring(5))).exists();
      }
      if (change.startsWith("method:") && "SCREEN".equals(kind) && "Y".equals(row.get(5))) {
        methodScreens.computeIfAbsent(change.substring(7), k -> new TreeSet<>()).add(id);
      }
    }
    for (Map.Entry<String, Set<String>> e : methodScreens.entrySet()) {
      assertThat(kinds).containsKey(e.getKey());
      Set<String> viaPaths =
          rows("paths.tsv").stream()
              .filter(r -> List.of(r.get(3).split(" > ")).contains(e.getKey()))
              .map(r -> r.get(0))
              .collect(Collectors.toCollection(TreeSet::new));
      assertThat(e.getValue()).as(e.getKey()).isEqualTo(viaPaths);
    }
  }

  @Test
  void 난이도_순서는_진입점끼리이고_순환이_없다() throws IOException {
    Map<String, String> kinds = nodeKinds();
    Map<String, Set<String>> harder = new HashMap<>();
    for (List<String> row : rows("difficulty-order.tsv")) {
      assertThat(kinds.get(row.get(0))).isEqualTo("ENTRYPOINT");
      assertThat(kinds.get(row.get(1))).isEqualTo("ENTRYPOINT");
      harder.computeIfAbsent(row.get(0), k -> new HashSet<>()).add(row.get(1));
    }
    for (String start : harder.keySet()) {
      assertThat(reachable(harder, start)).as(start).doesNotContain(start);
    }
  }

  private static Set<String> reachable(Map<String, Set<String>> graph, String start) {
    Set<String> seen = new HashSet<>();
    List<String> todo = new ArrayList<>(graph.getOrDefault(start, Set.of()));
    while (!todo.isEmpty()) {
      String n = todo.remove(todo.size() - 1);
      if (seen.add(n)) {
        todo.addAll(graph.getOrDefault(n, Set.of()));
      }
    }
    return seen;
  }

  private static void assertSnippetAt(String file, int line, String snippet, String what)
      throws IOException {
    List<String> lines = Files.readAllLines(ROOT.resolve(file), StandardCharsets.UTF_8);
    assertThat(line).as(what).isBetween(1, lines.size());
    assertThat(lines.get(line - 1)).as(what + " @ " + file + ":" + line).contains(snippet);
  }

  private static String stripComment(String line) {
    int idx = line.indexOf("//");
    String code = idx >= 0 ? line.substring(0, idx) : line;
    String trimmed = code.trim();
    return trimmed.startsWith("*") || trimmed.startsWith("/*") ? "" : code;
  }

  private static Set<String> nodeIds() throws IOException {
    return nodeKinds().keySet();
  }

  private static Map<String, String> nodeKinds() throws IOException {
    Map<String, String> kinds = new HashMap<>();
    for (List<String> row : rows("nodes.tsv")) {
      kinds.put(row.get(0), row.get(1));
    }
    return kinds;
  }

  private static Set<String> edgeKeys() throws IOException {
    return rows("edges.tsv").stream()
        .map(r -> r.get(0) + " " + r.get(1) + " " + r.get(2))
        .collect(Collectors.toSet());
  }

  /** 주석(#) 과 머리글 줄을 뺀 TSV 행. */
  private static List<List<String>> rows(String name) throws IOException {
    List<String> lines = Files.readAllLines(EXPECTED.resolve(name), StandardCharsets.UTF_8);
    return lines.stream()
        .filter(l -> !l.isBlank() && !l.startsWith("#"))
        .skip(1)
        .map(l -> List.of(l.split("\t", -1)))
        .toList();
  }
}
