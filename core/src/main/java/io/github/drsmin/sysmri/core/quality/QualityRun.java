package io.github.drsmin.sysmri.core.quality;

import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.quality.QualityIndex.FileInfo;
import io.github.drsmin.sysmri.core.tuning.Certainty;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;

/** 코드 품질 판정 한 번(D-123): 크기·복잡도·중복·모듈 시험 양·거래 시험·복잡한데 시험 없는 메서드·실측 커버리지. */
final class QualityRun {

  private static final int COMPLEX_TOP = 50;
  private static final int MODULE_MIN_LOC = 200;
  private static final int COVERAGE_MIN_LINES = 20;

  private final QualityConfig cfg;
  private final QualityCoverage cov;
  private final QualityIndex ix;
  private final List<QualityFinding> out = new ArrayList<>();

  QualityRun(CodeGraph g, QualityConfig cfg, QualityCoverage cov) {
    this.cfg = cfg;
    this.cov = cov;
    this.ix = new QualityIndex(g);
  }

  Quality run() {
    List<FileInfo> code = new ArrayList<>();
    int skipped = 0;
    for (FileInfo f : ix.files.values()) {
      if (f.generated()) {
        skipped++;
      } else {
        code.add(f);
      }
    }
    QualityTests tests = new QualityTests(ix, cov);
    List<Quality.Tx> txs = tests.transactions();
    for (FileInfo f : code) {
      if (!f.test()) {
        size(f);
        hotspots(f, tests);
        coverageFile(f);
      }
    }
    List<Quality.Dup> dups = dups();
    List<Quality.Module> modules = modules(code);
    txs.forEach(this::untested);
    out.sort(
        Comparator.comparingInt((QualityFinding f) -> Quality.rank(f.level()))
            .thenComparing(QualityFinding::certainty)
            .thenComparing(QualityFinding::rule)
            .thenComparing(QualityFinding::location)
            .thenComparing(QualityFinding::target));
    return new Quality(
        summary(code, dups, skipped), txs, modules, complex(code, tests), dups, out, cov.sources());
  }

  /** 소견 대상과 위치. */
  private record Spot(String target, String location) {}

  private void add(QualityRule r, String variant, Certainty c, Spot at, String ev, String note) {
    if (!cfg.off(r)) {
      out.add(
          new QualityFinding(
              r, variant, cfg.level(r, variant), c, at.target(), at.location(), ev, note));
    }
  }

  // ── 크기·복잡도 ──

  private void size(FileInfo f) {
    for (QualityFact.Type t : f.types()) {
      String at = f.path() + ":" + t.start();
      if (t.lines() > cfg.classLines()) {
        add(
            QualityRule.CLASS_LARGE,
            t.lines() >= 2 * cfg.classLines() ? "huge" : "lines",
            Certainty.STATEMENT,
            new Spot(t.name(), at),
            t.lines() + "줄 · 메서드 " + t.methods() + "개",
            "기준 " + cfg.classLines() + "줄");
      } else if (t.methods() > cfg.classMethods()) {
        add(
            QualityRule.CLASS_LARGE,
            "methods",
            Certainty.STATEMENT,
            new Spot(t.name(), at),
            "메서드 " + t.methods() + "개 · " + t.lines() + "줄",
            "기준 " + cfg.classMethods() + "개");
      }
    }
    if (f.types().isEmpty() && !f.lang().equals("java") && f.loc() > cfg.fileLines()) {
      add(
          QualityRule.FILE_LARGE,
          "",
          Certainty.STATEMENT,
          new Spot(file(f.path()), f.path() + ":1"),
          f.loc() + "줄(코드) · 함수 " + f.functions().size() + "개",
          "기준 " + cfg.fileLines() + "줄");
    }
    for (QualityFact.Function fn : f.functions()) {
      method(f, fn);
    }
  }

  private void method(FileInfo f, QualityFact.Function fn) {
    String at = f.path() + ":" + fn.start();
    if (fn.lines() > cfg.methodLines()) {
      add(
          QualityRule.METHOD_LONG,
          fn.lines() >= 2 * cfg.methodLines() ? "huge" : "",
          Certainty.STATEMENT,
          new Spot(fn.name(), at),
          fn.lines() + "줄",
          "기준 " + cfg.methodLines() + "줄");
    }
    if (fn.complexity() > cfg.complexity()) {
      add(
          QualityRule.METHOD_COMPLEX,
          fn.complexity() >= cfg.complexityVery() ? "very" : "",
          Certainty.STATEMENT,
          new Spot(fn.name(), at),
          "순환 복잡도 " + fn.complexity() + " · " + fn.lines() + "줄",
          "기준 " + cfg.complexity());
    }
    if (fn.params() > cfg.params()) {
      add(
          QualityRule.METHOD_PARAMS,
          "",
          Certainty.STATEMENT,
          new Spot(fn.name(), at),
          "매개변수 " + fn.params() + "개",
          "기준 " + cfg.params() + "개");
    }
  }

