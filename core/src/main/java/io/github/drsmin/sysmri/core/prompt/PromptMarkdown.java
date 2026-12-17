package io.github.drsmin.sysmri.core.prompt;

import io.github.drsmin.sysmri.core.fix.FixPlan;
import io.github.drsmin.sysmri.core.fix.FixPrompt;
import io.github.drsmin.sysmri.core.fix.FixSource;
import io.github.drsmin.sysmri.core.fix.FixTask;
import io.github.drsmin.sysmri.core.guide.GuideBuild;
import io.github.drsmin.sysmri.core.quality.QualityScan;
import io.github.drsmin.sysmri.core.text.Tr;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/** 작업 단위 프롬프트 글(D-155): 거래별·소견별 프롬프트와 목차. 문장은 {@link Tr} 로 — 영어 사전 {@code text/en/prompts.txt}. */
final class PromptMarkdown {

  /** 소견 프롬프트에 보일 관련 파일 수. */
  private static final int FILES = 12;

  /** 거래 프롬프트에 원문까지 실을 카드 수(나머지는 표로만). */
  private static final int CARDS = 15;

  private static final Pattern LOAD = Pattern.compile("AsIsRun\\.load\\(\"([^\"]+)\"\\)");

  private final FixPlan plan;
  private final FixSource src;
  private final GuideBuild build;
  private final Path root;
  private final Map<String, String> meta;
  private final Map<String, Integer> shared;

  PromptMarkdown(PromptBundle.Input in, Map<String, Integer> shared) {
    this.plan = in.plan();
    this.src = in.source();
    this.build = in.build();
    this.root = in.root();
    this.meta = in.meta();
    this.shared = shared;
  }

  // ── 소견 하나 ──────────────────────────────────────────────

  PromptBundle.Prompt finding(FixTask t, List<PromptTx> by, String file) {
    StringBuilder sb = new StringBuilder();
    sb.append("# ").append(Tr.f("작업 {0} — {1}", t.id(), FixPrompt.value(t.title()))).append("\n\n");
    head(sb);
    findingGoal(sb, t);
    Set<String> files = new LinkedHashSet<>();
    if (!t.path().isEmpty()) {
      files.add(t.path());
    }
    by.forEach(x -> files.addAll(x.files()));
    findingFiles(sb, t, files);
    List<String> asis = findingTx(sb, by);
    sb.append("## ").append(Tr.t("지시")).append("\n\n");
    sb.append(FixPrompt.of(plan, t, src)).append('\n');
    findingDone(sb, t, asis, files);
    return new PromptBundle.Prompt(
        PromptBundle.Kind.FINDING,
        t.id(),
        file,
        t.title(),
        t.level(),
        t.certainty(),
        List.of(t.id()),
        List.copyOf(files),
        asis,
        sb.toString());
  }

  private void findingGoal(StringBuilder sb, FixTask t) {
    sb.append("## ").append(Tr.t("목표")).append("\n\n");
    sb.append(
            Tr.f(
                "{0} 의 소견 {1}({2} · {3})을 업무 동작을 바꾸지 않고 해소한다.",
                FixPrompt.code(t.location()),
                FixPrompt.code(t.id()),
                FixPrompt.area(t.area()),
                FixPrompt.code(t.rule())))
        .append(' ')
        .append(
            t.inferred()
                ? Tr.t("확인 수준이 추정이다 — 먼저 맞는지 판단하고, 아니면 고치지 말고 오탐으로 보고한다.")
                : Tr.t("확인 수준이 확정이다 — 수정 방향대로 고친다."))
        .append("\n\n");
  }

  private void findingFiles(StringBuilder sb, FixTask t, Set<String> files) {
    List<String> rel = files.stream().limit(FILES).toList();
    sb.append("## ").append(Tr.t("관련 파일")).append("\n\n");
    if (rel.isEmpty()) {
      sb.append(Tr.t("- (파일 위치 없음 — 라이브러리·설정 단위 소견)")).append('\n');
    }
    for (String f : rel) {
      sb.append("- ").append(FixPrompt.code(f));
      if (f.equals(t.path())) {
        sb.append(Tr.t(" — 소견 위치"));
      } else if (shared.containsKey(f)) {
        sb.append(Tr.f(" — 거래 {0}개가 지남(바꾸면 함께 바뀜)", shared.get(f)));
      }
      sb.append('\n');
    }
    if (files.size() > rel.size()) {
      sb.append(Tr.f("- … 외 {0}개", files.size() - rel.size())).append('\n');
    }
    sb.append('\n');
  }

