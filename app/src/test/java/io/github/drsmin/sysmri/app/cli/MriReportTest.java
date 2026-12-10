package io.github.drsmin.sysmri.app.cli;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.drsmin.sysmri.core.difficulty.DifficultyResult;
import io.github.drsmin.sysmri.core.difficulty.DifficultyScorer;
import io.github.drsmin.sysmri.core.difficulty.DifficultyWeights;
import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.mri.MriFigure;
import io.github.drsmin.sysmri.core.mri.MriHtml;
import io.github.drsmin.sysmri.core.mri.MriInput;
import io.github.drsmin.sysmri.core.mri.MriReport;
import io.github.drsmin.sysmri.core.mri.MriReports;
import io.github.drsmin.sysmri.core.mri.MriSheets;
import io.github.drsmin.sysmri.core.mri.PdfRenderer;
import io.github.drsmin.sysmri.core.pattern.Classification;
import io.github.drsmin.sysmri.core.pattern.PatternClassifier;
import io.github.drsmin.sysmri.core.pattern.PatternRules;
import io.github.drsmin.sysmri.core.query.CrudMatrix;
import io.github.drsmin.sysmri.core.query.GraphQuery;
import io.github.drsmin.sysmri.core.report.Sheet;
import io.github.drsmin.sysmri.core.stack.EolTable;
import io.github.drsmin.sysmri.core.stack.TechStack;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import javax.xml.parsers.DocumentBuilderFactory;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.w3c.dom.Document;

/** 시스템 분석(MRI) 결과서(D-063): 벤치마크 앱으로 장·소견·단계 제안·형식을 본다. */
class MriReportTest {

  private static MriInput input;

  @BeforeAll
  static void analyze() throws IOException {
    CodeGraph g = CliHarness.benchmarkGraph();
    ClassLoader cl = MriReportTest.class.getClassLoader();
    GraphQuery q = new GraphQuery(g);
    Classification c = new PatternClassifier(q, PatternRules.load(cl, List.of())).classifyAll();
    TechStack s = TechStack.of(g, EolTable.load(cl, List.of()));
    DifficultyResult d = new DifficultyScorer(q, c, s, DifficultyWeights.defaults()).score();
    input =
        new MriInput(g, c, s, d, CrudMatrix.of(q, MriReports.CRUD_OPTIONS), Map.of("시스템", "가상은행"));
  }

  @Test
  void 장_아홉과_지표_소견을_규칙으로_만든다() {
    MriReport r = MriReports.build(input);
    assertThat(r.chapters())
        .extracting(MriReport.Chapter::title)
        .containsExactly(
            "분석 개요",
            "종합 소견",
            "시스템 규모",
            "기술 스택",
            "시스템 구조",
            "거래 흐름",
            "거래 패턴",
            "데이터 접근(CRUD)",
            "코드 보안 점검",
            "개인정보 흐름",
            "인프라·설정",
            "코드 품질·테스트",
            "현대화 난이도",
            "부록");
    assertThat(r.metrics())
        .extracting(MriReport.Metric::label, MriReport.Metric::value)
        .contains(
            org.assertj.core.groups.Tuple.tuple("거래코드", "5"),
            org.assertj.core.groups.Tuple.tuple("화면·진입점", "7"),
            org.assertj.core.groups.Tuple.tuple("비정형 거래", "43%"),
            org.assertj.core.groups.Tuple.tuple("현대화 난이도", "39점"));
    // 지원 종료 스택(Java 1.6·Spring 4.3·iBATIS)이 가장 먼저, 중요도 순서는 높음 → 중간 → 참고
    assertThat(r.findings().get(0).area()).isEqualTo("기술 스택");
    assertThat(r.findings().get(0).finding()).contains("Java 1.6").contains("iBATIS");
    List<String> levels = r.findings().stream().map(MriReport.Finding::level).toList();
    assertThat(levels).isSortedAccordingTo((a, b) -> rank(a) - rank(b));
    assertThat(r.findings())
        .anyMatch(f -> f.finding().contains("지점 안내") && f.area().equals("거래 구조"));
    // 같은 입력 → 같은 문서
    assertThat(MriHtml.render(MriReports.build(input), true)).isEqualTo(MriHtml.render(r, true));
  }

