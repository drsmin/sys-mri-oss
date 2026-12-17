package io.github.drsmin.sysmri.core.contrib;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.regex.Pattern;

/**
 * 사람별 기여 요약(D-138) 계산. 지식 분포({@link ContribRun})와 같은 사람 묶기·같은 뺄 파일·같은 대량 커밋 판정을 쓰고, 양(커밋·줄·파일·날)은
 * 기간 안 커밋만, 남은 줄은 지금 코드(blame) 중 기간 안 커밋이 쓴 줄로 센다.
 */
final class ContribReview {

  private static final int TOP = 3;

  /** 시험 코드 경로: src/test·test(s)/·__tests__·*Test(s).java·*_test.py·*.spec|test.ts 등. */
  private static final Pattern TEST =
      Pattern.compile(
          "(^|/)(src/test|tests?|__tests__|spec)/|(Tests?|IT)\\.(java|kt|groovy)$|(^|/)test_[^/]*\\.py$"
              + "|_test\\.(py|go)$|\\.(test|spec)\\.[jt]sx?$");

  private static final class Stat {
    int commits;
    int added;
    int deleted;
    int testAdded;
    int bulk;
    int merges;
    int estimated;
    int aiCommits;
    int aiLines;
    long first = Long.MAX_VALUE;
    long last;
    final Set<String> files = new HashSet<>();
    final Set<String> days = new HashSet<>();
    final Map<String, Integer> byFile = new HashMap<>();
  }

  /** 지식 분포 계산에서 넘겨받는 것. */
  record Facts(
      GitHistory history,
      ContribNames names,
      ContribPeriod period,
      boolean anonymize,
      Predicate<String> skip,
      Set<String> bulk,
      Set<String> active,
      Map<String, Integer> owned,
      Map<String, Set<String>> groupFiles,
      List<ContribUnits.Tx> txs,
      Function<String, String> moduleOf) {}

  private final GitHistory h;
  private final ContribNames names;
  private final ContribPeriod period;
  private final Facts x;
  private final Map<String, Stat> stats = new HashMap<>();
  private final Map<String, Map<String, int[]>> ids = new TreeMap<>();
  private final Map<String, Integer> survived = new HashMap<>();
  private final Map<String, Integer> estimatedOwned = new HashMap<>();
  private final ContribAiTally ai;

  ContribReview(Facts facts) {
    this.x = facts;
    this.h = facts.history();
    this.names = facts.names();
    this.period = facts.period();
    this.ai = new ContribAiTally(facts.names().ai(), h);
  }

  static boolean test(String path) {
    return TEST.matcher(path).find();
  }

  Contrib.Review run(String first, String last) {
    h.commits().forEach(this::commit);
    for (GitHistory.Merge m : h.merges()) {
      String who = names.id(m.name(), m.email());
      if (!names.nonHuman(who) && period.contains(m.time())) {
        stats.computeIfAbsent(who, k -> new Stat()).merges++;
      }
    }
    survivors();
    int known =
        x.owned().entrySet().stream()
            .filter(e -> !e.getKey().equals(Contrib.UNKNOWN))
            .mapToInt(Map.Entry::getValue)
            .sum();
    Map<String, String> groupOfFile = new HashMap<>();
    x.groupFiles().forEach((g, fs) -> fs.forEach(f -> groupOfFile.putIfAbsent(f, g)));
    List<Contrib.Contributor> out = new ArrayList<>();
    stats.forEach(
        (p, s) -> {
          if (s.commits > 0 || s.merges > 0 || survived.getOrDefault(p, 0) > 0) { // 대량 커밋만이면 뺀다
            out.add(contributor(p, s, known, groupOfFile));
          }
        });
    out.sort(Comparator.comparing(Contrib.Contributor::name));
    return new Contrib.Review(
        period.label(first, last), period.all(), out, identities(), ai.result());
  }

  /** 커밋 하나: 이름·메일 묶음은 늘, 양은 기간 안만. */
  private void commit(GitHistory.Commit c) {
    String who = names.id(c.name(), c.email());
    Set<String> tools = ai.tools(c.id(), c.name(), c.email());
    boolean counted = period.contains(c.time()) && !x.bulk().contains(c.id());
    if (names.nonHuman(who)) {
      if (counted && !tools.isEmpty()) {
        ai.commit(c.id(), tools, null, lines(c)); // AI 가 직접 커밋
      }
      return;
    }
    ids.computeIfAbsent(who, k -> new TreeMap<>())
        .computeIfAbsent(c.name() + "\u0000" + c.email(), k -> new int[1])[0]++;
    if (!period.contains(c.time())) {
      return;
    }
    Stat s = stats.computeIfAbsent(who, k -> new Stat());
    if (x.bulk().contains(c.id())) {
      s.bulk++;
      return;
    }
    s.commits++;
    s.first = Math.min(s.first, c.time());
    s.last = Math.max(s.last, c.time());
    s.days.add(ContribRun.date(c.time()));
    for (GitHistory.Change f : c.changes()) {
      if (x.skip().test(f.path())) {
        continue;
      }
      int a = Math.max(0, f.added());
      int d = Math.max(0, f.deleted());
      s.added += a;
      s.deleted += d;
      s.testAdded += test(f.path()) ? a : 0;
      s.files.add(f.path());
      s.byFile.merge(f.path(), a + d, Integer::sum);
      if (h.estimated(c.id())) {
        s.estimated += a + d; // 스쿼시를 나눈 조각(D-153)
      }
    }
    if (!tools.isEmpty()) { // AI 와 함께 쓴 커밋(D-154) — 사람 몫은 그대로
      int n = lines(c);
      s.aiCommits++;
      s.aiLines += n;
      ai.commit(c.id(), tools, who, n);
    }
  }

