package io.github.drsmin.sysmri.core.batch;

import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.tuning.Certainty;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/** 배치·스케줄 규칙 판정(D-121): 두 작업 사이(선후·겹침)와 작업 하나(온라인·중복 실행·재시작·커밋·cron·실측). {@link BatchRun} 이 부른다. */
final class BatchRules {

  /** 애플리케이션 안에서 도는 스케줄러(서버마다 따로 돈다). */
  private static final Set<String> IN_PROCESS =
      Set.of(
          SchedFact.K_SCHEDULED,
          SchedFact.K_TASK_XML,
          SchedFact.K_QUARTZ,
          SchedFact.K_NODE_CRON,
          SchedFact.K_NEST,
          SchedFact.K_APSCHEDULER,
          SchedFact.K_SCHEDULE_PY);

  private final BatchConfig cfg;
  private final Set<String> clustered;
  final List<BatchFinding> out = new ArrayList<>();

  BatchRules(BatchConfig cfg, Set<String> clustered) {
    this.cfg = cfg;
    this.clustered = clustered;
  }

  static boolean linked(BatchWork a, BatchWork b, Map<String, Set<String>> explicit) {
    Set<String> c = explicit.get(a.name);
    return (c != null && c.contains(b.name))
        || a.sbJobFacts.stream().anyMatch(b.sbJobFacts::contains);
  }

  // ── 두 작업 ──

  /** a 가 쓰고 b 가 읽는 테이블 → 선후 관계와 소견. */
  void pair(BatchWork a, BatchWork b, Map<String, Set<String>> explicit, List<Batch.Link> links) {
    List<String> shared = a.writes.stream().filter(b.reads::contains).toList();
    if (shared.isEmpty()) {
      return;
    }
    boolean named = linked(a, b, explicit);
    if (!a.timed() || !b.timed()) {
      links.add(new Batch.Link(a.name, b.name, shared, named ? "명시" : "모름", -1));
      return;
    }
    int fa = a.cron.minutes().nextSetBit(0);
    int fb = b.cron.minutes().nextSetBit(0);
    int gap = Math.floorMod(fb - fa, Cron.DAY);
    if (named) {
      links.add(new Batch.Link(a.name, b.name, shared, "명시", gap));
      return;
    }
    boolean daily = a.cron.perDay() <= 4 && b.cron.perDay() <= 4;
    String[] o = daily && a.cron.days().intersects(b.cron.days()) ? order(a, b, gap) : null;
    if (o == null) {
      links.add(new Batch.Link(a.name, b.name, shared, "시각", gap));
      return;
    }
    links.add(new Batch.Link(a.name, b.name, shared, o[0], gap));
    finding(
        BatchRule.ORDER_IMPLICIT,
        o[1],
        a.stats != null && "gap".equals(o[1]) ? Certainty.MEASURED : Certainty.INFERRED,
        b,
        hit(a.name, shared, a.name + " " + a.when() + " → " + b.name + " " + b.when(), o[2]));
  }

  /** 읽는 쪽이 이만큼(분) 안에서 먼저 돌 때만 "역순" 으로 본다. 더 멀면 앞 회차 자료를 읽는 하루 주기다. */
  static final int REVERSED_MINUTES = 120;

  /** 하루 몇 번 도는 두 작업의 시각 선후: {종류, 갈래, 설명}. 소견이 아니면(실측으로 안 겹침·하루 주기) null. */
  private static String[] order(BatchWork a, BatchWork b, int gap) {
    if (gap == 0 || gap < a.dur) {
      if (a.stats == null) {
        return new String[] {
          "겹침", "gap", "시작 차이 " + gap + "분 < 한 번 실행으로 보는 " + a.dur + "분(batch.window.minutes)"
        };
      }
      if (a.stats.max() < gap) {
        return null;
      }
      return new String[] {
        "겹침",
        "gap",
        "실측 최대 " + mins(a.stats.max()) + "(p95 " + mins(a.stats.p95()) + ") > 간격 " + gap + "분"
      };
    }
    if (Cron.DAY - gap <= REVERSED_MINUTES) {
      return new String[] {
        "역순", "reversed", b.name + " 가 " + (Cron.DAY - gap) + "분 먼저 돈다 — 전 회차 자료를 읽는다"
      };
    }
    if (gap > Cron.DAY / 2) {
      return null; // 읽는 쪽이 한참 먼저: 앞 회차 자료를 읽는 하루 주기
    }
    return new String[] {
      "시각",
      "time",
      "시작 차이 " + gap + "분" + (a.stats != null ? " · 실측 p95 " + mins(a.stats.p95()) : "")
    };
  }