  private static int rank(String level) {
    return List.of("높음", "중간", "참고").indexOf(level);
  }

  @Test
  void 단계_제안은_빠른_성과가_1단계_고난도가_3단계() {
    Sheet phases =
        MriSheets.of(MriReports.build(input)).stream()
            .filter(s -> s.title().endsWith("현대화 단계"))
            .findFirst()
            .orElseThrow();
    assertThat(phases.rows().get(0).get(0)).isEqualTo("1단계 시범 전환");
    assertThat(phases.rows().get(0).get(2)).contains("계좌 조회(28)").contains("이체 내역 조회(30)");
    assertThat(phases.rows().get(2).get(2)).isEqualTo("계좌 이체(51)");
  }

  @Test
  void HTML_은_XML_로_읽히고_PDF_책갈피는_PDF_용에만() throws Exception {
    MriReport r = MriReports.build(input);
    String pdf = MriHtml.render(r, true);
    Document doc =
        DocumentBuilderFactory.newInstance()
            .newDocumentBuilder()
            .parse(new ByteArrayInputStream(pdf.getBytes(StandardCharsets.UTF_8)));
    assertThat(doc.getElementsByTagName("bookmark").getLength()).isEqualTo(14);
    assertThat(MriHtml.render(r, false)).doesNotContain("<bookmarks>").contains("목차");
  }

  @Test
  void 구조_장에_모듈_구조도_흐름_장에_거래_흐름_지도() {
    MriReport r = MriReports.build(input);
    MriReport.Diagram modules = diagram(r.chapters().get(4));
    assertThat(modules.caption()).isEqualTo("모듈 의존 구조도");
    assertThat(modules.figure().boxes())
        .extracting(MriFigure.Box::title)
        .containsExactly("bank-channel  38점", "bank-core  42점", "DB");
    assertThat(modules.figure().links()).extracting(MriFigure.Link::label).contains("라우팅 7·의존 2");
    assertThat(modules.data().rows())
        .anyMatch(row -> row.get(0).equals("bank-channel") && row.get(1).equals("DB"));

    MriReport.Diagram flows = diagram(r.chapters().get(5));
    assertThat(flows.caption()).isEqualTo("거래 흐름 지도");
    assertThat(flows.figure().lanes()).hasSize(4);
    assertThat(flows.figure().boxes())
        .extracting(MriFigure.Box::title)
        .contains("bank-channel", "거래코드", "MCI TCP 전문", "직접 호출", "bank-core", "TB_ACCOUNT");
    // 지점 안내는 연계 없이 채널 모듈의 SQL 로 바로 TB_BRANCH
    assertThat(flows.data().rows())
        .anyMatch(row -> row.get(1).equals("직접 호출") && row.get(6).contains("branchList"));
    // xlsx·md 에는 그림의 전체 연결 표가 남는다
    assertThat(MriSheets.of(r)).extracting(Sheet::title).contains("5. 모듈 연결", "6. 거래 흐름 구간");
    // HTML 에 인라인 SVG 두 개
    String html = MriHtml.render(r, false);
    assertThat(html.split("<svg ", -1)).hasSize(3);
  }

  private static MriReport.Diagram diagram(MriReport.Chapter c) {
    return c.blocks().stream()
        .filter(b -> b instanceof MriReport.Diagram)
        .map(b -> (MriReport.Diagram) b)
        .findFirst()
        .orElseThrow();
  }

  @Test
  void 행_상한을_넘는_표는_잘라_전체_건수를_적는다() {
    MriReport r = MriReports.build(input, "", 2);
    MriReport.Table flows =
        r.chapters().get(5).blocks().stream()
            .filter(b -> b instanceof MriReport.Table)
            .map(b -> (MriReport.Table) b)
            .findFirst()
            .orElseThrow();
    assertThat(flows.sheet().rows()).hasSize(2);
    assertThat(flows.total()).isEqualTo(7);
    assertThat(flows.sheet().note()).contains("전체 7건은 xlsx");
    assertThat(r.title()).isEqualTo(MriReports.TITLE);
  }

