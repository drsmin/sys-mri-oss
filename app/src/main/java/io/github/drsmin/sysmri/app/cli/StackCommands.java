package io.github.drsmin.sysmri.app.cli;

import io.github.drsmin.sysmri.core.stack.EolStatus;
import io.github.drsmin.sysmri.core.stack.EolTable;
import io.github.drsmin.sysmri.core.stack.StackEvidence;
import io.github.drsmin.sysmri.core.stack.StackItem;
import io.github.drsmin.sysmri.core.stack.StackMaps;
import io.github.drsmin.sysmri.core.stack.TechStack;
import io.github.drsmin.sysmri.core.vuln.BomTable;
import io.github.drsmin.sysmri.core.vuln.JarHashes;
import io.github.drsmin.sysmri.core.vuln.VulnBundle;
import io.github.drsmin.sysmri.core.vuln.VulnExceptions;
import io.github.drsmin.sysmri.mcp.Json;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * {@code sysmri stack}(FR-90~94, D-022): 그래프의 스택 노드를 core {@link TechStack} 으로 묶어 보인다. EOL 판정은 언어
 * 플러그인의 기본 목록 위에 {@code --eol a.tsv,b.tsv} 를 앞에 겹친다.
 */
final class StackCommands {

  /** 예외 만료 임박·만료 종료 코드(D-080). 1 실행 실패·2 입력 오류와 겹치지 않는다. */
  static final int EXIT_EXPIRING = 3;

  private final PrintStream out;
  private final PatternCommands.GraphLoader loader;

  StackCommands(PrintStream out, PatternCommands.GraphLoader loader) {
    this.out = out;
    this.loader = loader;
  }

  /** 기본 목록 + {@code --eol} 파일들. */
  static EolTable eol(Args a) throws IOException {
    List<Path> files = new ArrayList<>();
    if (a.get("eol") != null) {
      Arrays.stream(a.get("eol").split(","))
          .map(String::trim)
          .filter(s -> !s.isEmpty())
          .map(Path::of)
          .forEach(files::add);
    }
    for (Path f : files) {
      if (!Files.isRegularFile(f)) {
        throw new CliException("EOL 목록 파일이 없다: " + f);
      }
    }
    EolTable t = EolTable.load(StackCommands.class.getClassLoader(), files);
    List<Path> vulns = vulnFiles(a);
    if (!vulns.isEmpty()) {
      t = t.withVulns(VulnBundle.load(vulns));
    }
    List<Path> prev = files(a, "vuln-prev", "SYSMRI_VULN_PREV");
    if (!prev.isEmpty()) {
      if (vulns.isEmpty()) {
        throw new CliException("--vuln-prev(지난 번들)는 --vuln(이번 번들)과 함께 준다");
      }
      t = t.withPreviousVulns(VulnBundle.load(prev));
    }
    List<Path> hashes = files(a, "jar-hashes", "SYSMRI_JAR_HASHES");
    if (!hashes.isEmpty()) {
      t = t.withJarHashes(JarHashes.load(hashes));
    }
    List<Path> boms = files(a, "boms", "SYSMRI_BOMS");
    if (!boms.isEmpty()) {
      t = t.withBoms(BomTable.load(boms));
    }
    List<Path> exceptions = files(a, "vuln-exceptions", "SYSMRI_VULN_EXCEPTIONS");
    if (!exceptions.isEmpty()) {
      t = t.withExceptions(VulnExceptions.load(exceptions, today(a)).withSoonDays(expiringDays(a)));
    }
    return t;
  }

  /** 만료 임박 날수 = 결과서 기준 파일 {@code vuln.expiring.days}(D-080, 기본 30). 모든 명령이 같은 값을 쓴다. */
  static int expiringDays(Args a) {
    return MriReportCommand.criteria(a).expiringDays();
  }

  /**
   * {@code --fail-on-expiring}(D-080): 가리던 예외가 만료 임박이거나 이미 만료돼 다시 보이면 종료 코드 {@value
   * #EXIT_EXPIRING}. 정기 실행 스크립트가 받아 담당자에게 알린다(폐쇄망이라 메일은 보내지 않는다). 왜 실패했는지 한 줄을 표준 오류에 쓴다.
   */
  static int expiringExit(Args a, TechStack s, PrintStream err) {
    if (!a.flag("fail-on-expiring")) {
      return 0;
    }
    int soon = s.expiringExceptions().size();
    int lapsed = s.expiredExceptions().size();
    if (soon == 0 && lapsed == 0) {
      return 0;
    }
    err.println(
        "sysmri: 예외 만료 임박 "
            + soon
            + "줄("
            + s.exceptions().soonDays()
            + "일 안) · 이미 만료 "
            + lapsed
            + "줄 · 기준일 "
            + s.exceptions().today()
            + " — 종료 코드 "
            + EXIT_EXPIRING);
    return EXIT_EXPIRING;
  }