  private List<String> findingTx(StringBuilder sb, List<PromptTx> by) {
    List<String> asis = new ArrayList<>();
    if (!by.isEmpty()) {
      sb.append("## ").append(Tr.t("닿는 거래")).append("\n\n");
      for (PromptTx x : by) {
        sb.append("- ").append(txLabel(x));
        if (x.asis().isEmpty()) {
          sb.append(Tr.t(" — AS-IS 회귀 테스트 없음"));
        } else {
          sb.append(Tr.f(" — AS-IS 회귀 테스트 {0}", FixPrompt.code(String.join(", ", x.asis()))));
          x.asis()
              .forEach(
                  a -> {
                    if (!asis.contains(a)) {
                      asis.add(a);
                    }
                  });
        }
        sb.append('\n');
      }
      sb.append('\n');
    }
    return asis;
  }

  private void findingDone(StringBuilder sb, FixTask t, List<String> asis, Set<String> files) {
    sb.append("## ").append(Tr.t("완료 기준")).append("\n\n");
    sb.append("- [ ] ")
        .append(
            Tr.f(
                "{0} 의 findings 에 이 위치·근거가 없다(추정이면 오탐 판단도 완료)",
                FixPrompt.code(FixPrompt.verifyCli(plan, t))))
        .append('\n');
    testLines(sb, asis, List.copyOf(files));
    sb.append("- [ ] ").append(Tr.t("바뀐 파일이 위 관련 파일 안이다 — 넘으면 왜인지 보고에 적는다")).append('\n');
    sb.append("- [ ] ").append(Tr.t("끝 보고 한 줄(위 형식)")).append('\n');
  }

  // ── 거래 하나 ──────────────────────────────────────────────

  PromptBundle.Prompt transaction(PromptTx x, List<FixTask> ts, String file) {
    StringBuilder sb = new StringBuilder();
    sb.append("# ").append(Tr.f("거래 {0} — 소견 {1}건 고치기", txLabel(x), ts.size())).append("\n\n");
    head(sb);
    txGoal(sb, x, ts);
    txFlow(sb, x);
    sb.append("## ").append(Tr.t("관련 파일")).append("\n\n");
    Set<String> hitFiles = new LinkedHashSet<>();
    ts.stream().map(FixTask::path).filter(p -> !p.isEmpty()).forEach(hitFiles::add);
    Set<String> files = new LinkedHashSet<>(x.files());
    files.addAll(hitFiles);
    int sharedHere = txFiles(sb, files, ts);
    txLock(sb, x);
    txRules(sb, sharedHere);
    txFindings(sb, ts);
    txDone(sb, x, List.copyOf(hitFiles.isEmpty() ? files : hitFiles));
    List<String> ids = ts.stream().map(FixTask::id).toList();
    return new PromptBundle.Prompt(
        PromptBundle.Kind.TRANSACTION,
        x.key(),
        file,
        x.name(),
        ts.stream()
            .map(FixTask::level)
            .min(java.util.Comparator.comparingInt(PromptMarkdown::rank))
            .orElse(""),
        "",
        ids,
        List.copyOf(files),
        x.asis(),
        sb.toString());
  }

