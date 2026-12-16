package io.github.drsmin.sysmri.app.cli;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** 벤치마크 앱에 CLI 를 돌린다 — 플러그인·저장소는 runtime classpath 에서 ServiceLoader 로 찾는다. */
class SysmriCliTest {

  private static final String SRC = Path.of("..", "benchmark").normalize().toString();

  private final ByteArrayOutputStream outBytes = new ByteArrayOutputStream();
  private final ByteArrayOutputStream errBytes = new ByteArrayOutputStream();

  private int run(String... args) {
    return new SysmriCli(
            new PrintStream(outBytes, true, StandardCharsets.UTF_8),
            new PrintStream(errBytes, true, StandardCharsets.UTF_8))
        .run(args);
  }

  private String out() {
    return outBytes.toString(StandardCharsets.UTF_8);
  }

  @Test
  void 소스_없이_class_만_있으면_경고(@TempDir Path dir) throws IOException {
    Files.createDirectories(dir.resolve("WEB-INF/classes/a"));
    Files.writeString(dir.resolve("WEB-INF/classes/a/B.class"), "x");
    Files.writeString(dir.resolve("WEB-INF/web.xml"), "<web-app/>");
    assertThat(SysmriCli.binaryOnlyWarning(dir)).contains(".class 1개만");
    Files.writeString(dir.resolve("B.java"), "class B {}");
    assertThat(SysmriCli.binaryOnlyWarning(dir)).isNull();
  }

  @Test
  void 컬럼_영향을_화면까지_보이고_근거_위치를_붙인다() {
    assertThat(
            run("impact", "column:TB_ACCOUNT.LAST_TRN_DTM", "--src", SRC, "--kinds", "ENTRYPOINT"))
        .isZero();
    assertThat(out())
        .contains("ria:/screens/TR/TR0201.xml", "jsp:/WEB-INF/jsp/account/balance.jsp")
        .doesNotContain("accountList.jsp")
        .contains("bank-channel/src/main/webapp/screens/TR/TR0201.xml:64");
  }

  @Test
  void 화면_추적은_끝점_CRUD_와_후보_표시를_보인다() {
    assertThat(run("trace", "ria:/screens/TR/TR0201.xml", "--src", SRC)).isZero();
    assertThat(out()).contains("RU   high     table:TB_ACCOUNT", "table:TB_FEE_RULE");
    assertThat(run("trace", "ria:/screens/TR/TR0201.xml", "--src", SRC, "--json")).isZero();
    assertThat(out()).contains("\"endpoints\":[");
  }

  @Test
  void 분석_결과를_저장하고_스냅샷으로_변경_영향을_묻는다(@TempDir Path dir) {
    String db = dir.resolve("bank.sysmri.db").toString();
    assertThat(run("analyze", SRC, "--out", db, "--system", "bank")).isZero();
    assertThat(out()).contains("saved: ");
    int code =
        run(
            "change-impact",
            "file:bank-core/src/main/resources/mci/layout/ACC0102.xml",
            "--db",
            db,
            "--system",
            "bank",
            "--json");
    assertThat(code).isZero();
    assertThat(out())
        .contains("\"id\":\"java:com.bank.channel.account.xsvc.AccountOpenController#open\"")
        .contains("\"id\":\"BNKACC0102\"");
  }

  @Test
  void 변경_영향도_리포트를_변경_목록_파일로_받아_세_형식으로_쓴다(@TempDir Path dir) throws IOException {
    Path list = dir.resolve("changes.tsv");
    Files.writeString(
        list,
        "# 변경요청\tnote\ncolumn:TB_ACCOUNT.BALANCE\t잔액 자릿수 확대\nurl:/xsvc/account/open.do\n",
        StandardCharsets.UTF_8);
    assertThat(run("impact-report", "--changes", list.toString(), "--src", SRC)).isZero();
    assertThat(out()).contains("테스트 대상 (위험도 순)", "BNKACC0102", "[URL] url:/xsvc/account/open.do");
    Path md = dir.resolve("r.md");
    Path html = dir.resolve("r.html");
    Path xlsx = dir.resolve("r.xlsx");
    String[] base = {"impact-report", "--changes", list.toString(), "--src", SRC, "--out"};
    assertThat(run(cat(base, new String[] {md.toString(), "--format", "md"}))).isZero();
    assertThat(run(cat(base, new String[] {html.toString(), "--format", "html"}))).isZero();
    assertThat(run(cat(base, new String[] {xlsx.toString(), "--format", "xlsx"}))).isZero();
    assertThat(Files.readString(md)).contains("## 테스트 대상", "| TR0201 |");
    assertThat(Files.readString(html)).contains("<h2>영향 화면</h2>");
    assertThat(Files.readAllBytes(xlsx)).startsWith((byte) 'P', (byte) 'K');
    assertThat(run("impact-report", "tx:NOPE", "--src", SRC)).isEqualTo(1);
    assertThat(out()).contains("추적 불가");
  }