  private static boolean untestedOnFlow(String id, QualityTests tests) {
    return id != null
        && tests.onFlow.contains(id)
        && !tests.reached.containsKey(id)
        && !tests.linked.containsKey(id);
  }

  /** 함수 몸체의 {실행, 전체} 줄. 머리 줄(def·function)은 모듈을 읽을 때 실행된 것으로 잡히는 도구(coverage.py·V8)가 있어 뺀다. */
  static int[] body(QualityCoverage cov, String path, QualityFact.Function fn) {
    return cov.range(path, fn.end() > fn.start() ? fn.start() + 1 : fn.start(), fn.end());
  }

  /** 거래 흐름 위 복잡한 메서드인데 시험이 닿지 않는다. */
  private void hotspots(FileInfo f, QualityTests tests) {
    for (QualityFact.Function fn : f.functions()) {
      if (fn.complexity() <= cfg.complexity()) {
        continue;
      }
      String id = ix.node(f.path(), fn);
      if (!untestedOnFlow(id, tests)) {
        continue;
      }
      int[] c = body(cov, f.path(), fn);
      if (c != null && c[1] > 0 && c[0] > 0) {
        continue;
      }
      boolean measured = c != null && c[1] > 0;
      add(
          QualityRule.HOTSPOT,
          "",
          measured ? Certainty.MEASURED : Certainty.INFERRED,
          new Spot(fn.name(), f.path() + ":" + fn.start()),
          "순환 복잡도 " + fn.complexity() + " · " + fn.lines() + "줄 · 거래 흐름 위",
          measured ? "커버리지 0/" + c[1] + "줄" : "시험 호출·URL 어디에도 닿지 않음");
    }
  }

  private void coverageFile(FileInfo f) {
    int[] c = cov.range(f.path(), 1, Integer.MAX_VALUE);
    if (c == null || c[1] < COVERAGE_MIN_LINES) {
      return;
    }
    double r = (double) c[0] / c[1];
    if (r < cfg.coverageMin()) {
      add(
          QualityRule.COVERAGE_LOW,
          "file",
          Certainty.MEASURED,
          new Spot(file(f.path()), f.path() + ":1"),
          "줄 커버리지 " + pct(r) + " (" + c[0] + "/" + c[1] + ")",
          "기준 " + pct(cfg.coverageMin()));
    }
  }

  // ── 거래 시험 ──

  private void untested(Quality.Tx t) {
    String target = t.name() + (t.entries().isEmpty() ? "" : " ← " + few(t.entries()));
    switch (t.state()) {
      case NONE ->
          add(
              QualityRule.TEST_NONE,
              t.writes() ? "write" : "read",
              Certainty.INFERRED,
              new Spot(target, t.location()),
              t.writes() ? "테이블을 쓰는 거래" : "조회 거래",
              "시험 호출·AS-IS 회귀 테스트·URL·이름 어디에도 이어지지 않음");
      case INDIRECT ->
          add(
              QualityRule.TEST_NONE,
              "indirect",
              Certainty.INFERRED,
              new Spot(target, t.location()),
              "아래 메서드만 시험: " + String.join(", ", t.tests()),
              "처리 메서드(입력 검증·응답 조립)는 시험이 닿지 않음");
      case NOT_RUN ->
          add(
              t.linked() ? QualityRule.COVERAGE_LOW : QualityRule.TEST_NONE,
              t.linked() ? "tx" : t.writes() ? "write" : "read",
              Certainty.MEASURED,
              new Spot(target, t.location()),
              "커버리지 " + t.coverage(),
              t.how());
      default -> {}
    }
  }

  private static String few(List<String> xs) {
    return xs.size() <= 2
        ? String.join(", ", xs)
        : xs.get(0) + ", " + xs.get(1) + " 외 " + (xs.size() - 2);
  }

  // ── 중복·모듈·요약 ──

  private List<Quality.Dup> dups() {
    List<Quality.Dup> ds = new ArrayList<>();
    for (QualityIndex.Dup d : ix.dups) {
      if (d.lines() < cfg.dupLines()) {
        continue;
      }
      ds.add(new Quality.Dup(d.lines(), d.at(), d.sample()));
      TreeSet<String> paths = new TreeSet<>();
      d.at().forEach(a -> paths.add(QualityIndex.path(a)));
      add(
          QualityRule.DUP_CODE,
          paths.size() > 1 ? "" : "same",
          Certainty.STATEMENT,
          new Spot(d.lines() + "줄 × " + d.at().size() + "곳", d.location()),
          String.join(", ", d.at()),
          d.sample());
    }
    return ds;
  }