  private void txGoal(StringBuilder sb, PromptTx x, List<FixTask> ts) {
    long high = ts.stream().filter(t -> t.level().equals("높음")).count();
    sb.append("## ").append(Tr.t("목표")).append("\n\n");
    sb.append(
            Tr.f(
                "이 거래의 코드 경로에 걸린 소견 {0}건(높음 {1})을 해소한다. 같은 입력에 같은 응답·같은 테이블 변경이 그대로여야 한다 — 거래의 업무 동작은 바꾸지 않는다.",
                ts.size(), high))
        .append("\n\n");
    sb.append(Tr.f("- 진입점: {0}", FixPrompt.code(x.location()))).append('\n');
    if (!x.codes().isEmpty()) {
      sb.append(Tr.f("- 거래코드·연계 ID: {0}", FixPrompt.code(String.join(", ", x.codes()))))
          .append('\n');
    }
    if (!x.route().isEmpty()) {
      sb.append(Tr.f("- URL: {0}", FixPrompt.code(x.route()))).append('\n');
    }
    if (!x.tables().isEmpty()) {
      sb.append(Tr.f("- 테이블(CRUD): {0}", String.join(", ", x.tables()))).append('\n');
    }
    sb.append('\n');
  }

  private static void txFlow(StringBuilder sb, PromptTx x) {
    if (!x.steps().isEmpty()) {
      sb.append("## ").append(Tr.t("거래 흐름")).append("\n\n");
      int i = 0;
      for (PromptTx.StepLine s : x.steps()) {
        sb.append(++i).append(". ").append(s.stage());
        if (!s.name().isEmpty() && !s.stage().startsWith("{")) {
          sb.append(' ').append(s.name());
        }
        if (!s.location().isEmpty()) {
          sb.append(" — ").append(FixPrompt.code(s.location()));
        }
        sb.append('\n');
      }
      if (x.paths() > 1) {
        sb.append('\n')
            .append(Tr.f("(대표 경로 하나 — 이 거래의 경로 {0}개가 지나는 파일은 모두 아래 관련 파일에 있다)", x.paths()))
            .append('\n');
      }
      sb.append('\n');
    }
  }

  private int txFiles(StringBuilder sb, Set<String> files, List<FixTask> ts) {
    List<String> sharedHere = new ArrayList<>();
    for (String f : files) {
      sb.append("- ").append(FixPrompt.code(f));
      List<String> notes = new ArrayList<>();
      long n = ts.stream().filter(t -> t.path().equals(f)).count();
      if (n > 0) {
        notes.add(Tr.f("소견 {0}건", n));
      }
      if (shared.containsKey(f)) {
        notes.add(Tr.f("거래 {0}개가 지남", shared.get(f)));
        sharedHere.add(f);
      }
      if (!notes.isEmpty()) {
        sb.append(" — ").append(String.join(" · ", notes));
      }
      sb.append('\n');
    }
    sb.append('\n');
    return sharedHere.size();
  }

  private void txLock(StringBuilder sb, PromptTx x) {
    sb.append("## ").append(Tr.t("먼저: 지금 동작 고정")).append("\n\n");
    if (x.asis().isEmpty()) {
      sb.append(Tr.t("이 거래를 지키는 AS-IS 회귀 테스트가 없다. 코드를 고치기 전에 지금 동작을 기록한 회귀 JUnit 을 넣는다(D-098):"))
          .append("\n\n");
      sb.append("```\n")
          .append(
              "sysmri asis-tests "
                  + quote(x.key())
                  + Tr.f(
                      " --src <원문 폴더> --project {0} --out <작업 폴더> --legacy-cp <원본 클래스패스>",
                      module(serviceLocation(x))))
          .append("\n```\n\n");
      sb.append(Tr.t("만들 수 없으면(빌드·DB 준비가 안 됨) 고치기 전에 사람 확인 필요로 보고한다.")).append("\n\n");
    } else {
      sb.append(Tr.t("고치기 전에 아래 AS-IS 회귀 테스트를 돌려 모두 통과하는지 본다. 고친 뒤 깨지는 케이스가 동작이 바뀐 곳이다:"))
          .append("\n\n");
      for (String a : x.asis()) {
        sb.append("- ")
            .append(FixPrompt.code(a))
            .append(" — ")
            .append(FixPrompt.code(asisCommand(a)))
            .append('\n');
      }
      sb.append('\n');
    }
  }