  @Test
  void CRUD_매트릭스를_화면과_거래로_보인다() {
    assertThat(run("crud-matrix", "--src", SRC)).isZero();
    assertThat(out())
        .contains("## 화면 CRUD (7)", "| ria:/screens/TR/TR0201.xml | 계좌 이체 | RU |", "## 거래 CRUD");
    assertThat(run("crud-matrix", "--src", SRC, "--format", "csv", "--rows", "transactions"))
        .isZero();
    assertThat(out()).contains("TR0201,TransferServiceImpl.transfer,RU");
  }

  @Test
  void 검토_결정을_규칙_파일에_쓰면_다시_분석하지_않고_대기열이_줄어든다(@TempDir Path dir) throws IOException {
    String db = dir.resolve("bank.sysmri.db").toString();
    String rules = dir.resolve("bank.rules").toString();
    assertThat(run("analyze", SRC, "--out", db, "--system", "bank")).isZero();
    String[] snap = {"--db", db, "--system", "bank", "--rules-out", rules};
    assertThat(run(cat(new String[] {"review-queue"}, snap))).isZero();
    assertThat(out()).contains("검토 대기 3건");
    String[] who = {"--by", "검토자", "--why", "단순 조회"};
    assertThat(run(cat(new String[] {"review", "approve", "balance.jsp"}, snap, who))).isZero();
    assertThat(run(cat(new String[] {"review", "except", "branchList.jsp"}, snap, who))).isZero();
    assertThat(
            run(
                cat(
                    new String[] {
                      "review",
                      "register",
                      "P07",
                      "--stages",
                      "SCREEN_JSP > {TX} > SERVICE > DAO > QUERY > TABLE"
                    },
                    snap,
                    who)))
        .isZero();
    assertThat(Files.readString(Path.of(rules), StandardCharsets.UTF_8))
        .contains(
            "version = 3",
            "[variant P01]",
            "[exception jsp:/WEB-INF/jsp/branch/branchList.jsp]",
            "[pattern P07]");
    outBytes.reset();
    assertThat(run(cat(new String[] {"review-queue"}, snap))).isZero();
    assertThat(out()).contains("검토 대기 0건").contains("bank@3");
    assertThat(run(cat(new String[] {"transaction", "mainWidget"}, snap))).isZero();
    assertThat(out()).contains("P07 FULL 100%");
    assertThat(run(cat(new String[] {"review", "approve", "balance.jsp"}, snap))).isEqualTo(2);
  }

  private static String[] cat(String[]... parts) {
    return java.util.Arrays.stream(parts).flatMap(java.util.Arrays::stream).toArray(String[]::new);
  }

  @Test
  void 잘못된_입력은_종료코드_2_와_사용법() {
    assertThat(run("impact", "table:TB_ACCOUNT")).isEqualTo(2);
    assertThat(errBytes.toString(StandardCharsets.UTF_8)).contains("--src", "사용:");
    assertThat(run("nope")).isEqualTo(2);
  }

  @Test
  void 오류_뒤_사용법은_그_명령_부분만() {
    String u = CliUsage.of("mri-report");
    assertThat(u).startsWith("사용:").contains("mri-report (--src", "전체 사용법: sysmri help");
    assertThat(u).doesNotContain("analyze <소스 경로>");
    assertThat(u.lines().count()).isLessThan(60);
    assertThat(CliUsage.of("privacy")).contains("sast | privacy");
    assertThat(CliUsage.of("nope")).isEqualTo(SysmriCli.USAGE);
  }

