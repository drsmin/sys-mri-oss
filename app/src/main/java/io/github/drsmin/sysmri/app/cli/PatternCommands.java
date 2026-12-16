package io.github.drsmin.sysmri.app.cli;

import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.pattern.Classification;
import io.github.drsmin.sysmri.core.pattern.Flow;
import io.github.drsmin.sysmri.core.pattern.PatternClassifier;
import io.github.drsmin.sysmri.core.pattern.PatternMaps;
import io.github.drsmin.sysmri.core.pattern.PatternReview;
import io.github.drsmin.sysmri.core.pattern.PatternRules;
import io.github.drsmin.sysmri.core.pattern.Provenance;
import io.github.drsmin.sysmri.core.pattern.RulesWriter;
import io.github.drsmin.sysmri.core.pattern.Stage;
import io.github.drsmin.sysmri.core.pattern.Transaction;
import io.github.drsmin.sysmri.core.query.GraphQuery;
import io.github.drsmin.sysmri.core.text.Tr;
import io.github.drsmin.sysmri.mcp.Json;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 거래 패턴 명령(FR-80~86, D-021): {@code patterns}·{@code transaction}·{@code review-queue} 는 읽기, {@code
 * review approve|register|except} 는 사람 검토 결정을 규칙 파일({@code --rules-out})에 쓴다. 규칙은 언어 플러그인 기본 묶음 위에
 * {@code --rules a.rules,b.rules} 를 차례로 겹친다(은행 공통 → 시스템, Q-13). {@code --rules-out} 파일이 있으면 맨 뒤에
 * 겹친다.
 */
final class PatternCommands {

  /** 그래프 읽기({@code --src}·{@code --db}). */
  @FunctionalInterface
  interface GraphLoader {
    CodeGraph load(Args a) throws IOException;
  }

  private final PrintStream out;
  private final PrintStream err;
  private final GraphLoader loader;

  PatternCommands(PrintStream out, PrintStream err, GraphLoader loader) {
    this.out = out;
    this.err = err;
    this.loader = loader;
  }

  /** 기본 묶음 + {@code --rules} 파일들 + (있으면) {@code --rules-out}. */
  static PatternRules rules(Args a) throws IOException {
    List<Path> files = new ArrayList<>();
    if (a.get("rules") != null) {
      Arrays.stream(a.get("rules").split(","))
          .map(String::trim)
          .filter(s -> !s.isEmpty())
          .map(Path::of)
          .forEach(files::add);
    }
    if (a.get("rules-out") != null) {
      Path o = Path.of(a.get("rules-out"));
      if (Files.exists(o) && !files.contains(o)) {
        files.add(o);
      }
    }
    for (Path f : files) {
      if (!Files.isRegularFile(f)) {
        throw new CliException("규칙 파일이 없다: " + f);
      }
    }
    return PatternRules.load(PatternCommands.class.getClassLoader(), files);
  }

  int run(Args a) throws IOException {
    return CliLang.in(CliLang.english(a), () -> go(a));
  }

  private int go(Args a) throws IOException {
    return switch (a.command) {
      case "patterns" -> patterns(a);
      case "transaction" -> transaction(a);
      case "review-queue" -> queue(a);
      case "review" -> review(a);
      default -> throw new CliException("모르는 명령: " + a.command);
    };
  }

  private PatternClassifier classifier(Args a) throws IOException {
    PatternRules r = rules(a);
    r.problems().forEach(p -> err.println(Tr.f("경고(규칙): {0}", p)));
    return new PatternClassifier(new GraphQuery(loader.load(a)), r);
  }

  private int patterns(Args a) throws IOException {
    Classification c = classifier(a).classifyAll();
    Map<String, Object> m = PatternMaps.patterns(c, a.intValue("limit", 50));
    if (a.flag("json")) {
      out.println(Json.write(m));
      return 0;
    }
    out.println("규칙: " + c.rules().version());
    out.printf(
        "거래 %d개 · 비정형 %d%% · 검토 대기 %d건 (임계값 %d%%)%n",
        c.transactions().size(),
        c.irregularPercent(),
        c.reviewQueue(c.rules().threshold()).size(),
        c.rules().threshold());
    for (Classification.PatternStat s : c.stats()) {
      out.printf(
          "  %s %s — 거래 %d (완전 %d) · 평균 %d%%%n      %s%n",
          s.pattern().id(),
          s.pattern().name(),
          s.transactions(),
          s.full(),
          s.averageRate(),
          Stage.format(s.pattern().stages()));
    }
    c.unclassified().forEach(t -> out.println(Tr.f("  미분류 {0} — {1}", t.entry(), signatures(t))));
    return 0;
  }