  private List<Quality.Module> modules(List<FileInfo> code) {
    Map<String, int[]> m = new TreeMap<>();
    for (FileInfo f : code) {
      int[] v = m.computeIfAbsent(module(f.path()), k -> new int[4]);
      int i = f.test() ? 2 : 0;
      v[i]++;
      v[i + 1] += f.loc();
    }
    List<Quality.Module> out = new ArrayList<>();
    m.forEach((name, v) -> out.add(new Quality.Module(name, v[0], v[1], v[2], v[3])));
    for (Quality.Module mo : out) {
      if (mo.loc() < MODULE_MIN_LOC) {
        continue;
      }
      if (mo.testFiles() == 0) {
        add(
            QualityRule.TEST_RATIO,
            "",
            Certainty.STATEMENT,
            new Spot(mo.name(), mo.name()),
            "업무 코드 " + mo.loc() + "줄 · 시험 파일 0",
            "시험 코드가 없다");
      } else if (mo.ratio() < cfg.testRatioMin()) {
        add(
            QualityRule.TEST_RATIO,
            "low",
            Certainty.STATEMENT,
            new Spot(mo.name(), mo.name()),
            "시험 " + mo.testLoc() + "줄 / 업무 " + mo.loc() + "줄 = " + pct(mo.ratio()),
            "기준 " + pct(cfg.testRatioMin()));
      }
    }
    return out;
  }

  /** 모듈 이름: Maven·Gradle 이면 {@code src/} 앞, 아니면 전체 한 덩어리. */
  static String module(String path) {
    return QualityScan.module(path);
  }

  private Quality.Summary summary(List<FileInfo> code, List<Quality.Dup> dups, int skipped) {
    int files = 0;
    int tests = 0;
    int loc = 0;
    int testLoc = 0;
    int fns = 0;
    long cx = 0;
    int over = 0;
    for (FileInfo f : code) {
      files++;
      if (f.test()) {
        tests++;
        testLoc += f.loc();
        continue;
      }
      loc += f.loc();
      for (QualityFact.Function fn : f.functions()) {
        fns++;
        cx += fn.complexity();
        over += fn.complexity() > cfg.complexity() ? 1 : 0;
      }
    }
    int dupLines =
        QualityDup.coveredLines(dups.stream().map(Quality.Dup::at).toList()).values().stream()
            .mapToInt(Integer::intValue)
            .sum();
    int[] c = coverage(code);
    return new Quality.Summary(
        files,
        tests,
        loc,
        testLoc,
        fns,
        fns == 0 ? 0 : Math.round(cx * 10.0 / fns) / 10.0,
        over,
        dups.size(),
        dupLines,
        skipped,
        c[0],
        c[1]);
  }

  private int[] coverage(List<FileInfo> code) {
    if (cov.empty()) {
      return new int[] {-1, -1};
    }
    int covered = 0;
    int total = 0;
    for (FileInfo f : code) {
      int[] c = f.test() ? null : cov.range(f.path(), 1, Integer.MAX_VALUE);
      if (c != null) {
        covered += c[0];
        total += c[1];
      }
    }
    return new int[] {covered, total};
  }

  private List<Quality.Method> complex(List<FileInfo> code, QualityTests tests) {
    List<Quality.Method> all = new ArrayList<>();
    for (FileInfo f : code) {
      if (f.test()) {
        continue;
      }
      for (QualityFact.Function fn : f.functions()) {
        String id = ix.node(f.path(), fn);
        String tested = tested(id, tests);
        all.add(
            new Quality.Method(
                fn.name(),
                fn.lines(),
                fn.complexity(),
                fn.params(),
                tested,
                f.path() + ":" + fn.start()));
      }
    }
    all.sort(
        Comparator.comparingInt(Quality.Method::complexity)
            .reversed()
            .thenComparing(Comparator.comparingInt(Quality.Method::lines).reversed())
            .thenComparing(Quality.Method::location));
    return all.stream().limit(COMPLEX_TOP).toList();
  }

  private static String tested(String id, QualityTests tests) {
    if (id == null) {
      return "";
    }
    String origin = tests.reached.get(id);
    if (origin != null) {
      return origin.startsWith(QualityTests.BY_NAME) ? "있음(이름, 추정)" : "있음";
    }
    if (tests.linked.containsKey(id)) {
      return "있음(" + tests.linked.get(id) + ")";
    }
    return tests.onFlow.contains(id) ? "없음(거래 흐름)" : "없음";
  }

  static String pct(double r) {
    return Math.round(r * 1000) / 10.0 + "%";
  }

  private static String file(String path) {
    return path.substring(path.lastIndexOf('/') + 1);
  }
}
