package io.github.drsmin.sysmri.core.contrib;

import io.github.drsmin.sysmri.core.model.CodeGraph;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Function;

/** 담당자·지식 분포 계산(D-127). 사람은 묶음 id 로 셈하고, 이름(익명이면 "개발자 A")은 {@link ContribNames} 가 붙인다. */
final class ContribRun {

  private static final int OWNERS = 3;
  private static final int HOTSPOTS = 30;
  private static final int SUBJECT = 80;
  private static final double COMMON = 0.3;

  /** 사람별 셈. */
  private static final class Stat {
    int commits;
    int added;
    int deleted;
    long first = Long.MAX_VALUE;
    final Set<String> files = new HashSet<>();
    final Set<String> days = new HashSet<>();
  }

  private final CodeGraph g;
  private final GitHistory h;
  private final ContribConfig cfg;
  private final ContribNames names;
  private final Function<String, String> groupOf;
  private final List<String> moduleRoots;
  private final Set<String> generated;
  private final long activeFrom;
  private final long churnFrom;
  private final ContribPeriod period;

  private final Map<String, String> bulk = new HashMap<>();
  private final Map<String, Stat> stats = new HashMap<>();
  private final Map<String, Long> lastCommit = new HashMap<>();
  private final Map<String, Map<String, Integer>> owners = new TreeMap<>();
  private final Map<String, Set<String>> recentCommits = new HashMap<>();
  private final Map<String, Set<String>> recentAuthors = new HashMap<>();
  private final Map<String, Long> lastTouch = new HashMap<>();
  private final Set<String> active = new TreeSet<>();
  private int counted;
  private long first = Long.MAX_VALUE;

  ContribRun(
      CodeGraph g, GitHistory h, ContribConfig cfg, ContribAuthors authors, Contrib.Scope scope) {
    this.period = scope.period();
    this.g = g;
    this.h = h == null ? GitHistory.none() : h;
    this.cfg = cfg;
    this.names = new ContribNames(this.h, cfg, authors == null ? ContribAuthors.none() : authors);
    this.groupOf = scope.groupOf();
    this.moduleRoots = scope.modules();
    this.generated = ContribUnits.generated(g);
    this.activeFrom = this.h.headTime() - cfg.activeDays() * 86400L;
    this.churnFrom = this.h.headTime() - cfg.churnDays() * 86400L;
  }

  Contrib run() {
    if (h.empty()) {
      return new Contrib(
          new Contrib.Summary(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, "", "", false),
          List.of(),
          List.of(),
          List.of(),
          List.of(),
          List.of(),
          List.of(),
          List.of(),
          h.notes(), // 모으지 못한 까닭(git 없음 등, D-137)
          null);
    }
    h.commits().forEach(this::commit);
    blame();
    Map<String, Integer> all = sum(owners.keySet());
    Set<String> people = new TreeSet<>(stats.keySet());
    all.keySet().stream().filter(k -> !k.equals(Contrib.UNKNOWN)).forEach(people::add);
    people.stream().filter(p -> lastCommit.getOrDefault(p, 0L) >= activeFrom).forEach(active::add);
    names.finish(people, all, p -> stats.containsKey(p) ? stats.get(p).commits : 0);

    List<ContribUnits.Tx> txs = ContribUnits.transactions(g);
    Map<String, Set<String>> groupFiles = new TreeMap<>();
    Map<String, Boolean> groupWrites = new HashMap<>();
    if (groupOf != null) {
      for (ContribUnits.Tx t : txs) {
        String n = groupOf.apply(t.entryFile());
        groupFiles.computeIfAbsent(n, k -> new TreeSet<>()).addAll(t.files());
        groupWrites.merge(n, t.writes(), Boolean::logicalOr);
      }
      common(groupFiles);
    }
    List<Contrib.Unit> groups = units("업무 묶음", groupFiles, groupWrites);
    List<Contrib.Unit> modules = units("모듈", moduleFiles(), Map.of());
    List<Contrib.Unit> transactions = transactions(txs);
    List<Contrib.Person> ps = people(people, all, groupFiles);
    List<Contrib.FileStat> hot = hotspots();
    Contrib.Summary summary = summary(people, all);
    List<String> notes = new ArrayList<>(h.notes());
    if (h.shallow()) {
      notes.add("얕은 복제(shallow clone)라 이력이 잘렸다 — git fetch --unshallow 로 다시 모은다");
    }
    if (estimatedOwned > 0 && summary.knownLines() > 0) {
      notes.add( // D-153: 스쿼시를 나눈 몫은 관측이 아니다
          "주인 아는 지금 줄 "
              + summary.knownLines()
              + "줄 중 "
              + estimatedOwned
              + "줄("
              + ContribFindings.pct((double) estimatedOwned / summary.knownLines())
              + ")은 스쿼시 커밋을 원래 작성자별로 나눈 추정 주인이다");
    }
    List<Contrib.Unit> both = new ArrayList<>(groups);
    both.addAll(modules);
    List<ContribFinding> findings = new ContribFindings(cfg, summary, ps, both, hot).all();
    Contrib.Review review = review(all, groupFiles, txs, summary, notes);
    return new Contrib(
        summary,
        ps,
        groups,
        modules,
        transactions,
        hot.stream().limit(HOTSPOTS).toList(),
        excluded(),
        findings,
        notes,
        review);
  }