  private int transaction(Args a) throws IOException {
    PatternClassifier k = classifier(a);
    Transaction t = k.classify(k.resolveEntry(need(a, 0, "진입점")));
    int threshold = a.intValue("threshold", k.rules().threshold());
    if (a.flag("json")) {
      out.println(Json.write(PatternMaps.transaction(t, threshold)));
      return 0;
    }
    out.println(line(t, threshold));
    for (Flow f : t.flows()) {
      out.println(Tr.f("  관측  {0}  (경로 {1}, {2})", f.signature(), f.paths(), f.codes()));
      if (f.match() != null) {
        out.println(
            Tr.f(
                "  기대  {0} {1}",
                f.match().pattern().id(), Stage.format(f.match().pattern().stages())));
        f.match()
            .deviations()
            .forEach(
                d ->
                    out.println(
                        "  ✗ "
                            + CliLang.v(d.label())
                            + (d.location().isEmpty() ? "" : "  " + d.location())));
      }
      f.steps()
          .forEach(s -> out.println("    " + s.stage() + "  " + s.ref() + "  " + s.location()));
    }
    return 0;
  }

  private int queue(Args a) throws IOException {
    PatternClassifier k = classifier(a);
    Classification c = k.classifyAll();
    int threshold = a.intValue("threshold", k.rules().threshold());
    List<Transaction> q = c.reviewQueue(threshold);
    if (a.flag("json")) {
      Map<String, Object> m = new LinkedHashMap<>();
      m.put("rules", c.rules().version());
      m.put("threshold", threshold);
      m.put("total", q.size());
      m.put("items", q.stream().map(t -> PatternMaps.summary(t, threshold)).toList());
      out.println(Json.write(m));
      return 0;
    }
    out.println(
        Tr.f(
            "검토 대기 {0}건 / 거래 {1} · 규칙 {2}",
            q.size(), c.transactions().size(), c.rules().version()));
    q.forEach(t -> out.println("  " + line(t, threshold)));
    return 0;
  }

  private int review(Args a) throws IOException {
    String action = need(a, 0, "검토 동작(approve|register|except)");
    String target = need(a, 1, action.equals("register") ? "패턴 id" : "진입점");
    if (a.get("rules-out") == null) {
      throw new CliException("--rules-out <규칙 파일> 이 필요하다 — 검토 결정을 쓸 시스템 규칙 파일");
    }
    Path file = Path.of(a.get("rules-out"));
    Provenance p = PatternReview.now(a.get("by", System.getProperty("user.name")), a.get("why"));
    PatternReview review = new PatternReview(classifier(a), new RulesWriter(file));
    switch (action) {
      case "approve" ->
          review
              .approveVariant(target, a.get("pattern"), p)
              .forEach(w -> out.println(Tr.f("승인 변형 {0}", w)));
      case "except" -> {
        review.except(target, p);
        out.println(Tr.f("예외 표시 {0}", target));
      }
      case "register" -> {
        String stages = a.get("stages");
        if (stages == null) {
          throw new CliException("--stages \"A > B > C\" 가 필요하다");
        }
        review.register(target, a.get("name", target), a.get("group", ""), stages, p);
        out.println(Tr.f("정식 패턴 등록 {0}: {1}", target, stages));
      }
      default -> throw new CliException("모르는 검토 동작: " + action + " (approve|register|except)");
    }
    out.println(Tr.f("기록: {0} — 다음 분류부터 반영된다(다시 분석할 필요 없음)", file.toString()));
    return 0;
  }

  private static String line(Transaction t, int threshold) {
    String review =
        t.needsReview(threshold)
            ? Tr.f(" 검토 {0}", t.reasons(threshold).toString())
            : t.exemption() != null ? Tr.t(" 예외") : "";
    return t.entry()
        + "  "
        + (t.patternId() == null ? "-" : t.patternId())
        + " "
        + t.level()
        + " "
        + t.rate()
        + "%"
        + review;
  }

  private static String signatures(Transaction t) {
    return t.flows().isEmpty()
        ? Tr.t("(테이블까지 경로 없음)")
        : String.join(" | ", t.flows().stream().map(Flow::signature).toList());
  }

  private static String need(Args a, int index, String what) {
    if (a.positional.size() <= index) {
      throw new CliException(what + " 이(가) 필요하다");
    }
    return a.positional.get(index);
  }
}
