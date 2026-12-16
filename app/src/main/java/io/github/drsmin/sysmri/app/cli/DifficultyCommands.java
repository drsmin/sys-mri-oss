package io.github.drsmin.sysmri.app.cli;

import io.github.drsmin.sysmri.core.difficulty.Component;
import io.github.drsmin.sysmri.core.difficulty.DifficultyMaps;
import io.github.drsmin.sysmri.core.difficulty.DifficultyResult;
import io.github.drsmin.sysmri.core.difficulty.DifficultyScorer;
import io.github.drsmin.sysmri.core.difficulty.DifficultySheets;
import io.github.drsmin.sysmri.core.difficulty.DifficultyWeights;
import io.github.drsmin.sysmri.core.difficulty.Factor;
import io.github.drsmin.sysmri.core.difficulty.ModuleScore;
import io.github.drsmin.sysmri.core.difficulty.TransactionScore;
import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.mri.MriEnglish;
import io.github.drsmin.sysmri.core.pattern.PatternClassifier;
import io.github.drsmin.sysmri.core.query.GraphQuery;
import io.github.drsmin.sysmri.core.report.Sheet;
import io.github.drsmin.sysmri.core.report.SheetWriters;
import io.github.drsmin.sysmri.core.stack.TechStack;
import io.github.drsmin.sysmri.core.text.Tr;
import io.github.drsmin.sysmri.mcp.Json;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * {@code sysmri difficulty}(FR-110~114, D-025): 거래·모듈 현대화 난이도와 근거, 현대화 순서. 가중치는 core 기본값 위에 {@code
 * --weights a.weights,b.weights} 를 겹친다. 패턴 규칙({@code --rules})·EOL 목록({@code --eol})도 점수 입력이다.
 */
final class DifficultyCommands {

  private final PrintStream out;
  private final PrintStream err;
  private final PatternCommands.GraphLoader loader;

  DifficultyCommands(PrintStream out, PrintStream err, PatternCommands.GraphLoader loader) {
    this.out = out;
    this.err = err;
    this.loader = loader;
  }

  /** 기본값 + {@code --weights} 파일들. */
  static DifficultyWeights weights(Args a) {
    List<Path> files = new ArrayList<>();
    if (a.get("weights") != null) {
      Arrays.stream(a.get("weights").split(","))
          .map(String::trim)
          .filter(s -> !s.isEmpty())
          .map(Path::of)
          .forEach(files::add);
    }
    for (Path f : files) {
      if (!Files.isRegularFile(f)) {
        throw new CliException("가중치 파일이 없다: " + f);
      }
    }
    return DifficultyWeights.load(files);
  }

  int run(Args a) throws IOException {
    CodeGraph g = loader.load(a);
    GraphQuery q = new GraphQuery(g);
    DifficultyResult r =
        new DifficultyScorer(
                q,
                new PatternClassifier(q, PatternCommands.rules(a)).classifyAll(),
                TechStack.of(g, StackCommands.eol(a)),
                weights(a))
            .score();
    if (!a.positional.isEmpty()) {
      return one(a, r, a.positional.get(0));
    }
    DifficultyMaps.Scope scope = scope(a);
    DifficultyMaps.Order order = order(a);
    String format = a.get("format", a.flag("json") ? "json" : "text");
    boolean en = CliLang.english(a);
    List<Sheet> sheets = CliLang.sheets(en, DifficultySheets.of(r));
    String title = CliLang.text(en, "현대화 난이도");
    switch (format) {
      case "json" ->
          write(
              a,
              Json.write(DifficultyMaps.scores(r, scope, order, a.intValue("limit", 1000), true))
                  + "\n");
      case "md", "markdown" ->
          write(a, MriEnglish.render(en, () -> SheetWriters.markdown(title, sheets)));
      case "html" -> write(a, MriEnglish.render(en, () -> SheetWriters.html(title, sheets)));
      case "csv" ->
          write(a, SheetWriters.csv(sheets.get(scope == DifficultyMaps.Scope.MODULE ? 1 : 0)));
      case "xlsx" -> xlsx(a, sheets);
      case "text" -> write(a, text(r, scope, order));
      default -> throw new CliException("--format 은 text·md·html·xlsx·csv·json 중 하나: " + format);
    }
    return 0;
  }

  private int one(Args a, DifficultyResult r, String entry) throws IOException {
    TransactionScore t =
        r.find(entry)
            .orElseThrow(
                () ->
                    new CliException("그 진입점의 거래가 없다: " + entry + " (sysmri difficulty 로 목록을 본다)"));
    if (a.flag("json")) {
      write(a, Json.write(DifficultyMaps.transaction(t, true)) + "\n");
      return 0;
    }
    write(a, CliLang.in(CliLang.english(a), () -> detail(r, t)));
    return 0;
  }