  /** 사람별 기여 요약(D-138)과 기간이 모은 이력보다 앞설 때의 말. */
  private Contrib.Review review(
      Map<String, Integer> all,
      Map<String, Set<String>> groupFiles,
      List<ContribUnits.Tx> txs,
      Contrib.Summary summary,
      List<String> notes) {
    Contrib.Review review =
        new ContribReview(
                new ContribReview.Facts(
                    h,
                    names,
                    period,
                    cfg.anonymize(),
                    this::skip,
                    bulk.keySet(),
                    active,
                    all,
                    groupFiles,
                    txs,
                    moduleFiles().isEmpty() ? null : this::module))
            .run(summary.from(), summary.to());
    if (!period.all()
        && period.from() != null
        && first != Long.MAX_VALUE
        && period.from().isBefore(java.time.LocalDate.parse(date(first)))) {
      notes.add(
          "기간 시작("
              + period.from()
              + ")이 모은 이력의 첫 커밋("
              + date(first)
              + ")보다 앞이다 — 이력을 --since 로 잘라 모았거나 얕은 복제면 그 앞은 세지 않았다");
    }
    return review;
  }

  /** 커밋 하나: 사람 아님은 버리고, 대량 커밋은 까닭만 적고, 나머지는 사람·파일별로 센다. */
  private void commit(GitHistory.Commit c) {
    first = Math.min(first, c.time());
    String who = names.id(c.name(), c.email());
    if (names.nonHuman(who)) {
      return;
    }
    lastCommit.merge(who, c.time(), Math::max);
    String why = ContribBulk.reason(c, cfg);
    if (why != null) {
      bulk.put(c.id(), why);
      return;
    }
    counted++;
    Stat s = stats.computeIfAbsent(who, k -> new Stat());
    s.commits++;
    s.first = Math.min(s.first, c.time());
    s.days.add(date(c.time()));
    for (GitHistory.Change f : c.changes()) {
      if (skip(f.path())) {
        continue;
      }
      s.added += Math.max(0, f.added());
      s.deleted += Math.max(0, f.deleted());
      s.files.add(f.path());
      lastTouch.merge(f.path(), c.time(), Math::max);
      if (c.time() >= churnFrom) {
        recentCommits.computeIfAbsent(f.path(), k -> new HashSet<>()).add(c.id());
        recentAuthors.computeIfAbsent(f.path(), k -> new HashSet<>()).add(who);
      }
    }
  }

  /** 스쿼시를 나눈 추정 주인의 지금 줄 수(D-153). */
  private int estimatedOwned;

  private boolean skip(String path) {
    return ContribBulk.skip(path, cfg) || generated.contains(path);
  }

  /** 지금 줄의 주인. 사람 아님·대량 커밋의 줄은 주인 모름. */
  private void blame() {
    for (Map.Entry<String, List<GitHistory.Owned>> e : h.blame().entrySet()) {
      if (skip(e.getKey())) {
        continue;
      }
      Map<String, Integer> m = new TreeMap<>();
      for (GitHistory.Owned o : e.getValue()) {
        String who = names.id(o.name(), o.email());
        boolean unknown = names.nonHuman(who) || bulk.containsKey(o.commit());
        m.merge(unknown ? Contrib.UNKNOWN : who, o.lines(), Integer::sum);
        if (!unknown && h.estimated(o.commit())) {
          estimatedOwned += o.lines();
        }
      }
      owners.put(e.getKey(), m);
    }
  }

  private List<Contrib.Unit> units(
      String kind, Map<String, Set<String>> files, Map<String, Boolean> writes) {
    List<Contrib.Unit> out = new ArrayList<>();
    files.forEach((n, fs) -> out.add(unit(kind, n, fs, writes.getOrDefault(n, false))));
    out.removeIf(u -> u.lines() == 0);
    out.sort(
        Comparator.comparingInt(Contrib.Unit::lines).reversed().thenComparing(Contrib.Unit::name));
    return out;
  }

  private Map<String, Set<String>> moduleFiles() {
    Map<String, Set<String>> m = new TreeMap<>();
    if (moduleRoots.stream().filter(r -> !r.equals(".")).count() > 1) {
      for (String f : owners.keySet()) {
        m.computeIfAbsent(module(f), k -> new TreeSet<>()).add(f);
      }
    }
    return m;
  }

