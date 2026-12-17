package io.github.drsmin.sysmri.app.cli;

import io.github.drsmin.sysmri.core.fix.FixArea;
import io.github.drsmin.sysmri.core.fix.FixDecisions;
import io.github.drsmin.sysmri.core.fix.FixJson;
import io.github.drsmin.sysmri.core.fix.FixMarkdown;
import io.github.drsmin.sysmri.core.fix.FixPlan;
import io.github.drsmin.sysmri.core.fix.FixSource;
import io.github.drsmin.sysmri.core.mri.MriInput;
import io.github.drsmin.sysmri.core.text.Tr;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.Map;

/**
 * {@code sysmri fix-plan}(D-125): 코드 에이전트용 작업 지시서. 결과서와 같은 입력(기준·실측)으로 분석 세트 소견을 모아 Markdown(에이전트가
 * 읽는 판)과 옆에 JSON(기계 판독·다음 {@code --prev})을 쓴다. {@code --prev 지난.json} 이면 해소·남음·근거 바뀜·새로를 단다.
 */
final class FixPlanCommand {

  /** {@code --fail-on-new} 에 새 소견이 있을 때 종료 코드. */
  static final int NEW_EXIT = 3;

  private final PrintStream out;
  private final PrintStream err;
  private final PatternCommands.GraphLoader loader;

  FixPlanCommand(PrintStream out, PrintStream err, PatternCommands.GraphLoader loader) {
    this.out = out;
    this.err = err;
    this.loader = loader;
  }

  /** 이 명령만 받는 옵션. */
  static java.util.Set<String> with(java.util.Set<String> options) {
    java.util.Set<String> all = new java.util.HashSet<>(options);
    all.addAll(java.util.List.of("area", "cards", "decisions", "file", "fix-decisions", "unit"));
    return ContribCommand.with(all); // 담당자·지식 분포(D-127) 옵션도 여기서 — SysmriCli 줄 상한
  }

  int run(Args a) throws IOException {
    Map<String, String> meta = MriReportCommand.meta(a);
    meta.put("src", srcArgs(a));
    FixPlan plan = FixPlan.of(input(a, loader, meta), meta);
    String area = a.get("area");
    String level = a.get("level");
    int round = 1;
    if (a.get("prev") != null) {
      FixPlan prev = previous(a.get("prev"));
      // 지난 판과 같은 거르기여야 바깥 분야가 "새로" 로 잡히지 않는다
      area = area != null ? area : prev.filter().get("area");
      level = level != null ? level : prev.filter().get("level");
      round = round(prev) + 1;
      plan = plan.compare(Path.of(a.get("prev")).getFileName().toString(), prev);
    }
    try {
      plan = plan.filter(FixArea.parse(area), level).withDecisions(decisions(a));
    } catch (IllegalArgumentException e) {
      throw new CliException(e.getMessage());
    }
    plan = plan.withMeta("round", String.valueOf(round));
    FixPlan done = plan;
    FixMarkdown.Links links = links(a, area, level, round);
    // 영어 판(D-151): 본문·JSON 의 소견 문장을 쓸 때 영어로(거르기·비교는 한국어 값으로 끝낸 뒤)
    CliLang.in(
        CliLang.english(a),
        () -> {
          write(a, done, links);
          return null;
        });
    return a.flag("fail-on-new") && plan.count("new") > 0 ? NEW_EXIT : 0;
  }

  /** 결과서와 같은 입력(기준·실측) — 지침 파일(D-152)도 같은 것을 쓴다. */
  static MriInput input(Args a, PatternCommands.GraphLoader loader, Map<String, String> meta)
      throws IOException {
    return MriReportCommand.input(a, loader.load(a), meta)
        .withAgentTraces(AgentTuningCommand.traces(a))
        .withBatchHistory(SastCommand.history(a))
        .withCoverage(SastCommand.coverage(a));
  }

  private void write(Args a, FixPlan plan, FixMarkdown.Links links) throws IOException {
    FixSource src = source(a);
    String file = a.get("out");
    String md = FixMarkdown.write(plan, src, a.intValue("cards", Integer.MAX_VALUE), links);
    if (file == null) {
      out.print(md);
      out.flush();
    } else {
      Files.writeString(Path.of(file), md, StandardCharsets.UTF_8);
      err.println(Tr.f("저장: {0}", file));
      if (!links.json().isEmpty()) {
        Path json = Path.of(file).resolveSibling(links.json());
        Files.writeString(json, FixJson.write(plan, src), StandardCharsets.UTF_8);
        err.println(Tr.f("JSON: {0} — 고친 뒤 --prev {0} 로 다시 분석해 해소를 본다", json.toString()));
      }
    }
    err.println(summary(plan, src));
  }