  void overlap(BatchWork a, BatchWork b, Map<String, Set<String>> explicit) {
    if (!a.timed() || !b.timed() || linked(a, b, explicit)) {
      return;
    }
    List<String> shared = a.writes.stream().filter(b.writes::contains).toList();
    if (shared.isEmpty() || !a.cron.days().intersects(b.cron.days())) {
      return;
    }
    Certainty c;
    String note;
    if (!a.runs.isEmpty() && !b.runs.isEmpty()) {
      String hit = measuredOverlap(a.runs, b.runs);
      if (hit == null) {
        return;
      }
      c = Certainty.MEASURED;
      note = "실측 겹침 " + hit;
    } else if (a.active.intersects(b.active)) {
      c = Certainty.INFERRED;
      BitSet both = (BitSet) a.active.clone();
      both.and(b.active);
      note =
          "둘 다 "
              + Cron.clock(both.nextSetBit(0))
              + " 무렵 실행 중(한 번 "
              + a.dur
              + "·"
              + b.dur
              + "분으로 봄)";
    } else {
      return;
    }
    finding(
        BatchRule.WRITE_OVERLAP,
        c == Certainty.MEASURED ? "measured" : "",
        c,
        a,
        hit(b.name, shared, a.name + " " + a.when() + " · " + b.name + " " + b.when(), note));
  }

  private static String measuredOverlap(List<BatchHistory.Run> a, List<BatchHistory.Run> b) {
    for (BatchHistory.Run x : a) {
      for (BatchHistory.Run y : b) {
        if (x.start() < y.end() && y.start() < x.end()) {
          return Cron.clock(Math.max(x.startMinute(), y.startMinute()))
              + " ("
              + x.name()
              + "·"
              + y.name()
              + ")";
        }
      }
    }
    return null;
  }

  // ── 작업 하나 ──

  void onlineLock(BatchWork w, Map<String, BatchRun.Online> online) {
    if (!w.timed() || w.writes.isEmpty()) {
      return;
    }
    boolean measured = !w.runs.isEmpty();
    if (!inHours(w, cfg.online())) {
      return;
    }
    List<String> full = new ArrayList<>();
    List<String> write = new ArrayList<>();
    List<String> read = new ArrayList<>();
    Set<String> who = new TreeSet<>();
    for (String t : w.writes) {
      sortOnline(t, w, online.get(t), List.of(full, write, read), who);
    }
    if (who.isEmpty()) {
      return;
    }
    String variant = variant(full, write);
    List<String> tables = new ArrayList<>(full);
    tables.addAll(write);
    tables.addAll(read);
    String note =
        (full.isEmpty() ? "" : "조건 없는 UPDATE·DELETE: " + String.join(", ", full) + " · ")
            + "온라인 "
            + few(new ArrayList<>(who), 3)
            + (measured ? " · 실측 실행이 " + cfg.onlineText() + " 에 걸림" : "");
    finding(
        BatchRule.ONLINE_LOCK,
        variant,
        measured ? Certainty.MEASURED : Certainty.INFERRED,
        w,
        hit("", tables, w.when() + " (온라인 " + cfg.onlineText() + ")", note));
  }

  /** 온라인이 닿는 테이블을 조건 없음·온라인 쓰기·온라인 읽기 중 하나에 넣는다. */
  private static void sortOnline(
      String t, BatchWork w, BatchRun.Online o, List<List<String>> fwr, Set<String> who) {
    if (o == null || (o.writers().isEmpty() && o.readers().isEmpty())) {
      return;
    }
    who.addAll(o.writers());
    who.addAll(o.readers());
    int i = w.noWhere.contains(t) ? 0 : o.writers().isEmpty() ? 2 : 1;
    fwr.get(i).add(t);
  }

  private static String variant(List<String> full, List<String> write) {
    if (!full.isEmpty()) {
      return "full";
    }
    return write.isEmpty() ? "read" : "write";
  }

  /** 실측이 있으면 실제 실행 구간, 없으면 추정 실행 중 분이 온라인 시간대에 걸리나. */
  private static boolean inHours(BatchWork w, BitSet hours) {
    return w.runs.isEmpty()
        ? w.active.intersects(hours)
        : w.runs.stream().anyMatch(r -> touches(r, hours));
  }

  private static boolean touches(BatchHistory.Run r, BitSet hours) {
    long len = Math.max(1, (r.end() - r.start()) / 60);
    int s = r.startMinute();
    for (long i = 0; i < Math.min(len, Cron.DAY); i++) {
      if (hours.get((int) ((s + i) % Cron.DAY))) {
        return true;
      }
    }
    return false;
  }

