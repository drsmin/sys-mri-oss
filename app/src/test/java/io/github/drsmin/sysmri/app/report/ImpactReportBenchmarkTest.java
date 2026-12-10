package io.github.drsmin.sysmri.app.report;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import io.github.drsmin.sysmri.core.analysis.ProjectAnalyzer;
import io.github.drsmin.sysmri.core.bench.ExpectedSet;
import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.pattern.Classification;
import io.github.drsmin.sysmri.core.pattern.PatternClassifier;
import io.github.drsmin.sysmri.core.pattern.PatternRules;
import io.github.drsmin.sysmri.core.query.ChangeImpact;
import io.github.drsmin.sysmri.core.query.GraphQuery;
import io.github.drsmin.sysmri.core.query.QueryOptions;
import io.github.drsmin.sysmri.core.report.ChangeRequest;
import io.github.drsmin.sysmri.core.report.ChangeRequests;
import io.github.drsmin.sysmri.core.report.GitDiff;
import io.github.drsmin.sysmri.core.report.ImpactReport;
import io.github.drsmin.sysmri.core.report.ImpactReports;
import io.github.drsmin.sysmri.core.report.ReportSheets;
import io.github.drsmin.sysmri.core.report.SheetWriters;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import java.util.zip.ZipInputStream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 변경 영향도 리포트(FR-100~103, AC-14): 정답셋 {@code change-impact.tsv} 의 시나리오를 ① 변경요청 목록 ② 실제 Git 커밋 diff 두
 * 입력으로 넣어 리포트가 Y 를 모두 담고(CRUD 까지) N 을 담지 않는지 본다. 리포트는 core 변경 영향 질의 위에 얹은 것이라 ①은 AC-14 와 같은 답이어야
 * 한다.
 */
class ImpactReportBenchmarkTest {

  private static final Path BENCH = Path.of("..", "benchmark").normalize();
  private static CodeGraph graph;
  private static GraphQuery query;
  private static Classification patterns;
  private static List<ExpectedSet.ChangeRow> expected;

  @BeforeAll
  static void load() throws IOException {
    graph = ProjectAnalyzer.installed().analyze(BENCH).graph();
    query = new GraphQuery(graph);
    PatternRules rules =
        PatternRules.load(ImpactReportBenchmarkTest.class.getClassLoader(), List.of());
    patterns = new PatternClassifier(query, rules).classifyAll();
    expected = ExpectedSet.load(BENCH.resolve("expected")).changeImpact();
  }

  private static ImpactReport report(GraphQuery q, Classification c, List<ChangeRequest> reqs) {
    return new ImpactReports(q, c).build(reqs, QueryOptions.DEFAULT.withLimit(10_000), Map.of());
  }

  @Test
  void 변경요청_목록으로_모든_시나리오가_정답셋과_맞는다() {
    Map<String, List<ExpectedSet.ChangeRow>> byScenario = scenarios();
    List<String> problems = new ArrayList<>();
    int checked = 0;
    for (List<ExpectedSet.ChangeRow> rows : byScenario.values()) {
      List<ChangeRequest> reqs =
          new ChangeRequests(graph).resolveAll(List.of(rows.get(0).change()));
      assertThat(reqs.get(0).resolved()).as(rows.get(0).change()).isTrue();
      problems.addAll(score(report(query, patterns, reqs), rows));
      checked += rows.size();
    }
    assertThat(problems).as("AC-14 정답 " + checked + "줄").isEmpty();
  }

  @Test
  void URL_과_거래코드_입력도_푼다() {
    ImpactReport byUrl =
        report(
            query, patterns, new ChangeRequests(graph).resolveAll(List.of("url:/account/list.do")));
    assertThat(ids(byUrl.impact().screens())).contains("jsp:/WEB-INF/jsp/account/accountList.jsp");
    ImpactReport byTx =
        report(query, patterns, new ChangeRequests(graph).resolveAll(List.of("tx:AC0101")));
    assertThat(ids(byTx.impact().screens()))
        .contains(
            "jsp:/WEB-INF/jsp/account/accountList.jsp",
            "jsp:/WEB-INF/jsp/main/mainWidget.jsp",
            "ria:/screens/TR/TR0201.xml")
        .doesNotContain("jsp:/WEB-INF/jsp/account/balance.jsp");
    ImpactReport shorthand =
        report(
            query,
            patterns,
            new ChangeRequests(graph).resolveAll(List.of("StandardFeePolicy#calculate")));
    assertThat(ids(shorthand.impact().screens())).containsExactly("ria:/screens/TR/TR0201.xml");
  }

  @Test
  void 못_푼_요청은_경고로_남고_나머지는_계산한다() {
    ImpactReport r =
        report(
            query,
            patterns,
            new ChangeRequests(graph).resolveAll(List.of("url:/nowhere.do", "tx:AC0103")));
    assertThat(r.unresolved()).extracting(ChangeRequest::spec).containsExactly("url:/nowhere.do");
    assertThat(r.warnings()).anyMatch(w -> w.startsWith("추적 불가: url:/nowhere.do"));
    assertThat(ids(r.impact().screens())).containsExactly("jsp:/WEB-INF/jsp/account/balance.jsp");
  }

