package io.github.drsmin.sysmri.app.cli;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.drsmin.sysmri.mcp.Json;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * {@code sysmri fix-plan}(D-125): 벤치 은행 앱으로 지시서(md + json)를 만들고, 원문 사본을 고친 뒤 {@code --prev} 로
 * 해소·남음(줄 밀림)·새로를 가린다.
 */
class FixPlanCommandTest {

  @TempDir Path tmp;

  @SuppressWarnings("unchecked")
  private static List<Map<String, Object>> list(Object o) {
    return (List<Map<String, Object>>) o;
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> json(Path p) throws IOException {
    return (Map<String, Object>) Json.parse(Files.readString(p, StandardCharsets.UTF_8));
  }

  private static String idOf(Map<String, Object> plan, String rule, String file) {
    return list(plan.get("tasks")).stream()
        .filter(t -> t.get("rule").equals(rule) && t.get("path").toString().endsWith(file))
        .map(t -> t.get("id").toString())
        .findFirst()
        .orElseThrow();
  }

  @Test
  void 지시서를_만들고_고친_뒤_다시_돌리면_해소_남음_새로를_가린다() throws IOException {
    Path src = tmp.resolve("bench");
    copy(Path.of("../benchmark"), src);
    Path md = tmp.resolve("plan.md");
    CliHarness h = CliHarness.withInput("");
    assertThat(h.run("fix-plan", "--src", src.toString(), "--out", md.toString()))
        .as(h.err())
        .isZero();
    String text = Files.readString(md, StandardCharsets.UTF_8);
    assertThat(text)
        .startsWith("---\nformat: sysmri-fix-plan/1\n")
        .contains("## 0. 작업 규칙", "## 2. 작업 카드", "**찾을 줄**", "비밀값 소견이라 싣지 않는다")
        .contains("ObjectInputStream in = new ObjectInputStream(conn.getInputStream());");
    assertThat(h.err()).contains("고칠 일 ", "plan.json");
    Map<String, Object> before = json(tmp.resolve("plan.json"));
    assertThat(before.get("format")).isEqualTo("sysmri-fix-plan/1");
    String secret = idOf(before, "secret.hardcoded", "jdbc.properties");
    String tx = idOf(before, "deserialize", "TxClient.java");
    Map<String, Object> first = list(before.get("tasks")).get(0);
    assertThat(first.get("level")).isEqualTo("높음");
    assertThat(((Map<?, ?>) first.get("verify")).get("cli").toString()).contains("--json");

    // 에이전트가 한 일 흉내: 비밀값을 환경 변수로, TxClient 는 머리 주석만 늘려 줄을 민다, 새 파일로 새 소견
    Path props = src.resolve("bank-core/src/main/resources/config/jdbc.properties");
    Files.writeString(
        props,
        Files.readString(props, StandardCharsets.UTF_8)
            .replaceAll("(?m)^jdbc\\.password=.*$", "jdbc.password=\\${JDBC_PASSWORD}"),
        StandardCharsets.UTF_8);
    Path txFile =
        src.resolve("bank-channel/src/main/java/com/bank/channel/common/tx/TxClient.java");
    String txText = Files.readString(txFile, StandardCharsets.UTF_8);
    Files.writeString(txFile, "// 줄 밀기\n// 줄 밀기\n" + txText, StandardCharsets.UTF_8);
    Files.writeString(
        txFile.resolveSibling("TxClient2.java"),
        txText.replace("class TxClient", "class TxClient2").replace("TxClient(", "TxClient2("),
        StandardCharsets.UTF_8);

    Path md2 = tmp.resolve("after.md");
    CliHarness h2 = CliHarness.withInput("");
    int rc =
        h2.run(
            "fix-plan",
            "--src",
            src.toString(),
            "--prev",
            tmp.resolve("plan.json").toString(),
            "--out",
            md2.toString(),
            "--fail-on-new");
    assertThat(rc).as(h2.err()).isEqualTo(FixPlanCommand.NEW_EXIT);
    Map<String, Object> after = json(tmp.resolve("after.json"));
    assertThat(list(after.get("resolved"))).extracting(r -> r.get("id")).contains(secret);
    Map<String, Object> txTask =
        list(after.get("tasks")).stream()
            .filter(t -> t.get("id").equals(tx))
            .findFirst()
            .orElseThrow();
    assertThat(txTask).containsEntry("status", "open");
    assertThat(((Number) txTask.get("line")).intValue())
        .isEqualTo(
            ((Number)
                        list(before.get("tasks")).stream()
                            .filter(t -> t.get("id").equals(tx))
                            .findFirst()
                            .orElseThrow()
                            .get("line"))
                    .intValue()
                + 2);
    assertThat(list(after.get("tasks")))
        .anyMatch(
            t ->
                "new".equals(t.get("status"))
                    && t.get("path").toString().endsWith("TxClient2.java"));
    assertThat(Files.readString(md2, StandardCharsets.UTF_8))
        .contains("## 4. 지난 판 대비", "[새로]", "[남음]", "| `" + secret + "`");
    assertThat(h2.err()).contains("해소 ", "새로 ");
  }

  @Test
  void 분야_중요도로_거르고_표준_출력과_잘못된_입력을_다룬다() throws IOException {
    CliHarness h = CliHarness.withInput("");
    assertThat(
            h.run(
                "fix-plan",
                "--src",
                "../benchmark",
                "--area",
                "sast",
                "--level",
                "높음",
                "--cards",
                "1"))
        .as(h.err())
        .isZero();
    assertThat(h.out()).contains("filter_area: \"sast\"", "## 1. 작업 목록 (3건)", "나머지 2건은 카드를 줄였다");
    assertThat(CliHarness.withInput("").run("fix-plan", "--src", "../benchmark", "--area", "nope"))
        .isEqualTo(2);
    Path bad = tmp.resolve("bad.json");
    Files.writeString(bad, "{\"format\":\"x\"}");
    CliHarness b = CliHarness.withInput("");
    assertThat(b.run("fix-plan", "--src", "../benchmark", "--prev", bad.toString())).isEqualTo(2);
    assertThat(b.err()).contains("sysmri-fix-plan/1");
  }

  @Test
  @SuppressWarnings("unchecked")
  void 다시_돌릴_때_지난_판의_거르기를_따르고_판단_파일로_오탐을_내린다() throws IOException {
    Path md = tmp.resolve("sast.md");
    assertThat(
            CliHarness.withInput("")
                .run("fix-plan", "--src", "../benchmark", "--area", "sast", "--out", md.toString()))
        .isZero();
    String text = Files.readString(md, StandardCharsets.UTF_8);
    assertThat(text)
        .contains(
            "**대상 판: Java 1.6",
            "--area sast --decisions decisions.txt --prev sast.json --out sast.r2.md")
        .contains("round: \"1\"");
    Map<String, Object> plan = json(tmp.resolve("sast.json"));
    StringBuilder report = new StringBuilder("# 에이전트 보고\n");
    list(plan.get("tasks")).stream()
        .filter(t -> t.get("rule").equals("xxe"))
        .forEach(t -> report.append("- `").append(t.get("id")).append("`: 오탐 — 번들 XML 만 읽는다\n"));
    Path decisions = tmp.resolve("decisions.txt");
    Files.writeString(decisions, report.toString(), StandardCharsets.UTF_8);

    Path next = tmp.resolve("sast.r2.md");
    CliHarness h = CliHarness.withInput("");
    int rc =
        h.run(
            "fix-plan",
            "--src",
            "../benchmark",
            "--prev",
            tmp.resolve("sast.json").toString(),
            "--decisions",
            decisions.toString(),
            "--out",
            next.toString(),
            "--fail-on-new");
    assertThat(rc).as(h.err()).isZero();
    Map<String, Object> after = json(tmp.resolve("sast.r2.json"));
    assertThat(after.get("filter").toString()).contains("area=sast");
    assertThat((Map<String, Object>) after.get("summary"))
        .containsEntry("total", 7L)
        .containsEntry("open", 3L)
        .containsEntry("decided", 4L);
    assertThat(Files.readString(next, StandardCharsets.UTF_8))
        .contains("## 1. 작업 목록 (3건)", "### 판단 끝난 소견 (4건", "번들 XML 만 읽는다", "--out sast.r3.md");
  }

  private static void copy(Path from, Path to) throws IOException {
    try (Stream<Path> s = Files.walk(from)) {
      for (Path p : (Iterable<Path>) s::iterator) {
        Path d = to.resolve(from.relativize(p).toString());
        if (Files.isDirectory(p)) {
          Files.createDirectories(d);
        } else {
          Files.copy(p, d);
        }
      }
    }
  }
}