  /** 예외 만료 판정 기준일 {@code --date}(결과서 작성일과 같은 값, 기본 오늘). */
  static LocalDate today(Args a) {
    String d = a.get("date");
    if (d == null) {
      return LocalDate.now();
    }
    try {
      return LocalDate.parse(d.strip());
    } catch (DateTimeParseException e) {
      throw new CliException("--date 는 yyyy-MM-dd: " + d);
    }
  }

  /** {@code --vuln a.tsv.gz,b} → 없으면 환경 변수 {@code SYSMRI_VULN}(D-066). */
  static List<Path> vulnFiles(Args a) {
    return files(a, "vuln", "SYSMRI_VULN");
  }

  /** 예외 목록 {@code --vuln-exceptions} → 없으면 {@code SYSMRI_VULN_EXCEPTIONS}(D-070). */
  static List<Path> exceptionFiles(Args a) {
    return files(a, "vuln-exceptions", "SYSMRI_VULN_EXCEPTIONS");
  }

  /** 견줄 지난 번들 {@code --vuln-prev} → 없으면 {@code SYSMRI_VULN_PREV}(D-068). */
  static List<Path> previousVulnFiles(Args a) {
    return files(a, "vuln-prev", "SYSMRI_VULN_PREV");
  }

  private static List<Path> files(Args a, String option, String env) {
    String v = a.get(option) != null ? a.get(option) : System.getenv(env);
    List<Path> files = new ArrayList<>();
    if (v != null) {
      Arrays.stream(v.split(","))
          .map(String::trim)
          .filter(x -> !x.isEmpty())
          .map(Path::of)
          .forEach(files::add);
    }
    for (Path f : files) {
      if (!Files.isRegularFile(f)) {
        throw new CliException("입력 파일이 없다(--" + option + "): " + f);
      }
    }
    return files;
  }

  int run(Args a) throws IOException {
    var g = loader.load(a);
    var eol = eol(a);
    TechStack s = a.flag("json") ? TechStack.of(g, eol) : CliLang.in(a, () -> TechStack.of(g, eol));
    String category = a.get("category");
    int limit = a.intValue("limit", 3);
    if (a.flag("json")) {
      out.println(Json.write(StackMaps.stack(s, category, limit)));
    } else {
      out.print(CliLang.in(a, () -> text(s, category, limit)));
    }
    return 0;
  }

  static String text(TechStack s, String category, int limit) {
    List<StackItem> items = category == null ? s.items() : s.items(category);
    StringBuilder b = new StringBuilder();
    b.append("기술 스택 ").append(items.size()).append("개");
    if (!s.eolAsOf().isEmpty()) {
      b.append(" · EOL 목록 기준 ").append(String.join(", ", s.eolAsOf()));
    }
    if (!s.vulnBundle().isEmpty()) {
      b.append(" · 취약점 데이터 기준일 ").append(s.vulnAsOf());
    }
    b.append('\n');
    s.syntaxAboveTarget().ifPresent(c -> b.append("⚠ ").append(c.message()).append('\n'));
    String current = null;
    for (StackItem i : items) {
      if (!i.category().equals(current)) {
        current = i.category();
        b.append('\n').append(current).append('\n');
      }
      b.append("  ").append(i.label()).append('\n');
      for (EolStatus e : i.eol()) {
        b.append("    ⚠ ").append(e.status()).append(' ').append(e.version());
        b.append(" (")
            .append(e.since())
            .append(") ")
            .append(io.github.drsmin.sysmri.core.text.Tr.t(e.note()))
            .append('\n');
      }
      i.evidence().stream().limit(limit).forEach(e -> b.append(evidence(e)));
      if (i.evidence().size() > limit) {
        b.append("    … 근거 ").append(i.evidence().size() - limit).append("개 더\n");
      }
    }
    return b.toString();
  }

  private static String evidence(StackEvidence e) {
    return "    " + e.location() + "  [" + e.basis() + "] " + e.snippet() + "\n";
  }
}
