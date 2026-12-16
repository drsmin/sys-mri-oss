package io.github.drsmin.sysmri.app.cli;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.MalformedInputException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 영어 판 훑기(D-151): 벤치마크에 글 출력 명령을 {@code --lang en} 으로 돌려, 원문(벤치마크 파일)에 없는 한글 낱말이 하나도 없어야 한다. 새 문장을
 * 사전(core text/en/*.txt)에 안 넣고 찍으면 여기서 걸린다. 일부러 한국어로 두는 것(MCP·요지·--json 기계 판독)은 돌리지 않는다.
 */
class EnglishSweepTest {

  private static final Path BENCH = Path.of("..", "benchmark").normalize();
  private static final Pattern HANGUL = Pattern.compile("[가-힣]+");

  @TempDir static Path dir;
  private static Set<String> source;
  private static String db;

  @BeforeAll
  static void analyze() throws IOException {
    source = new HashSet<>();
    try (Stream<Path> files = Files.walk(BENCH)) {
      for (Path f : files.filter(Files::isRegularFile).toList()) {
        try {
          words(Files.readString(f, StandardCharsets.UTF_8), source);
        } catch (MalformedInputException e) {
          // 글 파일이 아니다
        }
      }
    }
    db = dir.resolve("b.db").toString();
    CliHarness h = CliHarness.withInput("");
    assertThat(h.run("analyze", BENCH.toString(), "--out", db)).as(h.err()).isZero();
  }

  private static void words(String text, Set<String> into) {
    Matcher m = HANGUL.matcher(text);
    while (m.find()) {
      into.add(m.group());
    }
  }

  /** 명령 → 원문에 없는 한글 낱말이 든 줄(처음 몇 줄). */
  private static List<String> leaks(String text) {
    List<String> out = new ArrayList<>();
    for (String line : text.split("\n")) {
      Set<String> w = new TreeSet<>();
      words(line, w);
      w.removeAll(source);
      if (!w.isEmpty()) {
        out.add(w + " ← " + (line.length() > 160 ? line.substring(0, 160) : line));
      }
    }
    return out.size() > 5 ? out.subList(0, 5) : out;
  }

  private static String run(List<String> argv) throws IOException {
    CliHarness h = CliHarness.withInput("");
    List<String> a = new ArrayList<>(argv);
    a.addAll(List.of("--lang", "en"));
    h.run(a.toArray(String[]::new));
    StringBuilder b = new StringBuilder(h.out()).append('\n').append(h.err());
    int out = argv.indexOf("--out");
    if (out >= 0 && argv.get(out + 1).endsWith(".md")) {
      b.append('\n').append(Files.readString(Path.of(argv.get(out + 1))));
    }
    return b.toString();
  }

  @Test
  void 글_출력_명령은_원문_값_말고_한글이_없다() throws IOException {
    String tr = "ria:/screens/TR/TR0201.xml";
    String vuln =
        BENCH.resolve("vuln-sample").resolve("sysmri-vuln-sample.tsv").toAbsolutePath().toString();
    Map<String, List<String>> cmds = new LinkedHashMap<>();
    for (String c :
        List.of(
            "sast",
            "privacy",
            "batch",
            "infra",
            "quality",
            "size",
            "sql-tuning",
            "agent-tuning",
            "difficulty",
            "review-queue",
            "patterns",
            "crud-matrix")) {
      cmds.put(c, List.of(c, "--db", db));
    }
    cmds.put("stack", List.of("stack", "--db", db, "--vuln", vuln));
    cmds.put("vulns", List.of("vulns", "--db", db, "--vuln", vuln));
    cmds.put("transaction", List.of("transaction", tr, "--db", db));
    cmds.put("trace", List.of("trace", tr, "--db", db));
    cmds.put("impact", List.of("impact", "table:TB_ACCOUNT", "--db", db));
    cmds.put("change-impact", List.of("change-impact", tr, "--db", db));
    cmds.put(
        "impact-report",
        List.of("impact-report", tr, "--db", db, "--out", dir.resolve("ir.md").toString()));
    cmds.put(
        "fix-plan",
        List.of(
            "fix-plan",
            "--db",
            db,
            "--root",
            BENCH.toString(),
            "--out",
            dir.resolve("fp.md").toString()));
    cmds.put(
        "mri-report", List.of("mri-report", "--db", db, "--out", dir.resolve("r.md").toString()));
    cmds.put("error", List.of("sast", "--db", dir.resolve("none.db").toString()));
    cmds.put("bad-level", List.of("sast", "--db", db, "--level", "zz"));
    Map<String, List<String>> found = new LinkedHashMap<>();
    for (Map.Entry<String, List<String>> c : cmds.entrySet()) {
      List<String> l = leaks(run(c.getValue()));
      if (!l.isEmpty()) {
        found.put(c.getKey(), l);
      }
    }
    assertThat(found).as("사전에 없는 한글 — core text/en/*.txt 에 더한다").isEmpty();
  }
}