  private void txRules(StringBuilder sb, int sharedHere) {
    sb.append("## ").append(Tr.t("규칙")).append("\n\n");
    String stack = meta.getOrDefault("stack", "");
    if (!stack.isEmpty()) {
      sb.append(Tr.f("- 대상 판 {0} — 이 판에서 컴파일되는 API 만 쓴다.", stack)).append('\n');
    }
    sb.append(Tr.t("- 위 관련 파일 안에서 고친다. 거래코드·URL·테이블·컬럼 이름과 다른 시스템과의 약속(전문·API)은 바꾸지 않는다."))
        .append('\n');
    if (sharedHere > 0) {
      sb.append(
              Tr.f("- 여러 거래가 지나는 파일({0})을 고치면 다른 거래도 바뀐다 — 고친 메서드를 다른 거래가 쓰면 보고에 적는다.", sharedHere))
          .append('\n');
    }
    sb.append(Tr.t("- 추정 소견은 입력이 어디서 오는지 코드를 따라가 맞는지 먼저 판단한다. 아니면 고치지 말고 오탐으로 보고한다.")).append('\n');
    sb.append(Tr.t("- 비밀값은 읽어 출력하거나 보고에 쓰지 않는다.")).append("\n\n");
  }

  private void txFindings(StringBuilder sb, List<FixTask> ts) {
    sb.append("## ").append(Tr.t("고칠 소견(고칠 순서)")).append("\n\n");
    sb.append(Tr.t("| ID | 중요도 | 확인 | 위치 | 제목 |")).append('\n');
    sb.append("| --- | --- | --- | --- | --- |\n");
    for (FixTask t : ts) {
      sb.append("| ")
          .append(FixPrompt.code(t.id()))
          .append(" | ")
          .append(FixPrompt.value(t.level()))
          .append(" | ")
          .append(FixPrompt.value(t.certainty()))
          .append(" | ")
          .append(FixPrompt.code(t.location()))
          .append(" | ")
          .append(cell(FixPrompt.value(t.title())))
          .append(" |\n");
    }
    sb.append('\n');
    int shown = 0;
    for (FixTask t : ts) {
      if (shown++ >= CARDS) {
        sb.append(Tr.f("(나머지 {0}건은 표의 위치로 연다 — 소견별 프롬프트에 카드가 있다)", ts.size() - CARDS))
            .append("\n\n");
        break;
      }
      FixPrompt.card(sb, plan, t, src);
    }
  }

  private void txDone(StringBuilder sb, PromptTx x, List<String> testFiles) {
    sb.append("## ").append(Tr.t("완료 기준")).append("\n\n");
    sb.append("- [ ] ").append(Tr.t("표의 소견마다 해소 또는 판단(오탐·받아들임·사람 확인 필요·못 고침)이 있다")).append('\n');
    if (x.asis().isEmpty()) {
      sb.append("- [ ] ").append(Tr.t("새로 넣은 AS-IS 회귀 테스트가 고치기 전과 뒤 모두 통과한다")).append('\n');
    }
    testLines(sb, x.asis(), testFiles);
    sb.append("- [ ] ")
        .append(
            Tr.f(
                "{0} 로 다시 분석하면 이 ID 들이 해소로 나온다",
                FixPrompt.code(
                    "sysmri fix-plan "
                        + meta.getOrDefault("src", "--src .")
                        + " --prev fix-plan.json")))
        .append('\n');
    sb.append('\n');
    sb.append("## ").append(Tr.t("보고")).append("\n\n");
    sb.append(Tr.t("소견마다 한 줄로 보고한다:")).append('\n');
    sb.append("```\n");
    sb.append(Tr.t("<ID>: 해소 — 한 일 · 확인한 법")).append('\n');
    sb.append(Tr.t("<ID>: 오탐|받아들임|사람 확인 필요|못 고침 — 이유")).append('\n');
    sb.append("```\n");
  }

  // ── 목차 ──────────────────────────────────────────────