  @Test
  void PDF_렌더러를_클래스패스에서_찾아_굽는다() throws IOException {
    PdfRenderer p = PdfRenderer.find(MriReportTest.class.getClassLoader()).orElseThrow();
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    // 글꼴 없이도 깨지지 않는다(한글은 빈칸) — CI 에 한글 글꼴이 없어도 렌더러 연결을 본다
    p.render(MriHtml.render(MriReports.build(input), true), List.of(), out);
    assertThat(new String(out.toByteArray(), 0, 5, StandardCharsets.ISO_8859_1)).isEqualTo("%PDF-");
    assertThat(out.size()).isGreaterThan(10_000);
  }

  @Test
  void CLI_는_확장자로_형식을_고르고_글꼴이_없으면_이유를_말한다(@TempDir Path dir) throws IOException {
    for (String ext : List.of("html", "xlsx", "md")) {
      CliHarness h = CliHarness.withInput("");
      Path out = dir.resolve("mri." + ext);
      assertThat(
              h.run(
                  "mri-report",
                  "--src",
                  "../benchmark",
                  "--system",
                  "가상은행",
                  "--org",
                  "테스트",
                  "--out",
                  out.toString()))
          .as(h.err())
          .isZero();
      assertThat(Files.size(out)).isGreaterThan(1000);
    }
    assertThat(Files.readString(dir.resolve("mri.md"))).contains("주요 소견").contains("거래별 대표 흐름");
    CliHarness bad = CliHarness.withInput("");
    assertThat(
            bad.run(
                "mri-report",
                "--src",
                "../benchmark",
                "--font",
                dir.resolve("missing.ttf").toString(),
                "--out",
                dir.resolve("mri.pdf").toString()))
        .isEqualTo(2);
    assertThat(bad.err()).contains(".ttf");
  }

  @Test
  void 소스_문법이_빌드_대상보다_높으면_기술_스택_장에_경고를_싣는다(@TempDir Path dir) throws IOException {
    Path src = Files.createDirectories(dir.resolve("syn/src/main/java/a"));
    Files.writeString(
        dir.resolve("syn/pom.xml"),
        "<project><modelVersion>4.0.0</modelVersion><groupId>x</groupId><artifactId>syn</artifactId>"
            + "<version>1</version>\n<properties><maven.compiler.source>1.6</maven.compiler.source>"
            + "<maven.compiler.target>1.6</maven.compiler.target>"
            + "</properties></project>\n");
    Files.writeString(
        src.resolve("A.java"), "package a;\npublic class A { Runnable r = () -> {}; }\n");
    Path out = dir.resolve("mri.html");
    CliHarness h = CliHarness.withInput("");
    assertThat(h.run("mri-report", "--src", dir.resolve("syn").toString(), "--out", out.toString()))
        .as(h.err())
        .isZero();
    assertThat(Files.readString(out))
        .contains("⚠ 소스 문법 Java 8(src/main/java/a/A.java:2)이 빌드 대상 Java 1.6(pom.xml:2)보다 높다");
    // 벤치는 경고가 없다
    assertThat(MriHtml.render(MriReports.build(input), true)).doesNotContain("소스 문법 Java");
  }