  @Test
  void 영어_판은_사용법과_오류가_영어() {
    // 영어 사용법은 한국어와 같은 명령 머리 줄을 가진다(명령 부분 자르기가 같게 돈다)
    // 옵션 값도 영어(--level high|medium|info, D-151) — 한글이 하나도 없다
    String en = CliLang.USAGE_EN;
    assertThat(en).startsWith("Usage:");
    assertThat(en.codePoints().filter(c -> c >= '가' && c <= '힣').count()).isZero();
    for (String cmd :
        List.of("analyze", "mri-report", "privacy", "serve", "server", "ui", "users")) {
      assertThat(CliUsage.of(cmd, true)).as(cmd).isNotEqualTo(CliLang.USAGE_EN);
    }
    assertThat(CliUsage.of("mri-report", true))
        .contains("mri-report (--src", "Full usage: sysmri help --lang en");
    assertThat(run("nope", "--lang", "en")).isEqualTo(2);
    assertThat(errBytes.toString(StandardCharsets.UTF_8))
        .contains("Error: Unknown command: nope")
        .contains("Usage:")
        .doesNotContain("오류:");
    assertThat(run("help", "--lang", "en")).isZero();
    assertThat(out()).startsWith("Usage:");
  }

  @Test
  void 영어_판은_글로_찍는_명령과_점검_표_메모도_영어() {
    // 글 출력(D-150): 줄마다 사전으로 바꾼다 — 머리 줄·EOL 메모는 영어, 원문 값(경로·화면 제목)만 한글
    assertThat(run("patterns", "--src", SRC, "--lang", "en")).isZero();
    assertThat(out())
        .contains("awaiting review")
        .contains("transactions (")
        .doesNotContain("검토 대기");
    outBytes.reset();
    assertThat(run("stack", "--src", SRC, "--lang", "en")).isZero();
    assertThat(out()).contains("technologies").contains("⚠ EOL 1.6").doesNotContain("기술 스택");
    outBytes.reset();
    assertThat(run("difficulty", "--src", SRC, "--lang", "en")).isZero();
    assertThat(out()).contains("Rank Totl").doesNotContain("순서 총점");
    outBytes.reset();
    // 점검 표: 확인 수준·범위 메모와 요약 한 줄
    assertThat(run("sast", "--src", SRC, "--lang", "en")).isZero();
    assertThat(out()).contains("Code security rules").doesNotContain("코드 보안 규칙");
    assertThat(errBytes.toString(StandardCharsets.UTF_8))
        .contains("files checked")
        .doesNotContain("점검 파일");
    outBytes.reset();
    errBytes.reset();
    assertThat(run("sast", "--src", SRC)).isZero();
    assertThat(errBytes.toString(StandardCharsets.UTF_8)).contains("점검 파일");
  }

  @Test
  void 기술_스택은_근거_위치와_EOL_표시를_보이고_분류로_거른다() {
    assertThat(run("stack", "--src", SRC)).isZero();
    assertThat(out())
        .contains("Spring Framework 4.3.30.RELEASE")
        .contains("bank-core/src/main/resources/config/jdbc.properties:3")
        .contains("⚠ EOL 1.6");
    outBytes.reset();
    assertThat(run("stack", "--src", SRC, "--category", "middleware", "--json")).isZero();
    assertThat(out()).contains("MCI (TCP 고정길이 전문)").doesNotContain("\"LANGUAGE\"");
  }

  @Test
  void modernize_는_폴더_생성기와_LLM_중_하나만_받는다(@TempDir Path dir) {
    String out = dir.resolve("o").toString();
    assertThat(run("modernize", "--src", SRC, "--out", out)).isNotZero();
    assertThat(
            run("modernize", "--src", SRC, "--out", out, "--generated", out, "--llm", "anthropic"))
        .isNotZero();
    assertThat(errBytes.toString(StandardCharsets.UTF_8)).contains("--llm");
  }

  @Test
  void 없는_LLM_어댑터는_설치된_이름을_알려_준다() {
    Args a = Args.parse(new String[] {"modernize", "--llm", "nope"}, java.util.Set.of("llm"));
    org.assertj.core.api.Assertions.assertThatThrownBy(
            () -> ModernizeCommand.generator(a, Path.of("o")))
        .isInstanceOf(CliException.class)
        .hasMessageContaining("nope")
        .hasMessageContaining("anthropic");
  }