  String index(List<PromptBundle.Prompt> ps, int findings, int transactions) {
    StringBuilder sb = new StringBuilder();
    sb.append("# ").append(Tr.t("작업 단위 프롬프트 묶음")).append("\n\n");
    sb.append(
            Tr.f(
                "시스템 {0} · {1} · 거래별 {2}개 · 소견별 {3}개 — SYS-MRI 가 분석 결과로 만들었다.",
                meta.getOrDefault("system", "default"),
                meta.getOrDefault("date", ""),
                transactions,
                findings))
        .append("\n\n");
    sb.append("## ").append(Tr.t("쓰는 법")).append("\n\n");
    sb.append(Tr.t("1. 저장소 루트에 AGENTS.md(sysmri agent-guide)를 먼저 둔다 — 프롬프트는 그 지침을 전제로 한다."))
        .append('\n');
    sb.append(Tr.t("2. 파일 하나를 통째로 코드 에이전트에 붙여 넣는다. 거래별은 한 거래의 소견을 함께, 소견별은 하나씩 고친다.")).append('\n');
    sb.append(Tr.t("3. 에이전트의 끝 보고 줄(ID: 판단 — 이유)을 판단 파일에 모으고 sysmri fix-plan --prev 로 해소를 확인한다."))
        .append("\n\n");
    List<PromptBundle.Prompt> tx =
        ps.stream().filter(p -> p.kind() == PromptBundle.Kind.TRANSACTION).toList();
    if (!tx.isEmpty()) {
      sb.append("## ").append(Tr.t("거래별")).append("\n\n");
      sb.append(Tr.t("| 파일 | 거래 | 소견 | 가장 높은 중요도 | AS-IS 회귀 테스트 |")).append('\n');
      sb.append("| --- | --- | --- | --- | --- |\n");
      for (PromptBundle.Prompt p : tx) {
        sb.append("| [")
            .append(p.file())
            .append("](")
            .append(p.file())
            .append(") | ")
            .append(cell(p.title()))
            .append(" | ")
            .append(p.tasks().size())
            .append(" | ")
            .append(FixPrompt.value(p.level()))
            .append(" | ")
            .append(p.asis().isEmpty() ? Tr.t("없음") : String.valueOf(p.asis().size()))
            .append(" |\n");
      }
      sb.append('\n');
    }
    List<PromptBundle.Prompt> fs =
        ps.stream().filter(p -> p.kind() == PromptBundle.Kind.FINDING).toList();
    if (!fs.isEmpty()) {
      sb.append("## ").append(Tr.t("소견별")).append("\n\n");
      sb.append(Tr.t("| 파일 | 중요도 | 확인 | 제목 |")).append('\n');
      sb.append("| --- | --- | --- | --- |\n");
      for (PromptBundle.Prompt p : fs) {
        sb.append("| [")
            .append(p.file())
            .append("](")
            .append(p.file())
            .append(") | ")
            .append(FixPrompt.value(p.level()))
            .append(" | ")
            .append(FixPrompt.value(p.certainty()))
            .append(" | ")
            .append(cell(FixPrompt.value(p.title())))
            .append(" |\n");
      }
      sb.append('\n');
    }
    if (tx.isEmpty() && fs.isEmpty()) {
      sb.append(Tr.t("고칠 소견이 없다.")).append('\n');
    }
    return sb.toString();
  }

  // ── 조각 ──────────────────────────────────────────────

  private void head(StringBuilder sb) {
    sb.append("> ")
        .append(
            Tr.f(
                "SYS-MRI 작업 단위 프롬프트 · 시스템 {0} · {1}. 저장소 루트에서 코드 에이전트에 그대로 붙여 넣는다. AGENTS.md 가 있으면 먼저 읽는다.",
                meta.getOrDefault("system", "default"), meta.getOrDefault("date", "")))
        .append("\n\n");
  }

  private static String txLabel(PromptTx x) {
    String k = x.key();
    return k.equals(x.name()) || x.codes().isEmpty() ? x.name() : k + " " + x.name();
  }