  @Test
  void 본_장_문장도_결과서_기준으로_바꾸고_빈_값이면_문단을_뺀다(@TempDir Path dir) throws IOException {
    Path k =
        Files.writeString(
            dir.resolve("bank.criteria"),
            "format = sysmri-mri-criteria/1\n"
                + "text.overview.purpose = 우리 기관 표준 목적 문단.\n"
                + "text.structure.intro =\n"
                + "text.data.intro = 테이블 {tables}개를 화면 {screens}개가 쓴다.\n"
                + "text.difficulty.evidence.note = 우리 기관 근거 설명\n",
            StandardCharsets.UTF_8);
    Path out = dir.resolve("mri.html");
    CliHarness h = CliHarness.withInput("");
    assertThat(
            h.run(
                "mri-report",
                "--src",
                "../benchmark",
                "--criteria",
                k.toString(),
                "--out",
                out.toString()))
        .as(h.err())
        .isZero();
    String html = Files.readString(out);
    assertThat(html)
        .contains("<p>우리 기관 표준 목적 문단.</p>")
        // 기본 문장은 부록 "결과서 기준 변경" 표에만 남는다
        .doesNotContain("<p>이 결과서는 대상 시스템의")
        .doesNotContain("<p>모듈은 빌드 파일(pom.xml 등)이 있는 폴더 단위다")
        .containsPattern("테이블 \\d+개를 화면 \\d+개가 쓴다\\.")
        .contains("우리 기관 근거 설명")
        // 바꾸지 않은 장 문장은 기본 그대로
        .contains("같은 단계 순서를 가진 거래를 한 패턴으로 묶는다.");
    CliHarness bad = CliHarness.withInput("");
    Files.writeString(
        k, "format = sysmri-mri-criteria/1\ntext.stack.intro = {nope}\n", StandardCharsets.UTF_8);
    assertThat(
            bad.run(
                "mri-report",
                "--src",
                "../benchmark",
                "--criteria",
                k.toString(),
                "--out",
                out.toString()))
        .isEqualTo(2);
    assertThat(bad.err()).contains("{nope}");
  }

  @Test
  void 취약점_절과_부록_등급_문장도_결과서_기준으로_바꾼다(@TempDir Path dir) throws IOException {
    Path k =
        Files.writeString(
            dir.resolve("bank.criteria"),
            "format = sysmri-mri-criteria/1\n"
                + "text.vuln.intro = 우리 기관 번들({source}) 공지 {advisories}건·근거 {locations}곳.\n"
                + "text.vuln.intro.excepted =\n"
                + "text.vuln.excepted.unused = 정리할 예외 {count}줄: {list}.\n"
                + "text.vuln.changes.intro = 신규 {new} · 변경 {changed} · 해소 {resolved}.\n"
                + "text.vuln.table.note = 우리 기관 패치 기준표 참조\n"
                + "text.appendix.grades = {grade1} < {low} ≤ {grade2} ≤ {upto} < {high} ≤ {grade3}.\n"
                + "text.appendix.quick =\n",
            StandardCharsets.UTF_8);
    Path v = Path.of("../benchmark/vuln-sample");
    Path out = dir.resolve("mri.html");
    CliHarness h = CliHarness.withInput("");
    assertThat(
            h.run(
                "mri-report",
                "--src",
                "../benchmark",
                "--criteria",
                k.toString(),
                "--vuln",
                v.resolve("sysmri-vuln-sample.tsv").toString(),
                "--vuln-prev",
                v.resolve("sysmri-vuln-sample-prev.tsv").toString(),
                "--vuln-exceptions",
                v.resolve("sysmri-vuln-exceptions-sample.tsv").toString(),
                "--date",
                "2026-11-28",
                "--out",
                out.toString()))
        .as(h.err())
        .isZero();
    String html = Files.readString(out);
    assertThat(html)
        .containsPattern("<p>우리 기관 번들\\(기준일 [^<]*\\) 공지 \\d+건·근거 \\d+곳\\.</p>")
        // 비운 조각(intro.excepted)은 빠지고 나머지 조각은 빈칸 하나로 잇는다 — 위 패턴이 "곳.</p>" 로 끝난다
        .contains("만료된 예외 2곳은 위 표에 &#39;예외 만료&#39;로 다시 넣었다. 정리할 예외 1줄: CVE-2021-44228 *.")
        .contains("<p>신규 1 · 변경 1 · 해소 2.</p>")
        .contains("우리 기관 패치 기준표 참조")
        .contains("<p>낮음 &lt; 30 ≤ 보통 ≤ 49 &lt; 50 ≤ 높음.</p>")
        .doesNotContain("<p>등급: 30점 미만")
        // 바꾸지 않은 조각은 기본 그대로
        .contains("만료일이 지나면 예외가 풀려 알려진 취약점 표로 돌아간다.");
  }
}