  @Test
  void 테스트_대상은_위험도_순이고_구성이_보인다() {
    ImpactReport r =
        report(
            query,
            patterns,
            new ChangeRequests(graph).resolveAll(List.of("column:TB_ACCOUNT.BALANCE")));
    List<ImpactReport.TestTarget> t = r.tests();
    assertThat(t).isNotEmpty();
    for (int i = 1; i < t.size(); i++) {
      assertThat(t.get(i - 1).risk()).isGreaterThanOrEqualTo(t.get(i).risk());
    }
    ImpactReport.TestTarget tr =
        t.stream().filter(x -> x.id().equals("TR0201")).findFirst().orElseThrow();
    assertThat(tr.factors()).anyMatch(f -> f.startsWith("데이터 변경 RU"));
    assertThat(tr.scenarios()).anyMatch(s -> s.contains("TR0201") && s.contains("TB_ACCOUNT"));
    ImpactReport.TestTarget acc =
        t.stream().filter(x -> x.id().equals("BNKACC0102")).findFirst().orElseThrow();
    assertThat(acc.factors()).anyMatch(f -> f.startsWith("외부 연동 MCI tcp/ACC0102"));
    assertThat(r.transactions())
        .filteredOn(x -> x.item().id().equals("BNKACC0102"))
        .first()
        .satisfies(x -> assertThat(x.mci()).isEqualTo("tcp/ACC0102"));
  }

  @Test
  void Git_커밋_diff_로도_정답셋과_맞는다(@TempDir Path tmp) throws Exception {
    assumeTrue(gitAvailable(), "git 이 없다");
    Path repo = tmp.resolve("repo");
    Path root = repo.resolve("benchmark");
    copy(BENCH, root);
    git(repo, "init", "-q");
    git(repo, "add", "-A");
    git(repo, "commit", "-q", "-m", "base");
    Map<String, String> commits = new LinkedHashMap<>();
    commits.put("base", head(repo));
    edit(
        root.resolve(
            "bank-core/src/main/java/com/bank/account/service/impl/AccountServiceImpl.java"),
        "param.put(\"custNo\", custNo.trim());",
        "param.put(\"custNo\", custNo.strip());");
    commits.put("C2", commit(repo, "C2"));
    edit(
        root.resolve("bank-core/src/main/resources/mci/layout/ACC0102.xml"),
        "<field name=\"acctNm\"  length=\"50\"",
        "<field name=\"acctNm\"  length=\"60\"");
    commits.put("C3", commit(repo, "C3"));
    edit(
        root.resolve("bank-core/src/main/java/com/bank/transfer/fee/StandardFeePolicy.java"),
        "return 0L;",
        "return 100L;");
    commits.put("C5", commit(repo, "C5"));
    CodeGraph head = ProjectAnalyzer.installed().analyze(root).graph();
    GraphQuery q = new GraphQuery(head);
    Map<String, List<ExpectedSet.ChangeRow>> byScenario = scenarios();
    List<String> problems = new ArrayList<>();
    List<String> order = new ArrayList<>(commits.values());
    List<String> names = new ArrayList<>(commits.keySet());
    for (int i = 1; i < order.size(); i++) {
      String diff = GitDiff.run(repo, order.get(i - 1), order.get(i));
      List<ChangeRequest> reqs = GitDiff.toRequests(head, GitDiff.parse(diff));
      assertThat(reqs).hasSize(1).allMatch(ChangeRequest::resolved);
      ImpactReport r = report(q, null, reqs);
      String scenario = names.get(i);
      List<ExpectedSet.ChangeRow> rows =
          byScenario.entrySet().stream()
              .filter(e -> e.getKey().startsWith(scenario + "\t"))
              .findFirst()
              .orElseThrow()
              .getValue();
      problems.addAll(score(r, rows));
    }
    assertThat(problems).isEmpty();
    String all = GitDiff.run(repo, commits.get("base"), commits.get("C5"));
    assertThat(GitDiff.toRequests(head, GitDiff.parse(all))).hasSize(3);
  }