  void clusterLock(BatchWork w) {
    if (!IN_PROCESS.contains(w.kind) || w.writes.isEmpty()) {
      return;
    }
    String lock = w.lock;
    if (lock.equals("shedlock") || lock.equals("clustered") || lock.equals("xml-lock")) {
      return;
    }
    if (w.kind.equals(SchedFact.K_QUARTZ) && clustered.contains(w.language)) {
      return;
    }
    finding(
        BatchRule.CLUSTER_LOCK,
        w.kind,
        Certainty.INFERRED,
        w,
        hit(
            "",
            new ArrayList<>(w.writes),
            w.evidence(),
            "서버(인스턴스)가 한 대면 해당 없다" + (lock.isEmpty() ? "" : " · 이 서버 안 겹침 막기(" + lock + ")만 있다")));
  }

  void overrun(BatchWork w) {
    if (!w.timed()) {
      return;
    }
    int gap = w.cron.gapMinutes();
    if (w.stats != null && w.cron.perDay() > 1 && w.stats.p95() > gap) {
      finding(
          BatchRule.OVERRUN,
          "measured",
          Certainty.MEASURED,
          w,
          hit(
              "",
              new ArrayList<>(w.writes),
              w.when(),
              "실측 p95 " + mins(w.stats.p95()) + " > 실행 간격 " + gap + "분"));
      return;
    }
    if (w.kind.equals(SchedFact.K_SCHEDULED)
        && "true".equals(w.attr(SchedFact.ASYNC))
        && !"fixedDelay".equals(w.attr(SchedFact.MODE))) {
      finding(
          BatchRule.OVERRUN,
          "async",
          Certainty.STATEMENT,
          w,
          hit("", new ArrayList<>(w.writes), w.evidence(), "@Async 라 앞 실행을 기다리지 않는다"));
      return;
    }
    if (w.kind.equals(SchedFact.K_QUARTZ)
        && w.cron.perDay() > 24
        && !w.lock.equals("disallow")
        && !w.lock.equals("concurrent-false")) {
      finding(
          BatchRule.OVERRUN,
          "quartz",
          Certainty.INFERRED,
          w,
          hit(
              "",
              new ArrayList<>(w.writes),
              w.when(),
              "@DisallowConcurrentExecution 이 보이지 않는다(간격 " + gap + "분)"));
    }
  }

  void restart(BatchWork w) {
    for (CodeNode j : w.sbJobFacts) {
      if ("false".equals(j.attributes().get(SchedFact.RESTART))) {
        finding(
            BatchRule.RESTART,
            "prevent",
            Certainty.STATEMENT,
            w,
            hit(
                "",
                List.of(),
                j.attributes().getOrDefault(SchedFact.EVIDENCE, "preventRestart"),
                "잡 " + j.name() + " 은 실패 뒤 재시작을 막았다 — 처음부터 다시 돌려도 되는지 확인"));
      }
    }
    List<String> insertOnly = new ArrayList<>();
    for (String t : w.writes) {
      Set<String> ops = w.ops.getOrDefault(t, Set.of());
      if (!ops.isEmpty()
          && ops.stream().allMatch(o -> o.equals("INSERT"))
          && !w.upsert.contains(t)) {
        insertOnly.add(t);
      }
    }
    if (!insertOnly.isEmpty()) {
      finding(
          BatchRule.RESTART,
          "insert",
          Certainty.INFERRED,
          w,
          hit(
              "",
              insertOnly,
              "INSERT 만: " + String.join(", ", insertOnly),
              "같은 작업에 MERGE·UPSERT·삭제 후 적재·NOT EXISTS 가 보이지 않는다 — 다시 돌리면 중복될 수 있다(유일 키가 막으면 해당 없음)"));
    }
  }

  void commit(BatchWork w) {
    for (CodeNode s : w.stepFacts) {
      String chunk = s.attributes().get(SchedFact.CHUNK);
      String ev = s.attributes().getOrDefault(SchedFact.EVIDENCE, "");
      if (chunk != null && chunk.matches("\\d+")) {
        long n = Long.parseLong(chunk);
        if (n <= 1) {
          finding(
              BatchRule.COMMIT_INTERVAL,
              "one",
              Certainty.STATEMENT,
              w,
              hit(s.name(), List.of(), ev, "스텝 " + s.name() + " 청크 " + n + " — 건마다 커밋"));
        } else if (n > cfg.commitMax()) {
          finding(
              BatchRule.COMMIT_INTERVAL,
              "large",
              Certainty.STATEMENT,
              w,
              hit(
                  s.name(),
                  List.of(),
                  ev,
                  "스텝 " + s.name() + " 청크 " + n + " > batch.commit.max " + cfg.commitMax()));
        }
      } else if ("true".equals(s.attributes().get(SchedFact.TASKLET)) && !w.writes.isEmpty()) {
        finding(
            BatchRule.COMMIT_INTERVAL,
            "tasklet",
            Certainty.INFERRED,
            w,
            hit(
                s.name(),
                new ArrayList<>(w.writes),
                ev,
                "스텝 " + s.name() + " 은 청크 없는 태스클릿 — 쓰기가 한 트랜잭션"));
      }
    }
  }

