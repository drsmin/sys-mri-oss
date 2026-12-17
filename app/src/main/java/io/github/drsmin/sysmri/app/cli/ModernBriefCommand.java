package io.github.drsmin.sysmri.app.cli;

import io.github.drsmin.sysmri.core.agent.TraceJson;
import io.github.drsmin.sysmri.core.fix.FixArea;
import io.github.drsmin.sysmri.core.fix.FixPlan;
import io.github.drsmin.sysmri.core.guide.GuideBuild;
import io.github.drsmin.sysmri.core.mri.MriInput;
import io.github.drsmin.sysmri.core.prompt.ModernBrief;
import io.github.drsmin.sysmri.core.prompt.PromptBundle;
import io.github.drsmin.sysmri.core.text.Tr;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * {@code sysmri modern-brief}(D-156): 거래별 Boot 3 현대화 브리프. {@code --out} 이 {@code .zip} 이면 zip 하나,
 * 폴더면 그 안에 {@code README.md}·{@code briefs.json}·{@code briefs/}, 없으면 표준 출력에 목차(또는 {@code --id} 하나의
 * 글).
 */
final class ModernBriefCommand {

  private final PrintStream out;
  private final PrintStream err;
  private final PatternCommands.GraphLoader loader;

  ModernBriefCommand(PrintStream out, PrintStream err, PatternCommands.GraphLoader loader) {
    this.out = out;
    this.err = err;
    this.loader = loader;
  }

  int run(Args a) throws IOException {
    Map<String, String> meta = MriReportCommand.meta(a);
    meta.put("src", FixPlanCommand.srcArgs(a));
    MriInput in = FixPlanCommand.input(a, loader, meta);
    FixPlan plan;
    try {
      plan =
          FixPlan.of(in, meta)
              .filter(FixArea.parse(a.get("area")), a.get("level"))
              .withDecisions(FixPlanCommand.decisions(a));
    } catch (IllegalArgumentException e) {
      throw new CliException(e.getMessage());
    }
    ModernBrief.Ask ask =
        new ModernBrief.Ask(a.intValue("limit", Integer.MAX_VALUE), a.get("id", ""));
    Map<String, String> m = new LinkedHashMap<>();
    m.put("system", a.get("system", "default"));
    if (a.get("db") != null) {
      m.put("snapshot", a.get("snapshot", "latest"));
    }
    m.put("date", a.get("date", LocalDate.now().toString()));
    m.put("src", meta.get("src"));
    String rootArg = a.get("src") != null ? a.get("src") : a.get("root");
    Path root = rootArg == null || !Files.isDirectory(Path.of(rootArg)) ? null : Path.of(rootArg);
    GuideBuild build = GuideBuild.scan(root, in.stack());
    boolean en = CliLang.english(a);
    ModernBrief b =
        CliLang.in(
            en,
            () ->
                ModernBrief.of(
                    new PromptBundle.Input(in, plan, FixPlanCommand.source(a), build, root, m),
                    ask));
    write(a, b, ask, en);
    err.println(CliLang.in(en, b::summary));
    return 0;
  }

  private void write(Args a, ModernBrief b, ModernBrief.Ask ask, boolean en) throws IOException {
    String target = a.get("out");
    if (target == null) {
      if (!ask.only().isBlank()) {
        if (b.briefs().isEmpty()) {
          throw new CliException(CliLang.in(en, () -> Tr.f("그런 거래가 없다: {0}", ask.only())));
        }
        out.print(b.briefs().get(0).markdown());
      } else {
        out.print(b.readme());
      }
      out.flush();
      return;
    }
    Path t = Path.of(target);
    if (t.getFileName() != null
        && t.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".zip")) {
      if (t.toAbsolutePath().getParent() != null) {
        Files.createDirectories(t.toAbsolutePath().getParent());
      }
      Files.write(t, b.zip());
    } else {
      for (Map.Entry<String, String> e : b.files().entrySet()) {
        Path f = t.resolve(e.getKey());
        Files.createDirectories(f.getParent());
        Files.writeString(f, e.getValue(), StandardCharsets.UTF_8);
      }
      Files.writeString(
          t.resolve(ModernBrief.INDEX_JSON),
          TraceJson.write(b.answer(false)) + "\n",
          StandardCharsets.UTF_8);
    }
    err.println(CliLang.in(en, () -> Tr.f("저장: {0}", target)));
  }
}
