package io.github.drsmin.sysmri.app.cli;

import io.github.drsmin.sysmri.core.stack.StackVuln;
import io.github.drsmin.sysmri.core.stack.TechStack;
import io.github.drsmin.sysmri.core.stack.VulnChanges;
import io.github.drsmin.sysmri.core.stack.VulnQuery;
import io.github.drsmin.sysmri.core.text.Tr;
import io.github.drsmin.sysmri.core.vuln.Advisory;
import io.github.drsmin.sysmri.core.vuln.OsvImport;
import io.github.drsmin.sysmri.core.vuln.VulnBundle;
import io.github.drsmin.sysmri.mcp.Json;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 오프라인 취약점(D-066). {@code vuln-bundle}: 인터넷 되는 곳에서 OSV 덤프 → 번들 파일 하나. {@code vulns}: 반입한 번들과 그래프의
 * 스택 근거(패키지 좌표·버전)를 맞춘 결과.
 */
final class VulnCommands {

  private final PrintStream out;
  private final PrintStream err;
  private final PatternCommands.GraphLoader loader;

  VulnCommands(PrintStream out, PrintStream err, PatternCommands.GraphLoader loader) {
    this.out = out;
    this.err = err;
    this.loader = loader;
  }

  int run(Args a) throws IOException {
    return switch (a.command) {
      case "vuln-bundle" -> bundle(a);
      case "vuln-diff" -> diff(a);
      default -> vulns(a);
    };
  }

  private int bundle(Args a) throws IOException {
    String osv = a.get("osv");
    String target = a.get("out");
    if (osv == null || target == null) {
      throw new CliException("vuln-bundle 에는 --osv <all.zip|폴더|json> 와 --out <번들 파일> 이 필요하다");
    }
    Set<String> ecosystems =
        a.get("ecosystems") == null
            ? OsvImport.DEFAULT_ECOSYSTEMS
            : Set.copyOf(split(a.get("ecosystems")));
    Set<String> only = systemPackages(a);
    OsvImport imp = new OsvImport(ecosystems, only);
    for (String p : split(osv)) {
      Path path = Path.of(p);
      if (!Files.exists(path)) {
        throw new CliException("OSV 입력이 없다: " + path);
      }
      imp.add(path);
    }
    String built = a.get("built") != null ? a.get("built") : LocalDate.now().toString();
    VulnBundle b = imp.bundle(built);
    Path file = Path.of(target);
    if (file.getParent() != null) {
      Files.createDirectories(file.getParent());
    }
    b.writeTo(file);
    out.println(
        "번들 "
            + file
            + " — 공지 "
            + imp.records()
            + "건 읽음(철회 "
            + imp.withdrawn()
            + "건 뺌), "
            + imp.kept()
            + "줄 담음 · 데이터 기준일 "
            + b.asOf()
            + " · "
            + b.meta().get("source")
            + (only.isEmpty() ? "" : " · 시스템 패키지 " + only.size() + "개만"));
    return 0;
  }

  /** {@code --src/--db} 를 주면 그 시스템 패키지 좌표만(번들을 작게), 없으면 빈 집합 = 전부. */
  private Set<String> systemPackages(Args a) throws IOException {
    Set<String> only = new LinkedHashSet<>();
    if (a.get("src") != null || a.get("db") != null) {
      TechStack s = TechStack.of(loader.load(a), StackCommands.eol(a));
      s.items().forEach(i -> i.evidence().forEach(e -> e.coords().forEach(c -> only.add(key(c)))));
      if (only.isEmpty()) {
        throw new CliException("그 시스템에서 패키지 좌표를 찾지 못했다(pom·gradle·jar·script 근거가 없다)");
      }
      if (s.bomTable().isEmpty() && s.unversionedMaven() > 0) {
        // 이 번들로 vulns --boms 를 돌리면 스타터가 끌어오는 tomcat·jackson 등이 번들에 없어 조용히 빠진다
        err.println(
            "경고: 버전 모르는 Maven 의존성 "
                + s.unversionedMaven()
                + "곳 — BOM 표 없이 거르면 Boot·BOM 이 끌어오는 라이브러리 공지가 번들에서 빠진다."
                + " --boms <표> 를 함께 주거나 --src 없이 만든다");
      }
    }
    return only;
  }

  /**
   * {@code Maven:g:a} → {@code maven:g:a}, group 없는 {@code Maven::a} 는 그대로(OsvImport 가 artifactId 로
   * 거른다).
   */
  private static String key(String coord) {
    return coord.toLowerCase(Locale.ROOT);
  }