  void cronCheck(BatchWork w) {
    if (w.cron == null) {
      return;
    }
    if (!w.cron.ok()) {
      boolean ph = w.cron.error().contains("자리 표시자");
      finding(
          BatchRule.CRON_CHECK,
          ph ? "unresolved" : "invalid",
          Certainty.STATEMENT,
          w,
          hit("", List.of(), w.cron.text(), w.cron.error()));
      return;
    }
    if (!w.writes.isEmpty() && w.cron.gapMinutes() <= cfg.frequentMinutes()) {
      finding(
          BatchRule.CRON_CHECK,
          "frequent",
          Certainty.STATEMENT,
          w,
          hit("", new ArrayList<>(w.writes), w.cron.text(), w.when() + " 테이블을 쓴다"));
    }
  }

  void longRun(BatchWork w) {
    BatchHistory.Stats s = w.stats;
    if (s == null) {
      return;
    }
    String runs =
        "실행 "
            + s.runs()
            + "번 · p50 "
            + mins(s.p50())
            + " · p95 "
            + mins(s.p95())
            + " · 최대 "
            + mins(s.max());
    if (s.p95() > cfg.longMinutes()) {
      finding(
          BatchRule.LONG_RUN,
          "long",
          Certainty.MEASURED,
          w,
          hit(
              "",
              new ArrayList<>(w.writes),
              runs,
              "p95 > batch.long.minutes " + fmt(cfg.longMinutes()) + "분"));
    }
    BitSet hours = cfg.online();
    int start = hours.nextSetBit(0);
    long into =
        w.runs.stream()
            .filter(r -> start >= 0 && !hours.get(r.startMinute()) && touches(r, hours))
            .count();
    if (into > 0) {
      finding(
          BatchRule.LONG_RUN,
          "online",
          Certainty.MEASURED,
          w,
          hit(
              "",
              new ArrayList<>(w.writes),
              runs,
              into + "번이 온라인 시간(" + cfg.onlineText() + ") 안까지 이어졌다"));
    }
    if (s.runs() >= 5 && (double) s.failed() / s.runs() > cfg.failRate()) {
      finding(
          BatchRule.LONG_RUN,
          "failed",
          Certainty.MEASURED,
          w,
          hit(
              "",
              List.of(),
              "실패 " + s.failed() + "/" + s.runs(),
              "실패 비율 "
                  + fmt(100.0 * s.failed() / s.runs())
                  + "% > batch.fail.rate "
                  + fmt(100 * cfg.failRate())
                  + "%"));
    }
  }

  /** 소견의 나머지: 상대 작업·테이블·근거·설명. */
  private record Hit(String other, List<String> tables, String evidence, String note) {}

  private static Hit hit(String other, List<String> tables, String evidence, String note) {
    return new Hit(other, tables, evidence, note);
  }

  private void finding(BatchRule rule, String variant, Certainty c, BatchWork w, Hit h) {
    String other = h.other();
    List<String> tables = h.tables();
    String evidence = h.evidence();
    String note = h.note();
    if (cfg.off(rule)) {
      return;
    }
    out.add(
        new BatchFinding(
            rule,
            variant,
            cfg.level(rule, variant),
            c,
            w.name,
            other == null ? "" : other,
            w.location,
            new ArrayList<>(new TreeSet<>(tables)),
            evidence == null ? "" : evidence,
            note == null ? "" : note));
  }

  static String mins(double m) {
    return m >= 60 ? fmt(m / 60) + "시간" : fmt(m) + "분";
  }

  static String fmt(double d) {
    return d == Math.rint(d) ? String.valueOf((long) d) : String.format(Locale.ROOT, "%.1f", d);
  }

  static String few(List<String> xs, int max) {
    String s = String.join(", ", xs.stream().limit(max).toList());
    return xs.size() > max ? s + " 외 " + (xs.size() - max) : s;
  }
}
