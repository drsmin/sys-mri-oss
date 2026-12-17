package io.github.drsmin.sysmri.app.cli;

import io.github.drsmin.sysmri.core.agent.TraceJson;
import io.github.drsmin.sysmri.core.fix.FixArea;
import io.github.drsmin.sysmri.core.fix.FixPlan;
import io.github.drsmin.sysmri.core.guide.GuideBuild;
import io.github.drsmin.sysmri.core.mri.MriInput;
import io.github.drsmin.sysmri.core.prompt.PromptArchive;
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
 * {@code sysmri agent-prompts}(D-155): 작업 단위 프롬프트 묶음. {@code --out} 이 {@code .zip} 이면 zip 하나, 폴더면 그
 * 안에 {@code README.md}·{@code prompts.json}·{@code transactions/}·{@code findings/}, 없으면 표준 출력에
 * 목차(또는 {@code --id} 하나의 글).
 */
final class AgentPromptsCommand {

  private final PrintStream out;
  private final PrintStream err;
  private final PatternCommands.GraphLoader loader;

  AgentPromptsCommand(PrintStream out, PrintStream err, PatternCommands.GraphLoader loader) {
    this.out = out;
    this.err = err;
    this.loader = loader;
  }

  int run(Args a) throws IOException {
    Map<String, String> meta = MriReportCommand.meta(a);
    meta.put("src", FixPlanCommand.srcArgs(a));
    MriInput in = FixPlanCommand.input(a, loader, meta);
    FixPlan plan;
    PromptBundle.Ask ask;
    try {
      plan =
          FixPlan.of(in, meta)
              .filter(FixArea.parse(a.get("area")), a.get("level"))
              .withDecisions(FixPlanCommand.decisions(a));
      ask =
          new PromptBundle.Ask(
              PromptBundle.Kind.parse(a.get("unit")),
              a.intValue("limit", Integer.MAX_VALUE),
              a.get("id", ""));
    } catch (IllegalArgumentException e) {
      throw new CliException(e.getMessage());
    }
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
    PromptBundle b =
        CliLang.in(
            en,
            () ->
                PromptBundle.of(
                    new PromptBundle.Input(in, plan, FixPlanCommand.source(a), build, root, m),
                    ask));
    write(a, b, ask, en);
    summary(b, plan, en);
    return 0;
  }

  private void write(Args a, PromptBundle b, PromptBundle.Ask ask, boolean en) throws IOException {
    String target = a.get("out");
    if (target == null) {
      if (!ask.only().isBlank()) {
        if (b.prompts().isEmpty()) {
          throw new CliException(CliLang.in(en, () -> Tr.f("그런 프롬프트가 없다: {0}", ask.only())));
        }
        out.print(b.prompts().get(0).markdown());
      } else {
        out.print(b.readme());
      }
      out.flush();
    } else {
      Path t = Path.of(target);
      if (t.getFileName() != null
          && t.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".zip")) {
        if (t.toAbsolutePath().getParent() != null) {
          Files.createDirectories(t.toAbsolutePath().getParent());
        }
        Files.write(t, PromptArchive.zip(b));
      } else {
        for (Map.Entry<String, String> e : b.files().entrySet()) {
          Path f = t.resolve(e.getKey());
          Files.createDirectories(f.getParent());
          Files.writeString(f, e.getValue(), StandardCharsets.UTF_8);
        }
        Files.writeString(
            t.resolve(PromptArchive.INDEX_JSON),
            TraceJson.write(PromptArchive.answer(b, false)) + "\n",
            StandardCharsets.UTF_8);
      }
      err.println(CliLang.in(en, () -> Tr.f("저장: {0}", target)));
    }
  }

  private void summary(PromptBundle b, FixPlan plan, boolean en) throws IOException {
    long tx = b.prompts().stream().filter(p -> p.kind() == PromptBundle.Kind.TRANSACTION).count();
    long asis =
        b.prompts().stream()
            .filter(p -> p.kind() == PromptBundle.Kind.TRANSACTION && !p.asis().isEmpty())
            .count();
    long fs = b.prompts().size() - tx;
    err.println(
        CliLang.in(
            en,
            () ->
                Tr.f(
                    "프롬프트 거래별 {0}개(AS-IS 회귀 테스트 있음 {1}) · 소견별 {2}개 — 고칠 소견 {3}건",
                    tx, asis, fs, plan.open().size())));
  }
}