  private int lines(GitHistory.Commit c) {
    int n = 0;
    for (GitHistory.Change f : c.changes()) {
      if (!x.skip().test(f.path())) {
        n += Math.max(0, f.added()) + Math.max(0, f.deleted());
      }
    }
    return n;
  }

  /** 지금 줄 중 기간 안 커밋이 쓴 것. */
  private void survivors() {
    for (Map.Entry<String, List<GitHistory.Owned>> e : h.blame().entrySet()) {
      if (x.skip().test(e.getKey())) {
        continue;
      }
      for (GitHistory.Owned o : e.getValue()) {
        String who = names.id(o.name(), o.email());
        if (x.bulk().contains(o.commit())) {
          continue;
        }
        ai.owned(ai.tools(o.commit(), o.name(), o.email()), o.lines());
        if (names.nonHuman(who)) {
          continue;
        }
        if (period.contains(o.time())) {
          survived.merge(who, o.lines(), Integer::sum);
        }
        if (h.estimated(o.commit())) {
          estimatedOwned.merge(who, o.lines(), Integer::sum);
        }
      }
    }
  }

  private Contrib.Contributor contributor(
      String p, Stat s, int known, Map<String, String> groupOfFile) {
    int own = x.owned().getOrDefault(p, 0);
    int sv = survived.getOrDefault(p, 0);
    return new Contrib.Contributor(
        names.name(p),
        names.identities(p),
        x.active().contains(p),
        s.commits,
        s.added,
        s.deleted,
        s.files.size(),
        s.days.size(),
        s.first == Long.MAX_VALUE ? "" : ContribRun.date(s.first),
        s.last == 0 ? "" : ContribRun.date(s.last),
        sv,
        s.added == 0 ? -1 : Math.min(1.0, (double) sv / s.added),
        own,
        known == 0 ? 0 : (double) own / known,
        s.added == 0 ? -1 : (double) s.testAdded / s.added,
        x.moduleOf() == null ? List.of() : top(s.byFile, x.moduleOf()),
        x.groupFiles().isEmpty() ? List.of() : top(s.byFile, groupOfFile::get),
        touched(s.files),
        s.bulk,
        s.merges,
        s.estimated,
        estimatedOwned.getOrDefault(p, 0),
        s.aiCommits,
        s.aiLines);
  }

  /** 이름·메일 묶음(익명이면 비움). */
  private List<Contrib.Identity> identities() {
    List<Contrib.Identity> out = new ArrayList<>();
    if (x.anonymize()) {
      return out;
    }
    ids.forEach(
        (who, m) ->
            m.forEach(
                (k, n) -> {
                  String[] ne = k.split("\u0000", 2);
                  out.add(new Contrib.Identity(ne[0], ne[1], names.name(who), n[0]));
                }));
    out.sort(
        Comparator.comparing(Contrib.Identity::person)
            .thenComparing(Comparator.comparingInt(Contrib.Identity::commits).reversed())
            .thenComparing(Contrib.Identity::name));
    return out;
  }

  private int touched(Collection<String> files) {
    int n = 0;
    for (ContribUnits.Tx t : x.txs()) {
      if (t.files().stream().anyMatch(files::contains)) {
        n++;
      }
    }
    return n;
  }

  /** 바꾼 줄을 단위(모듈·묶음)로 모아 많은 순 상위 몇 개를 "이름 비율" 로. 단위 밖 파일은 비율의 분모에만 든다. */
  private static List<String> top(Map<String, Integer> byFile, Function<String, String> unitOf) {
    Map<String, Integer> m = new HashMap<>();
    int total = 0;
    for (Map.Entry<String, Integer> e : byFile.entrySet()) {
      total += e.getValue();
      String u = unitOf.apply(e.getKey());
      if (u != null) {
        m.merge(u, e.getValue(), Integer::sum);
      }
    }
    int all = total;
    return m.entrySet().stream()
        .filter(e -> e.getValue() > 0 && e.getValue() * 100L >= all) // 1% 밑은 "0%" 로 보여 뺀다
        .sorted(
            Map.Entry.<String, Integer>comparingByValue()
                .reversed()
                .thenComparing(Map.Entry.comparingByKey()))
        .limit(TOP)
        .map(
            e -> e.getKey() + " " + ContribFindings.pct(all == 0 ? 0 : (double) e.getValue() / all))
        .toList();
  }
}
