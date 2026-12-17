package io.github.drsmin.sysmri.app.cli;

import io.github.drsmin.sysmri.core.fix.FixPlan;
import io.github.drsmin.sysmri.core.guide.AgentGuide;
import io.github.drsmin.sysmri.core.guide.GuideBuild;
import io.github.drsmin.sysmri.core.guide.GuideMarkdown;
import io.github.drsmin.sysmri.core.mri.MriInput;
import io.github.drsmin.sysmri.core.text.Tr;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * {@code sysmri agent-guide}(D-152): 분석 결과로 리포에 둘 코드 에이전트 지침 파일 {@code AGENTS.md}·{@code
 * CLAUDE.md}. {@code --out} 이 폴더면 둘 다, {@code .md} 면 그 하나({@code CLAUDE.md} 이름이면 짧은 판), 없으면 표준 출력에
 * {@code --file} 하나. 이미 있는 파일의 "사람이 적는 곳" 은 옮겨 담는다.
 */
final class AgentGuideCommand {

  private final PrintStream out;
  private final PrintStream err;
  private final PatternCommands.GraphLoader loader;

  AgentGuideCommand(PrintStream out, PrintStream err, PatternCommands.GraphLoader loader) {
    this.out = out;
    this.err = err;
    this.loader = loader;
  }

  int run(Args a) throws IOException {
    if (a.command.equals("agent-prompts")) {
      return new AgentPromptsCommand(out, err, loader).run(a); // SysmriCli 줄 상한 — 같은 줄로 나눈다
    }
    if (a.command.equals("modern-brief")) {
      return new ModernBriefCommand(out, err, loader).run(a);
    }
    Map<String, String> meta = MriReportCommand.meta(a);
    meta.put("src", FixPlanCommand.srcArgs(a));
    MriInput in = FixPlanCommand.input(a, loader, meta);
    FixPlan plan = FixPlan.of(in, meta);
    Map<String, String> m = new LinkedHashMap<>();
    m.put("system", a.get("system", "default"));
    if (a.get("db") != null) {
      m.put("snapshot", a.get("snapshot", "latest"));
    }
    m.put("date", a.get("date", LocalDate.now().toString()));
    m.put("src", meta.get("src"));
    String root = a.get("src") != null ? a.get("src") : a.get("root");
    AgentGuide g =
        AgentGuide.of(
            in, plan, GuideBuild.scan(root == null ? null : Path.of(root), in.stack()), m);
    boolean en = CliLang.english(a);
    String target = a.get("out");
    if (target == null) {
      GuideMarkdown.Kind k = kind(a.get("file"));
      out.print(CliLang.in(en, () -> GuideMarkdown.write(g, k)));
      out.flush();
      return 0;
    }
    for (Map.Entry<GuideMarkdown.Kind, Path> t : targets(a, Path.of(target)).entrySet()) {
      String md = CliLang.in(en, () -> GuideMarkdown.write(g, t.getKey()));
      Path file = t.getValue();
      boolean kept = false;
      if (Files.isRegularFile(file)) {
        String old = Files.readString(file, StandardCharsets.UTF_8);
        String merged = GuideMarkdown.keepManual(md, old);
        kept = !merged.equals(md);
        md = merged;
      }
      if (file.toAbsolutePath().getParent() != null) {
        Files.createDirectories(file.toAbsolutePath().getParent());
      }
      Files.writeString(file, md, StandardCharsets.UTF_8);
      String saved = file.toString();
      boolean keptFinal = kept;
      err.println(
          CliLang.in(
              en,
              () -> keptFinal ? Tr.f("저장: {0} (사람이 적는 곳은 그대로)", saved) : Tr.f("저장: {0}", saved)));
    }
    err.println(
        CliLang.in(
            en,
            () ->
                Tr.f(
                    "고칠 소견 {0}건(높음 {1}) · 빌드·시험 명령 {2}개 · 건드리지 않을 곳 {3}종",
                    g.openTotal(), g.high(), g.build().commands().size(), g.noTouch().size())));
    return 0;
  }

  /** {@code --out} 폴더면 둘 다(또는 {@code --file} 하나), 파일이면 이름으로 종류를 정한다. */
  private static Map<GuideMarkdown.Kind, Path> targets(Args a, Path out) {
    Map<GuideMarkdown.Kind, Path> m = new LinkedHashMap<>();
    String name = out.getFileName() == null ? "" : out.getFileName().toString();
    if (name.toLowerCase(java.util.Locale.ROOT).endsWith(".md") && !Files.isDirectory(out)) {
      GuideMarkdown.Kind k =
          a.get("file") != null
              ? kind(a.get("file"))
              : name.equalsIgnoreCase("CLAUDE.md")
                  ? GuideMarkdown.Kind.CLAUDE
                  : GuideMarkdown.Kind.AGENTS;
      m.put(k, out);
      return m;
    }
    List<GuideMarkdown.Kind> kinds = new ArrayList<>();
    if (a.get("file") == null || a.get("file").equals("both")) {
      kinds.addAll(List.of(GuideMarkdown.Kind.AGENTS, GuideMarkdown.Kind.CLAUDE));
    } else {
      kinds.add(kind(a.get("file")));
    }
    kinds.forEach(k -> m.put(k, out.resolve(k.file())));
    return m;
  }

  private static GuideMarkdown.Kind kind(String s) {
    try {
      return GuideMarkdown.Kind.of(s);
    } catch (IllegalArgumentException e) {
      throw new CliException(e.getMessage());
    }
  }
}