  @Test
  void 내보내기_세_형식이_같은_표를_쓴다() throws IOException {
    ImpactReport r =
        report(
            query,
            patterns,
            new ChangeRequests(graph)
                .resolveAll(
                    List.of(
                        "column:TB_ACCOUNT.BALANCE",
                        "file:bank-core/src/main/resources/mci/layout/ACC0102.xml")));
    var sheets = ReportSheets.of(r);
    String md = SheetWriters.markdown("변경 영향도 리포트", sheets);
    assertThat(md)
        .contains("## 테스트 대상", "## 영향 화면 (5)", "| TR0201 |", "AccountOpenController#open")
        // CRUD 글자마다 그 글자를 만든 SQL(D-087)
        .contains("| CRUD 근거 |", "U: account.updateBalance");
    String html = SheetWriters.html("변경 영향도 리포트", sheets);
    assertThat(html)
        .startsWith("<!doctype html>")
        .contains("<h2>테스트 대상</h2>", "class=\"risk high\"");
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    SheetWriters.xlsx(sheets, out);
    List<String> entries = new ArrayList<>();
    String sheet3 = "";
    try (ZipInputStream z = new ZipInputStream(new ByteArrayInputStream(out.toByteArray()))) {
      for (var e = z.getNextEntry(); e != null; e = z.getNextEntry()) {
        entries.add(e.getName());
        if (e.getName().equals("xl/worksheets/sheet3.xml")) {
          sheet3 = new String(z.readAllBytes(), StandardCharsets.UTF_8);
        }
      }
    }
    assertThat(entries)
        .contains(
            "[Content_Types].xml",
            "xl/workbook.xml",
            "xl/worksheets/sheet" + sheets.size() + ".xml");
    assertThat(sheet3).contains("TR0201").contains("<pane ySplit=\"1\"");
    ByteArrayOutputStream again = new ByteArrayOutputStream();
    SheetWriters.xlsx(ReportSheets.of(report(query, patterns, r.requests())), again);
    assertThat(again.toByteArray()).as("같은 입력 → 같은 파일").isEqualTo(out.toByteArray());
  }

  // ---- 채점 ----

  private static Map<String, List<ExpectedSet.ChangeRow>> scenarios() {
    Map<String, List<ExpectedSet.ChangeRow>> by = new LinkedHashMap<>();
    expected.forEach(
        r -> by.computeIfAbsent(r.scenario() + "\t" + r.change(), k -> new ArrayList<>()).add(r));
    return by;
  }

  static List<String> score(ImpactReport r, List<ExpectedSet.ChangeRow> rows) {
    Map<String, ChangeImpact.Item> got = new HashMap<>();
    r.impact().screens().forEach(i -> got.put("SCREEN " + i.id(), i));
    r.impact().transactions().forEach(i -> got.put("TXCODE " + i.id(), i));
    r.impact().tables().forEach(i -> got.put("TABLE " + i.id(), i));
    r.impact().code().forEach(i -> got.put("CODE " + i.id(), i));
    List<String> out = new ArrayList<>();
    for (ExpectedSet.ChangeRow row : rows) {
      String key = row.kind() + " " + row.id();
      ChangeImpact.Item hit = got.get(key);
      String label = row.scenario() + " " + key;
      if (row.affected() && hit == null) {
        out.add("빠짐: " + label);
      } else if (!row.affected() && hit != null) {
        out.add("오탐: " + label);
      } else if (row.affected() && !row.crud().equals("-") && !row.crud().equals(hit.crud())) {
        out.add("CRUD 다름: " + label + " 기대 " + row.crud() + " 실제 " + hit.crud());
      }
    }
    return out;
  }

  private static List<String> ids(List<ChangeImpact.Item> items) {
    return items.stream().map(ChangeImpact.Item::id).toList();
  }

  // ---- git ----

  private static boolean gitAvailable() {
    try {
      return new ProcessBuilder("git", "--version").start().waitFor() == 0;
    } catch (IOException | InterruptedException e) {
      return false;
    }
  }

  private static String git(Path repo, String... args) throws IOException, InterruptedException {
    List<String> cmd =
        new ArrayList<>(
            List.of(
                "git",
                "-C",
                repo.toString(),
                "-c",
                "user.name=t",
                "-c",
                "user.email=t@example.invalid",
                "-c",
                "commit.gpgsign=false"));
    cmd.addAll(List.of(args));
    Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
    String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
    assertThat(p.waitFor()).as(String.join(" ", args) + "\n" + out).isZero();
    return out.strip();
  }

  private static String head(Path repo) throws IOException, InterruptedException {
    return git(repo, "rev-parse", "HEAD");
  }

  private static String commit(Path repo, String msg) throws IOException, InterruptedException {
    git(repo, "commit", "-q", "-am", msg);
    return head(repo);
  }

  private static void edit(Path file, String from, String to) throws IOException {
    String s = Files.readString(file, StandardCharsets.UTF_8);
    assertThat(s).contains(from);
    Files.writeString(file, s.replace(from, to), StandardCharsets.UTF_8);
  }

  private static void copy(Path from, Path to) throws IOException {
    try (Stream<Path> walk = Files.walk(from)) {
      for (Path p : (Iterable<Path>) walk::iterator) {
        Path dest = to.resolve(from.relativize(p).toString());
        if (Files.isDirectory(p)) {
          Files.createDirectories(dest);
        } else {
          Files.copy(p, dest);
        }
      }
    }
  }
}