  @Test
  void legacy_prop_은_쉼표로_여럿_받고_모양이_틀리면_알려_준다() {
    assertThat(ModernizeCommand.properties("notice.sender=smsNoticeSender, a.b = 1"))
        .containsExactly(
            java.util.Map.entry("notice.sender", "smsNoticeSender"),
            java.util.Map.entry("a.b", "1"));
    assertThat(ModernizeCommand.properties(null)).isEmpty();
    org.assertj.core.api.Assertions.assertThatThrownBy(
            () -> ModernizeCommand.properties("noequals"))
        .isInstanceOf(CliException.class)
        .hasMessageContaining("이름=값");
  }

  @Test
  void ext_port_는_port_logic_으로_판정을_덮고_build_check_는_명령을_만든다() {
    assertThat(
            ModernizeCommand.portRules("FeePolicy=port, com.bank.common.notice.NoticeSender=logic"))
        .containsExactly(
            java.util.Map.entry("FeePolicy", true),
            java.util.Map.entry("com.bank.common.notice.NoticeSender", false));
    org.assertj.core.api.Assertions.assertThatThrownBy(
            () -> ModernizeCommand.portRules("FeePolicy=yes"))
        .isInstanceOf(CliException.class)
        .hasMessageContaining("port|logic");

    java.util.Set<String> known = java.util.Set.of("build-cmd");
    assertThat(ModernizeCommand.buildCheck(Args.parse(new String[] {"modernize"}, known)))
        .isEmpty();
    assertThat(
            ModernizeCommand.buildCheck(
                Args.parse(new String[] {"modernize", "--build-check"}, known)))
        .endsWith("-B", "test");
    assertThat(
            ModernizeCommand.buildCheck(
                Args.parse(
                    new String[] {"modernize", "--build-check", "--build-cmd", "mvn -o  -B verify"},
                    known)))
        .containsExactly("mvn", "-o", "-B", "verify");
    org.assertj.core.api.Assertions.assertThatThrownBy(
            () ->
                ModernizeCommand.buildCheck(
                    Args.parse(new String[] {"modernize", "--build-cmd", "mvn test"}, known)))
        .isInstanceOf(CliException.class)
        .hasMessageContaining("--build-check");
  }

  @Test
  void was_config_는_쉼표로_여럿_받아_설정_파일_값을_대신하고_없는_경로는_알려_준다(@TempDir Path dir) throws IOException {
    java.util.Set<String> known = java.util.Set.of("was-config", "agent-config");
    Files.createDirectories(dir.resolve("ops/conf"));
    Files.writeString(dir.resolve("ops/domain.xml"), "<domain/>");
    Files.writeString(
        dir.resolve("agent.properties"), "legacy.a = 1\nwas.config = ops/domain.xml\n");
    String both = dir.resolve("ops/domain.xml") + "," + dir.resolve("ops/conf");

    assertThat(ModernizeCommand.settings(Args.parse(new String[] {"modernize"}, known))).isNull();
    assertThat(
            ModernizeCommand.settings(
                    Args.parse(new String[] {"modernize", "--was-config", both}, known))
                .was())
        .containsExactly(dir.resolve("ops/domain.xml"), dir.resolve("ops/conf"));
    var withFile =
        ModernizeCommand.settings(
            Args.parse(
                new String[] {
                  "modernize",
                  "--agent-config",
                  dir.resolve("agent.properties").toString(),
                  "--was-config",
                  dir.resolve("ops/conf").toString()
                },
                known));
    assertThat(withFile.legacy()).containsKey("a");
    assertThat(withFile.was()).containsExactly(dir.resolve("ops/conf"));
    org.assertj.core.api.Assertions.assertThatThrownBy(
            () ->
                ModernizeCommand.settings(
                    Args.parse(
                        new String[] {"modernize", "--was-config", dir.resolve("none").toString()},
                        known)))
        .isInstanceOf(CliException.class)
        .hasMessageContaining("WAS 설정 경로가 없다");
  }
}