  /** 다시 분석 명령에 넣을 것: JSON 이름·다음 판 이름({@code x.r2.md})·같은 거르기·판단 파일. */
  private static FixMarkdown.Links links(Args a, String area, String level, int round) {
    String file = a.get("out");
    String json =
        file == null || a.flag("no-json") ? "" : Path.of(jsonPath(file)).getFileName().toString();
    String base = file == null ? "fix-plan" : Path.of(file).getFileName().toString();
    base = base.replaceFirst("\\.[^.]*$", "").replaceFirst("\\.r\\d+$", "");
    StringBuilder args = new StringBuilder();
    if (area != null && !area.isBlank()) {
      args.append("--area ").append(area);
    }
    if (level != null && !level.isBlank()) {
      args.append(args.length() > 0 ? " " : "").append("--level ").append(level);
    }
    args.append(args.length() > 0 ? " " : "")
        .append("--decisions ")
        .append(a.get("decisions", "decisions.txt"));
    return new FixMarkdown.Links(json, base + ".r" + (round + 1) + ".md", args.toString());
  }

  private static int round(FixPlan prev) {
    try {
      return Integer.parseInt(prev.meta().getOrDefault("round", "1"));
    } catch (NumberFormatException e) {
      return 1;
    }
  }

  /** {@code --decisions 판단.txt}: 보고 줄 {@code ID: 오탐 — 이유}. 파일이 아직 없으면(첫 판) 빈 것. */
  static Map<String, String> decisions(Args a) throws IOException {
    String f = a.get("decisions");
    if (f == null || !Files.isRegularFile(Path.of(f))) {
      return Map.of();
    }
    return FixDecisions.parse(Files.readString(Path.of(f), StandardCharsets.UTF_8));
  }

  private static FixPlan previous(String file) throws IOException {
    try {
      return FixJson.parse(Files.readString(Path.of(file), StandardCharsets.UTF_8));
    } catch (NoSuchFileException e) {
      throw new CliException(Tr.f("지난 작업 지시서 JSON 이 없다: {0}", file));
    } catch (IllegalArgumentException e) {
      throw new CliException(file + ": " + e.getMessage());
    }
  }

  private static String summary(FixPlan p, FixSource src) {
    StringBuilder sb =
        new StringBuilder(
            Tr.f(
                "고칠 일 {0}건 / 소견 {1}건 {2}",
                p.open().size(), p.tasks().size(), SastCommand.lv(p.byLevel())));
    sb.append(' ').append(p.byArea());
    if (p.hasPrevious()) {
      sb.append(
          Tr.f(
              " · 지난 판 대비 해소 {0} · 남음 {1} · 근거 바뀜 {2} · 새로 {3}",
              p.resolved().size(), p.count("open"), p.count("changed"), p.count("new")));
    }
    if (p.count("decided") + p.count("human") > 0) {
      sb.append(Tr.f(" · 판단 끝남 {0} · 사람 확인 대기 {1}", p.count("decided"), p.count("human")));
    }
    if (!src.available()) {
      sb.append(Tr.t(" · 원문 폴더가 없어 찾을 줄·원문 조각은 뺐다(--root <원문>)"));
    }
    return sb.toString();
  }

  /** 다시 분석할 때도 같아야 하는 입력 옵션(기준·번들·실측). 확인 명령에 그대로 옮긴다. */
  private static final java.util.List<String> SAME_INPUT =
      java.util.List.of(
          "system",
          "vuln",
          "vuln-exceptions",
          "jar-hashes",
          "boms",
          "eol",
          "rules",
          "criteria",
          "group-names",
          "coverage",
          "batch-history",
          "sql-stats",
          "ddl",
          "agent-trace");

  /** 확인 명령에 그대로 넣을 원문 인자(+ 같은 입력 옵션). */
  static String srcArgs(Args a) {
    StringBuilder sb = new StringBuilder();
    if (a.get("src") != null) {
      sb.append("--src ").append(a.get("src"));
    } else {
      sb.append("--db ").append(a.get("db", "?"));
      if (a.get("snapshot") != null) {
        sb.append(" --snapshot ").append(a.get("snapshot"));
      }
    }
    for (String o : SAME_INPUT) {
      if (a.get(o) != null) {
        sb.append(" --").append(o).append(' ').append(a.get(o));
      }
    }
    return sb.toString();
  }

  static FixSource source(Args a) {
    String root = a.get("src") != null ? a.get("src") : a.get("root");
    if (root == null || !Files.isDirectory(Path.of(root))) {
      return FixSource.none();
    }
    return FixSource.of(Path.of(root).toAbsolutePath().normalize());
  }

  /** {@code x.md} → {@code x.json}. */
  static String jsonPath(String md) {
    int dot = md.lastIndexOf('.');
    int slash = Math.max(md.lastIndexOf('/'), md.lastIndexOf('\\'));
    return (dot > slash ? md.substring(0, dot) : md) + ".json";
  }
}