  /** 빌드·시험 줄과 AS-IS 회귀 테스트 줄. */
  private void testLines(StringBuilder sb, List<String> asis, List<String> files) {
    testCommand(files)
        .ifPresentOrElse(
            c ->
                sb.append("- [ ] ")
                    .append(
                        Tr.f(
                            "빌드·시험이 통과한다: {0}{1}",
                            FixPrompt.code(c.command()),
                            c.where().equals(".") ? "" : Tr.f(" ({0} 에서)", c.where())))
                    .append('\n'),
            () -> sb.append("- [ ] ").append(Tr.t("빌드·시험이 통과한다(AGENTS.md 의 명령)")).append('\n'));
    for (String a : asis) {
      sb.append("- [ ] ")
          .append(Tr.f("AS-IS 회귀 테스트가 고치기 전과 같이 통과한다: {0}", FixPrompt.code(asisCommand(a))))
          .append('\n');
    }
  }

  /** 시험 명령: 여럿이면 관련 파일이 가장 많이 든 폴더의 것(루트 명령은 마지막 후보). */
  private java.util.Optional<GuideBuild.Cmd> testCommand(List<String> files) {
    List<GuideBuild.Cmd> tests =
        build.commands().stream().filter(c -> c.kind().equals("test")).toList();
    return tests.stream()
        .max(
            java.util.Comparator.comparingLong(
                    (GuideBuild.Cmd c) ->
                        c.where().equals(".")
                            ? 0
                            : files.stream().filter(f -> f.startsWith(c.where() + "/")).count())
                .thenComparingInt(c -> -tests.indexOf(c)));
  }

  /** AS-IS 회귀 테스트 하나를 돌리는 명령(빌드 도구와 원문에서 찾은 클래스 이름으로). */
  String asisCommand(String dir) {
    String module = module(dir);
    String cls = asisClass(dir, module);
    String filter = cls.isEmpty() ? "sysmri.asis.*AsIsRegressionTest" : "sysmri.asis." + cls;
    boolean gradle =
        build.commands().stream().anyMatch(c -> c.command().contains("gradle"))
            && build.commands().stream().noneMatch(c -> c.command().startsWith("mvn"));
    if (gradle) {
      String task = module.equals(".") ? "test" : ":" + module.replace('/', ':') + ":test";
      return "./gradlew " + task + " --tests '" + filter + "'";
    }
    return (module.equals(".") ? "" : "cd " + module + " && ")
        + "mvn -q test -Dtest='"
        + filter
        + "'";
  }

  /** 원문에서 {@code AsIsRun.load("<자료 폴더>")} 를 부르는 시험 클래스 이름(못 찾으면 빈 값). */
  private String asisClass(String dir, String module) {
    if (root == null) {
      return "";
    }
    String leaf = dir.substring(dir.lastIndexOf('/') + 1);
    Path tests =
        root.resolve(module.equals(".") ? "" : module).resolve("src/test/java/sysmri/asis");
    if (!Files.isDirectory(tests)) {
      return "";
    }
    try (Stream<Path> s = Files.list(tests)) {
      for (Path p : s.sorted().toList()) {
        String name = p.getFileName().toString();
        if (!name.endsWith(".java")) {
          continue;
        }
        Matcher m = LOAD.matcher(Files.readString(p, StandardCharsets.UTF_8));
        while (m.find()) {
          if (m.group(1).equals(leaf)) {
            return name.substring(0, name.length() - 5);
          }
        }
      }
    } catch (IOException | java.io.UncheckedIOException e) {
      return "";
    }
    return "";
  }

  /** 회귀 테스트를 넣을 모듈의 근거: 서비스 단계 위치(없으면 진입점). */
  private static String serviceLocation(PromptTx x) {
    return x.steps().stream()
        .filter(s -> s.stage().equals("SERVICE") && !s.location().isEmpty())
        .map(PromptTx.StepLine::location)
        .findFirst()
        .orElse(x.location());
  }

  private static String module(String location) {
    return QualityScan.module(PromptTx.file(location)).replace("(전체)", ".");
  }

  private static String quote(String s) {
    return s.matches("[\\w.\\-:/]+") ? s : "'" + s.replace("'", "'\\''") + "'";
  }

  private static String cell(String s) {
    return s == null ? "" : s.replace("|", "\\|").replace("\n", " ");
  }

  private static int rank(String level) {
    int i = FixPlan.LEVELS.indexOf(level);
    return i < 0 ? FixPlan.LEVELS.size() : i;
  }
}