  private int vulns(Args a) throws IOException {
    if (StackCommands.vulnFiles(a).isEmpty()) {
      throw new CliException(
          "취약점 번들이 없다: --vuln <번들> 또는 환경 변수 SYSMRI_VULN (만들기는 sysmri vuln-bundle)");
    }
    TechStack s = TechStack.of(loader.load(a), StackCommands.eol(a));
    List<StackVuln> hits = VulnQuery.system(s, a.get("severity"), a.get("q"));
    if (a.flag("json")) {
      out.println(
          Json.write(
              VulnQuery.search(s, "system", a.get("severity"), a.get("q"), Integer.MAX_VALUE)));
      return StackCommands.expiringExit(a, s, err);
    }
    List<StackVuln> excepted = VulnQuery.excepted(s, a.get("severity"), a.get("q"));
    out.print(CliLang.in(a, () -> vulnsText(s, hits, excepted)));
    return StackCommands.expiringExit(a, s, err);
  }

  private static String vulnsText(TechStack s, List<StackVuln> hits, List<StackVuln> excepted) {
    StringBuilder b = new StringBuilder();
    b.append(
            Tr.f(
                "알려진 취약점 {0}건 · 데이터 기준일 {1} · {2}",
                hits.size(),
                String.valueOf(s.vulnAsOf()),
                s.vulnBundle().meta().getOrDefault("source", "")))
        .append('\n');
    VulnText.notes(b, s, excepted.size());
    for (StackVuln v : hits) {
      VulnText.hit(b, v);
    }
    VulnText.excepted(b, excepted);
    VulnText.expiring(b, s);
    VulnText.unused(b, s);
    return b.toString();
  }

  /** 번들 두 판 비교(D-068): 새로 걸림 → 바뀜 → 해소, 사유와 근거 위치. */
  private int diff(Args a) throws IOException {
    if (StackCommands.vulnFiles(a).isEmpty() || StackCommands.previousVulnFiles(a).isEmpty()) {
      throw new CliException(
          "vuln-diff 에는 --vuln <이번 번들> 과 --vuln-prev <지난 번들> 이 필요하다(환경 변수 SYSMRI_VULN·SYSMRI_VULN_PREV)");
    }
    TechStack s = TechStack.of(loader.load(a), StackCommands.eol(a));
    if (a.flag("json")) {
      out.println(
          Json.write(
              VulnQuery.search(s, "changes", a.get("severity"), a.get("q"), Integer.MAX_VALUE)));
      return 0;
    }
    List<VulnChanges.Change> found = VulnQuery.changes(s, a.get("severity"), a.get("q"));
    out.print(CliLang.in(a, () -> diffText(s, found)));
    return 0;
  }

  private static String diffText(TechStack s, List<VulnChanges.Change> found) {
    VulnChanges vc = s.vulnChanges();
    StringBuilder b = new StringBuilder();
    b.append(
            Tr.f(
                "취약점 번들 비교 · 지난 기준일 {0} → 이번 {1}",
                String.valueOf(vc.previous().asOf()), String.valueOf(s.vulnAsOf())))
        .append('\n');
    if (vc.reversed()) {
      b.append(Tr.t("  주의: 지난 번들의 기준일이 이번 것보다 늦다 — --vuln 과 --vuln-prev 를 바꿔 준 것 아닌가"))
          .append('\n');
    }
    var counts = vc.advisoryCounts();
    b.append(
            Tr.f(
                "  새로 걸림 {0}곳(공지 {1}건) · 바뀜 {2}곳 · 해소 {3}곳 · 그대로 {4}곳",
                count(found, VulnChanges.Kind.NEW),
                counts.get(VulnChanges.Kind.NEW),
                count(found, VulnChanges.Kind.CHANGED),
                count(found, VulnChanges.Kind.RESOLVED),
                vc.unchanged()))
        .append('\n');
    VulnChanges.Kind last = null;
    for (VulnChanges.Change c : found) {
      if (c.kind() != last) {
        last = c.kind();
        b.append("\n[").append(Tr.t(label(last))).append("]\n");
      }
      StackVuln v = c.vuln();
      Advisory ad = v.match().advisory();
      b.append("  ")
          .append(ad.severity())
          .append("  ")
          .append(ad.primaryId())
          .append("  ")
          .append(v.match().coord())
          .append(' ')
          .append(v.match().version());
      if (c.kind() != VulnChanges.Kind.RESOLVED && !v.match().fixed().isEmpty()) {
        b.append(" → ").append(Tr.f("{0} 이상", v.match().fixed()));
      }
      b.append("  (").append(CliLang.v(c.reason())).append(")\n    ").append(ad.summary());
      b.append("\n    ").append(v.location()).append('\n');
    }
    if (found.isEmpty()) {
      b.append("\n  ").append(Tr.t("바뀐 것이 없다")).append('\n');
    }
    return b.toString();
  }

  private static long count(List<VulnChanges.Change> cs, VulnChanges.Kind k) {
    return cs.stream().filter(c -> c.kind() == k).count();
  }

  static String label(VulnChanges.Kind k) {
    return switch (k) {
      case NEW -> "새로 걸림";
      case CHANGED -> "바뀜";
      case RESOLVED -> "해소";
    };
  }

  private static List<String> split(String s) {
    return Arrays.stream(s.split(",")).map(String::trim).filter(x -> !x.isEmpty()).toList();
  }
}