  private List<Contrib.Unit> transactions(List<ContribUnits.Tx> txs) {
    Map<String, Set<String>> files = new LinkedHashMap<>();
    Map<String, Boolean> writes = new HashMap<>();
    for (ContribUnits.Tx t : txs) {
      files.computeIfAbsent(t.name(), k -> new TreeSet<>()).addAll(t.files());
      writes.merge(t.name(), t.writes(), Boolean::logicalOr);
    }
    common(files);
    List<Contrib.Unit> out = units("거래", files, writes);
    out.sort(
        Comparator.comparing((Contrib.Unit u) -> !u.writes())
            .thenComparing(Comparator.comparingInt(Contrib.Unit::lines).reversed())
            .thenComparing(Contrib.Unit::name));
    return out;
  }

  private List<Contrib.Person> people(
      Set<String> people, Map<String, Integer> all, Map<String, Set<String>> groupFiles) {
    Map<String, Map<String, Integer>> byGroup = new HashMap<>();
    groupFiles.forEach(
        (n, fs) ->
            sum(fs).forEach((p, l) -> byGroup.computeIfAbsent(p, k -> new HashMap<>()).put(n, l)));
    int known =
        all.values().stream().mapToInt(Integer::intValue).sum()
            - all.getOrDefault(Contrib.UNKNOWN, 0);
    List<Contrib.Person> ps = new ArrayList<>();
    for (String p : people) {
      Stat s = stats.getOrDefault(p, new Stat());
      int own = all.getOrDefault(p, 0);
      ps.add(
          new Contrib.Person(
              names.name(p),
              names.identities(p),
              s.commits,
              s.added,
              s.deleted,
              s.files.size(),
              s.days.size(),
              s.first == Long.MAX_VALUE ? "" : date(s.first),
              date(lastCommit.getOrDefault(p, 0L)),
              active.contains(p),
              own,
              known == 0 ? 0 : (double) own / known,
              top(byGroup.getOrDefault(p, Map.of()))));
    }
    ps.sort(
        Comparator.comparingInt(Contrib.Person::owned)
            .reversed()
            .thenComparing(Comparator.comparingInt(Contrib.Person::commits).reversed())
            .thenComparing(Contrib.Person::name));
    return ps;
  }

  private static List<String> top(Map<String, Integer> m) {
    return m.entrySet().stream()
        .sorted(
            Map.Entry.<String, Integer>comparingByValue()
                .reversed()
                .thenComparing(Map.Entry.comparingByKey()))
        .limit(3)
        .map(Map.Entry::getKey)
        .toList();
  }

  /** 최근 바뀐 원문 파일(커밋 많은 순). */
  private List<Contrib.FileStat> hotspots() {
    Map<String, Integer> cx = ContribUnits.complexity(g);
    List<Contrib.FileStat> hot = new ArrayList<>();
    for (Map.Entry<String, Set<String>> e : recentCommits.entrySet()) {
      Map<String, Integer> o = owners.get(e.getKey());
      if (o == null) {
        continue; // 원문 파일만(README·빌드 밖 문서는 뺀다)
      }
      hot.add(
          new Contrib.FileStat(
              e.getKey(),
              e.getValue().size(),
              recentAuthors.get(e.getKey()).size(),
              o.values().stream().mapToInt(Integer::intValue).sum(),
              cx.getOrDefault(e.getKey(), 0),
              owners(o).stream().findFirst().orElse(null),
              date(lastTouch.getOrDefault(e.getKey(), 0L))));
    }
    hot.sort(
        Comparator.comparingInt(Contrib.FileStat::commits)
            .reversed()
            .thenComparing(Comparator.comparingInt(Contrib.FileStat::complexity).reversed())
            .thenComparing(Contrib.FileStat::path));
    return hot;
  }

  private List<Contrib.Excluded> excluded() {
    List<Contrib.Excluded> ex = new ArrayList<>();
    for (GitHistory.Commit c : h.commits()) {
      String why = bulk.get(c.id());
      if (why == null) {
        continue;
      }
      String s = c.subject();
      ex.add(
          new Contrib.Excluded(
              c.id().substring(0, Math.min(8, c.id().length())),
              date(c.time()),
              names.name(names.id(c.name(), c.email())),
              c.changes().size(),
              c.lines(),
              why,
              s.length() > SUBJECT ? s.substring(0, SUBJECT) + "…" : s));
    }
    return ex;
  }

