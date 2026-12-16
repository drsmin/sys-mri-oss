package io.github.drsmin.sysmri.app.cli;

import io.github.drsmin.sysmri.core.contrib.Contrib;
import io.github.drsmin.sysmri.core.contrib.ContribAuthors;
import io.github.drsmin.sysmri.core.contrib.ContribConfig;
import io.github.drsmin.sysmri.core.contrib.ContribInput;
import io.github.drsmin.sysmri.core.contrib.ContribMaps;
import io.github.drsmin.sysmri.core.contrib.GitHistory;
import io.github.drsmin.sysmri.core.contrib.GitRunner;
import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.mri.MriContrib;
import io.github.drsmin.sysmri.core.text.Tr;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * {@code sysmri contrib}(D-127): 담당자·지식 분포. 형상 이력은 {@code --git <저장소 안 원문 폴더>}(없으면 {@code
 * --src}·{@code --root} 가 git 작업 트리일 때 그것) 또는 {@code --git-history <이력.txt>}(망 분리용, {@code
 * --save-history} 로 만든 것). {@code --authors} 별칭 표·{@code --anonymize}. {@code mri-report}·{@code
 * mcp}·{@code serve}·{@code server} 도 같은 옵션을 받는다. 결과서는 옵션을 줄 때만 장이 생기고, 서버·mcp 는 {@code --src} 가
 * git 작업 트리면 스스로 모은다({@link #serverInput}).
 */
final class ContribCommand {

  private static final System.Logger LOG = System.getLogger(ContribCommand.class.getName());

  private ContribCommand() {}

  static Set<String> with(Set<String> options) {
    Set<String> all = new HashSet<>(options);
    all.addAll(
        List.of(
            "git", "git-history", "save-history", "authors", "since", "period", "commit-authors"));
    all.addAll(List.of("gitlab", "project", "token-env")); // gitlab-authors(D-140)
    return Set.copyOf(all);
  }

  /** 결과서·서버용: 옵션을 준 때만(아니면 빈 입력). */
  static ContribInput input(Args a) throws IOException {
    return input(a, false);
  }

  /**
   * 서버·mcp 용(D-137): 옵션이 없어도 {@code --src}·{@code --root} 가 git 작업 트리면 이력을 모은다. 이때(옵션 없이 찾은 때)는 git
   * 이 없거나 실패해도 서버를 멈추지 않고, 까닭을 이력의 말로 남겨 웹 기여도 화면·MCP 답에 보인다. {@code --no-git} 이면 찾지 않는다.
   */
  static ContribInput serverInput(Args a) throws IOException {
    if (a.get("git") != null || a.get("git-history") != null || a.flag("no-git")) {
      return a.flag("no-git") ? input(a, false) : input(a, true);
    }
    String src = a.get("src") != null ? a.get("src") : a.get("root");
    if (src == null || !insideGit(Path.of(src))) {
      return input(a, false);
    }
    LOG.log(
        System.Logger.Level.INFO, "형상 이력(기여도) 모으는 중: " + src + " — 큰 저장소는 몇 분 걸린다(끄려면 --no-git)");
    try {
      return input(a, true);
    } catch (CliException e) {
      LOG.log(System.Logger.Level.WARNING, "기여도 탭은 비운 채 띄운다: " + e.getMessage());
      GitHistory why = new GitHistory("", 0, false, List.of(), Map.of(), List.of(e.getMessage()));
      return new ContribInput(why, authors(a), a.flag("anonymize"), period(a));
    }
  }

  /**
   * @param fallback {@code --git}·{@code --git-history} 가 없으면 {@code --src}·{@code --root} 를 저장소로 써
   *     본다
   */
  static ContribInput input(Args a, boolean fallback) throws IOException {
    GitHistory h =
        commitAuthors(a)
            .apply(
                a.get("git-history") != null
                    ? load(Path.of(a.get("git-history")))
                    : collect(a, fallback));
    if (a.get("save-history") != null && !h.empty()) {
      h.writeTo(Path.of(a.get("save-history")));
    }
    return new ContribInput(h, authors(a), a.flag("anonymize"), period(a));
  }

  /** {@code --period 시작~끝}(D-138): 사람별 기여 요약을 셀 기간. */
  private static io.github.drsmin.sysmri.core.contrib.ContribPeriod period(Args a) {
    try {
      return io.github.drsmin.sysmri.core.contrib.ContribPeriod.parse(a.get("period"));
    } catch (IllegalArgumentException e) {
      throw new CliException("--period: " + e.getMessage());
    }
  }

  private static GitHistory load(Path f) throws IOException {
    if (!Files.isRegularFile(f)) {
      throw new CliException("형상 이력 파일이 없다: " + f);
    }
    try {
      return GitHistory.load(f);
    } catch (IllegalArgumentException e) {
      throw new CliException(e.getMessage());
    }
  }

  private static GitHistory collect(Args a, boolean fallback) {
    String repo = a.get("git");
    if (repo == null && fallback) {
      String src = a.get("src") != null ? a.get("src") : a.get("root");
      repo = src != null && insideGit(Path.of(src)) ? src : null;
    }
    if (repo == null) {
      return GitHistory.none();
    }
    try {
      return GitRunner.collect(
          Path.of(repo),
          ContribConfig.of(MriReportCommand.criteria(a)),
          new GitRunner.Options(a.get("since", ""), 20000, 4));
    } catch (IOException e) {
      throw new CliException("형상 이력을 모으지 못했다(" + repo + "): " + e.getMessage());
    }
  }

  /** {@code --commit-authors}(D-140): 커밋별 실제 작성자 표(MR 스쿼시 바로잡기). */
  private static io.github.drsmin.sysmri.core.contrib.CommitAuthors commitAuthors(Args a)
      throws IOException {
    if (a.get("commit-authors") == null) {
      return io.github.drsmin.sysmri.core.contrib.CommitAuthors.none();
    }
    List<Path> files = SqlTuningCommand.paths(a.get("commit-authors"));
    for (Path f : files) {
      if (!Files.isRegularFile(f)) {
        throw new CliException("작성자 표가 없다: " + f);
      }
    }
    try {
      return io.github.drsmin.sysmri.core.contrib.CommitAuthors.load(files);
    } catch (IllegalArgumentException e) {
      throw new CliException(e.getMessage());
    }
  }

  private static ContribAuthors authors(Args a) throws IOException {
    if (a.get("authors") == null) {
      return ContribAuthors.none();
    }
    List<Path> files = SqlTuningCommand.paths(a.get("authors"));
    for (Path f : files) {
      if (!Files.isRegularFile(f)) {
        throw new CliException("별칭 표가 없다: " + f);
      }
    }
    try {
      return ContribAuthors.load(files);
    } catch (IllegalArgumentException e) {
      throw new CliException(e.getMessage());
    }
  }

  static boolean insideGit(Path dir) {
    for (Path p = dir.toAbsolutePath().normalize(); p != null; p = p.getParent()) {
      if (Files.exists(p.resolve(".git"))) {
        return true;
      }
    }
    return false;
  }

  /** {@code sysmri contrib} 의 답·표. */
  static SastCommand.Report report(CodeGraph g, Args a) throws IOException {
    ContribInput ci = input(a, true);
    if (ci.empty()) {
      throw new CliException(
          "형상 이력이 없다: --src 가 git 작업 트리가 아니면 --git <저장소 안 원문 폴더> 또는 --git-history <이력.txt> 를 준다");
    }
    Contrib c =
        MriContrib.of(MriReportCommand.input(a, g, MriReportCommand.meta(a)).withContrib(ci));
    Map<String, Object> answer =
        ContribMaps.answer(
            c,
            new ContribMaps.Filter(a.get("rule"), a.get("level"), a.get("certainty"), a.get("q")),
            a.intValue("limit", Integer.MAX_VALUE));
    Contrib.Summary s = c.summary();
    return new SastCommand.Report(
        answer,
        ContribMaps.sheets(c),
        c.byLevel(),
        "담당자·지식 분포",
        Tr.f(
                "커밋 {0}개(뺀 대량 {1}) · 사람 {2}명(활동 {3}) · 버스 팩터 {4} · 업무 묶음 {5} · 소견 {6}건 {7}",
                s.commits(),
                s.bulk(),
                s.people(),
                s.active(),
                s.busFactor(),
                c.groups().size(),
                c.findings().size(),
                SastCommand.lv(c.byLevel()))
            + (s.shallow() ? " · " + Tr.t("얕은 복제라 이력이 잘렸다") : ""));
  }
}