  /** 거래 하나의 근거(영어 판이면 {@link CliLang#in} 안에서 부른다). */
  private static String detail(DifficultyResult r, TransactionScore t) {
    StringBuilder b = new StringBuilder();
    b.append(t.entry()).append("  ").append(t.name()).append('\n');
    b.append(Tr.f("총점 {0} · 순서 {1}/{2}", t.score(), t.rank(), r.transactions().size()));
    b.append(t.quickWin() ? Tr.t(" · 빠른 성과 후보") : "").append('\n');
    b.append(componentsLine(t)).append('\n');
    Component current = null;
    for (Factor f : t.factors()) {
      if (f.component() != current) {
        current = f.component();
        b.append('\n').append(CliLang.v(current.label())).append(' ').append(t.component(current));
        b.append('\n');
      }
      if (f.count() == 0) {
        continue;
      }
      b.append(
          String.format(Tr.t("  %-24s %3d개 → %3d점"), CliLang.v(f.label()), f.count(), f.points()));
      if (!f.detail().isEmpty()) {
        b.append("  ").append(String.join(", ", f.detail()));
      }
      b.append('\n');
    }
    t.notes().forEach(n -> b.append("\n※ ").append(CliLang.v(n)).append('\n'));
    b.append('\n').append(Tr.f("가중치 {0}", r.weights().version())).append(" · ");
    b.append(CliLang.v(String.valueOf(DifficultyMaps.formula(r.weights()).get("total"))))
        .append('\n');
    return b.toString();
  }

  /** 터미널용: 현대화 순서 표 또는 모듈 표. */
  static String text(DifficultyResult r, DifficultyMaps.Scope scope, DifficultyMaps.Order order) {
    StringBuilder b = new StringBuilder();
    b.append("현대화 난이도 · 시스템 ").append(r.score()).append("점 · 거래 ");
    b.append(r.transactions().size()).append(" · 모듈 ").append(r.modules().size());
    b.append(" · 가중치 ").append(r.weights().version()).append(" · 규칙 ").append(r.rules());
    b.append('\n').append(DifficultyMaps.formula(r.weights()).get("total")).append("\n\n");
    if (scope == DifficultyMaps.Scope.MODULE) {
      List<ModuleScore> mods = new ArrayList<>(r.modules());
      if (order == DifficultyMaps.Order.HARD_FIRST) {
        java.util.Collections.reverse(mods);
      }
      for (ModuleScore m : mods) {
        b.append(
            String.format(
                "%3d  %-28s 거래 %d (%d~%d)%s%n",
                m.score(),
                m.module(),
                m.transactions(),
                m.min(),
                m.max(),
                m.shared() ? "  공유 — 영향 큼" : ""));
      }
      return b.toString();
    }
    List<TransactionScore> txs = new ArrayList<>(r.transactions());
    if (order == DifficultyMaps.Order.HARD_FIRST) {
      java.util.Collections.reverse(txs);
    }
    b.append("순서 총점  복잡 비정 의존 부채  진입점\n");
    for (TransactionScore t : txs) {
      b.append(
          String.format(
              "%4d %4d  %4d %4d %4d %4d  %s%s%n",
              t.rank(),
              t.score(),
              t.component(Component.COMPLEXITY),
              t.component(Component.IRREGULARITY),
              t.component(Component.DEPENDENCY),
              t.component(Component.DEBT),
              t.entry(),
              t.quickWin() ? "  ★빠른 성과" : ""));
    }
    b.append("\n근거: sysmri difficulty <진입점> · 모듈: --scope module · 표: --format md|html|xlsx\n");
    return b.toString();
  }

  private static String componentsLine(TransactionScore t) {
    StringBuilder b = new StringBuilder();
    for (Component c : Component.values()) {
      if (b.length() > 0) {
        b.append(" · ");
      }
      b.append(CliLang.v(c.label())).append(' ').append(t.component(c));
    }
    return b.toString();
  }

  static DifficultyMaps.Scope scope(Args a) {
    String s = a.get("scope", "transaction");
    return switch (s) {
      case "transaction", "transactions" -> DifficultyMaps.Scope.TRANSACTION;
      case "module", "modules" -> DifficultyMaps.Scope.MODULE;
      default -> throw new CliException("--scope 는 transaction·module 중 하나: " + s);
    };
  }

  static DifficultyMaps.Order order(Args a) {
    String s = a.get("order", "easy");
    return switch (s) {
      case "easy", "easy_first" -> DifficultyMaps.Order.EASY_FIRST;
      case "hard", "hard_first" -> DifficultyMaps.Order.HARD_FIRST;
      default -> throw new CliException("--order 는 easy·hard 중 하나: " + s);
    };
  }

  private void write(Args a, String body) throws IOException {
    if (a.get("out") == null) {
      out.print(body);
    } else {
      Files.writeString(Path.of(a.get("out")), body, StandardCharsets.UTF_8);
      err.println("저장: " + a.get("out"));
    }
  }

  private void xlsx(Args a, List<Sheet> sheets) throws IOException {
    if (a.get("out") == null) {
      throw new CliException("--format xlsx 는 --out <파일.xlsx> 가 필요하다");
    }
    ByteArrayOutputStream buf = new ByteArrayOutputStream();
    SheetWriters.xlsx(sheets, buf);
    Files.write(Path.of(a.get("out")), buf.toByteArray());
    err.println("저장: " + a.get("out"));
  }
}