  private Contrib.Summary summary(Set<String> people, Map<String, Integer> all) {
    int total = all.values().stream().mapToInt(Integer::intValue).sum();
    int unknown = all.getOrDefault(Contrib.UNKNOWN, 0);
    int known = total - unknown;
    int activeLines =
        all.entrySet().stream()
            .filter(e -> active.contains(e.getKey()))
            .mapToInt(Map.Entry::getValue)
            .sum();
    return new Contrib.Summary(
        h.commits().size(),
        counted,
        bulk.size(),
        people.size(),
        active.size(),
        owners.size(),
        total,
        unknown,
        busFactor(all, known),
        known == 0 ? 0 : (double) activeLines / known,
        first == Long.MAX_VALUE ? "" : date(first),
        date(h.headTime()),
        h.shallow());
  }

  /** 여러 단위(묶음·거래) 대부분에 닿는 공통 파일은 단위에서 뺀다 — 공통 도우미 주인이 모든 묶음의 주인으로 보이지 않게. */
  private static void common(Map<String, Set<String>> units) {
    if (units.size() < 3) {
      return;
    }
    Map<String, Integer> n = new HashMap<>();
    units.values().forEach(fs -> fs.forEach(f -> n.merge(f, 1, Integer::sum)));
    int limit = Math.max(3, (int) Math.ceil(units.size() * COMMON));
    Set<String> common = new HashSet<>();
    n.forEach(
        (f, c) -> {
          if (c >= limit) {
            common.add(f);
          }
        });
    units.values().forEach(fs -> fs.removeAll(common));
  }

  private String module(String f) {
    String best = "";
    for (String r : moduleRoots) {
      if (!r.equals(".") && f.startsWith(r + "/") && r.length() > best.length()) {
        best = r;
      }
    }
    return best.isEmpty() ? "(루트)" : best;
  }

  private Map<String, Integer> sum(java.util.Collection<String> files) {
    Map<String, Integer> m = new HashMap<>();
    for (String f : files) {
      owners.getOrDefault(f, Map.of()).forEach((p, l) -> m.merge(p, l, Integer::sum));
    }
    return m;
  }

  private Contrib.Unit unit(String kind, String name, Set<String> fs, boolean writes) {
    Set<String> tracked = new TreeSet<>();
    fs.stream().filter(owners::containsKey).forEach(tracked::add);
    Map<String, Integer> m = sum(tracked);
    int lines = m.values().stream().mapToInt(Integer::intValue).sum();
    int known = lines - m.getOrDefault(Contrib.UNKNOWN, 0);
    int act =
        m.entrySet().stream()
            .filter(e -> active.contains(e.getKey()))
            .mapToInt(Map.Entry::getValue)
            .sum();
    Set<String> commits = new HashSet<>();
    long last = 0;
    for (String f : tracked) {
      commits.addAll(recentCommits.getOrDefault(f, Set.of()));
      last = Math.max(last, lastTouch.getOrDefault(f, 0L));
    }
    return new Contrib.Unit(
        kind,
        name,
        tracked.size(),
        lines,
        known,
        owners(m),
        (int) m.keySet().stream().filter(k -> !k.equals(Contrib.UNKNOWN)).count(),
        busFactor(m, known),
        known == 0 ? 0 : (double) act / known,
        last == 0 ? "" : date(last),
        commits.size(),
        writes);
  }

  /** 주인 아는 줄 많은 순 상위 몇 명. */
  private List<Contrib.Share> owners(Map<String, Integer> m) {
    int known =
        m.entrySet().stream()
            .filter(e -> !e.getKey().equals(Contrib.UNKNOWN))
            .mapToInt(Map.Entry::getValue)
            .sum();
    return m.entrySet().stream()
        .filter(e -> !e.getKey().equals(Contrib.UNKNOWN))
        .sorted(
            Map.Entry.<String, Integer>comparingByValue()
                .reversed()
                .thenComparing(e -> names.name(e.getKey())))
        .limit(OWNERS)
        .map(
            e ->
                new Contrib.Share(
                    names.name(e.getKey()),
                    e.getValue(),
                    known == 0 ? 0 : (double) e.getValue() / known,
                    active.contains(e.getKey())))
        .toList();
  }

  /** 주인 아는 줄 절반을 넘게 덮는 최소 인원(없으면 0). */
  static int busFactor(Map<String, Integer> m, int known) {
    if (known <= 0) {
      return 0;
    }
    List<Integer> ls =
        m.entrySet().stream()
            .filter(e -> !e.getKey().equals(Contrib.UNKNOWN))
            .map(Map.Entry::getValue)
            .sorted(Comparator.reverseOrder())
            .toList();
    int sum = 0;
    for (int i = 0; i < ls.size(); i++) {
      sum += ls.get(i);
      if (sum * 2 > known) {
        return i + 1;
      }
    }
    return ls.size();
  }

  static String date(long epoch) {
    return epoch <= 0
        ? ""
        : Instant.ofEpochSecond(epoch).atOffset(ZoneOffset.UTC).toLocalDate().toString();
  }
}
