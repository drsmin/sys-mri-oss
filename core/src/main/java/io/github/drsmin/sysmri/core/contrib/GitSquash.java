package io.github.drsmin.sysmri.core.contrib;

import io.github.drsmin.sysmri.core.contrib.SquashShares.Part;
import io.github.drsmin.sysmri.core.contrib.SquashShares.Restored;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 스쿼시 머지로 바뀐·뭉친 작성자 되살리기(D-140, D-153). 스쿼시 머지는 줄기에 커밋 하나만 남겨, 옛 GitLab 은 작성자를 머지한 사람으로 바꾸고 GitHub
 * 은 PR 을 연 사람에게 모든 줄을 몬다. 로컬 git 에 남은 단서만 쓴다(API 는 쓰지 않는다 — 추후 과제).
 *
 * <ol>
 *   <li><b>번호</b>: 스쿼시 커밋 제목의 {@code (#123)}·{@code (!45)}, 머지 커밋의 {@code See merge request
 *       …!7}·{@code Merge pull request #9} → {@code refs/pull/N/head}·{@code
 *       refs/merge-requests/N/head}. 리베이스·충돌 해결로 트리가 달라도 맞춘다.
 *   <li><b>트리</b>: MR·PR 머리·남은 브랜치 머리와 트리가 똑같은 줄기 커밋(D-140).
 *   <li><b>같은 내용</b>: 줄기 커밋이 만든 (경로, 내용 해시) 중 브랜치에만 있는 커밋이 만든 것과 같은 비율이 {@value #SIMILAR} 이상인
 *       브랜치(동점이면 버림). 리베이스 머지로 옮겨진 원래 커밋(작성자·작성 시각·제목 같음)은 이미 제 작성자라 뺀다.
 *   <li><b>여러 번 머지</b>: 한 브랜치에 스쿼시가 여럿이면 브랜치 커밋을 작성 시각 뒤 첫 스쿼시에 나눠 준다 — 머지마다 구해 사람별로 합산된다.
 *   <li><b>Co-authored-by</b>: 브랜치가 없으면 메시지의 공동 작성자(봇·AI 도우미 제외)에게 고르게. 머지한 사람이 작성자가 된 스쿼시면 작성자는
 *       뺀다.
 * </ol>
 *
 * <p>트리가 같고 그 브랜치 커밋이 모두 그 스쿼시에 들어간 경우만 원래 커밋을 그대로 쓴다(관측). 나머지는 스쿼시 커밋의 줄을 원래 작성자별 줄 수(파일마다, 없으면
 * 전체) 비율로 나눈 조각 커밋({@code <해시>~<n>})으로 바꾸고 {@link GitHistory#estimated()} 에 적는다. 지금 줄(blame)도 같은
 * 비율로 나눈다.
 */
final class GitSquash {

  static final String FETCH_REFS =
      "git fetch origin \"+refs/merge-requests/*/head:refs/merge-requests/*/head\"";
  static final String FETCH_PULLS = "git fetch origin \"+refs/pull/*/head:refs/pull/*/head\"";

  /** 같은 내용으로 맞출 때 줄기 커밋 파일 중 브랜치와 내용이 같은 비율 하한. */
  static final double SIMILAR = 0.6;

  /** 같은 내용으로 견줄 브랜치 수 상한(넘으면 말을 남긴다). */
  static final int MAX_BRANCHES = 400;

  private static final Pattern MR_HEAD = Pattern.compile("(^|/)merge-requests/(\\d+)/head$");
  private static final Pattern PR_HEAD = Pattern.compile("(^|/)pull/(\\d+)/head$");

  /** 바꾸기 전 내용 열쇠 앞표시(같은 내용 비교에는 안 쓴다). */
  private static final String BEFORE = "\u0001";

  private static final String DELETED = "\u0000" + "0".repeat(40);
  private static final Pattern SQUASHED = Pattern.compile("(?m)^Squashed commit of the following:");

  /**
   * 되살린 결과.
   *
   * @param commits 줄기 커밋(스쿼시는 원래 커밋이나 조각 커밋으로)
   * @param restored 스쿼시 커밋 → 되살린 방법
   * @param estimated 추정 커밋 id(조각) → 까닭
   * @param merges 머지 커밋
   * @param notes 남길 말
   * @param ai 커밋 → 메시지의 AI·공동 작성 단서 줄(D-154)
   */
  record Result(
      List<GitHistory.Commit> commits,
      Map<String, Restored> restored,
      Map<String, String> estimated,
      List<GitHistory.Merge> merges,
      List<String> notes,
      Map<String, String> ai) {

    /** 지금 줄(blame)도 나눠 얹은 이력. */
    GitHistory apply(GitHistory h) {
      Map<String, String> est = new TreeMap<>(h.estimated());
      est.putAll(estimated);
      Map<String, List<GitHistory.Owned>> blame = new TreeMap<>();
      h.blame()
          .forEach(
              (path, os) -> {
                List<GitHistory.Owned> out = new ArrayList<>();
                for (GitHistory.Owned o : os) {
                  Restored r = restored.get(o.commit());
                  out.addAll(r == null ? List.of(o) : SquashShares.split(o, r, path, est));
                }
                blame.put(path, out);
              });
      List<String> ns = new ArrayList<>(h.notes());
      ns.addAll(notes);
      Map<String, String> evidence = new TreeMap<>(h.ai());
      evidence.putAll(ai);
      return new GitHistory(
          h.head(), h.headTime(), h.shallow(), h.commits(), blame, ns, h.merges(), est, evidence);
    }
  }

  /** 줄기 커밋(머지 제외) 한 개의 git 정보. */
  private record Info(
      String tree,
      List<String> parents,
      String email,
      long authorTime,
      String subject,
      String body) {

    String copyKey() {
      return SquashShares.key(email) + "\u0000" + authorTime + "\u0000" + subject;
    }
  }

  /** 줄기 밖에 남은 브랜치·MR·PR 머리. */
  private record Ref(String name, String head, String tree, String number) {}

  private final Path root;
  private final String prefix;
  private final String since;
  private final Pattern bots;
  private final ContribAi ai;
  private final List<GitHistory.Commit> commits;
  private final Map<String, GitHistory.Commit> byId = new LinkedHashMap<>();
  private Map<String, Info> all = Map.of();
  private List<String[]> mergeRows = List.of();
  private final Map<String, String[]> sideOf = new HashMap<>(); // 두 번째 부모 → 머지 줄
  private final Set<String> mergerSquash = new HashSet<>(); // 머지한 사람이 작성자가 된 스쿼시
  private List<Ref> refs = List.of();
  private final Map<String, Ref> match = new LinkedHashMap<>(); // 스쿼시 → 브랜치
  private final Set<String> treeEqual = new HashSet<>();
  private final List<String> suspects = new ArrayList<>();
  private final Map<String, List<GitHistory.Commit>> origs = new HashMap<>();
  private final Map<String, Restored> restored = new LinkedHashMap<>();
  private final Map<String, Set<String>> origKeys = new HashMap<>(); // 브랜치 커밋 → 만든 내용
  private final Map<String, Long> firstSeen = new HashMap<>(); // 내용 → 줄기에 처음 나온 시각
  private final Map<String, List<GitHistory.Commit>> exact = new LinkedHashMap<>();
  private final List<String> notes = new ArrayList<>();
  private int kept;
  private int split;
  private int coauthored;
  private int many;

  private GitSquash(
      Path root,
      String prefix,
      List<GitHistory.Commit> commits,
      String since,
      Pattern bots,
      ContribAi ai) {
    this.ai = ai;
    this.root = root;
    this.prefix = prefix;
    this.since = since;
    this.bots = bots;
    this.commits = commits;
    commits.forEach(c -> byId.put(c.id(), c));
  }

  static Result run(Path root, String prefix, List<GitHistory.Commit> commits, String since)
      throws IOException {
    return run(root, prefix, commits, since, Pattern.compile("^$"), ContribAi.none());
  }

  static Result run(
      Path root,
      String prefix,
      List<GitHistory.Commit> commits,
      String since,
      Pattern bots,
      ContribAi ai)
      throws IOException {
    return new GitSquash(root, prefix, commits, since, bots, ai).run();
  }

  private Result run() throws IOException {
    all = infos();
    mergeRows = mergeRows();
    mergerSquashes();
    refs = refs();
    matchByNumberOrTree();
    matchByContent();
    splitBranches();
    splitCoauthors();
    Map<String, String> estimated = new TreeMap<>();
    List<GitHistory.Commit> out = rebuild(estimated);
    List<GitHistory.Merge> merges = merges();
    long lost =
        suspects.stream()
            .filter(id -> !restored.containsKey(id) && !mergerSquash.contains(id))
            .count();
    notes.addAll(notes(merges, lost));
    Map<String, String> evidence = new TreeMap<>();
    for (GitHistory.Commit c : commits) {
      Info i = all.get(c.id());
      String e = i == null ? null : ContribAi.evidence(i.body());
      if (e != null) {
        evidence.put(c.id(), e);
      }
    }
    return new Result(out, restored, estimated, merges, notes, evidence);
  }

  // ── 단계 ──

  private void mergerSquashes() {
    Set<String> line = new HashSet<>();
    mergeRows.forEach(p -> line.add(p[1].split(" ")[0]));
    for (String[] p : mergeRows) {
      String[] parents = p[1].split(" ");
      if (parents.length == 2) {
        sideOf.put(parents[1], p);
        if (squashedSide(line, parents[1], p[4])) {
          mergerSquash.add(parents[1]);
        }
      }
    }
  }

  /** 1·2. PR·MR 번호, 없으면 같은 트리. 단서가 있는데 못 맞춘 것은 {@link #suspects}. */
  private void matchByNumberOrTree() {
    Map<String, Ref> byNumber = new HashMap<>();
    Map<String, Ref> byTree = new HashMap<>();
    for (Ref r : refs) {
      if (r.number() != null) {
        byNumber.putIfAbsent(r.number(), r);
      }
      byTree.putIfAbsent(r.tree(), r);
    }
    for (GitHistory.Commit c : commits) {
      Info i = all.get(c.id());
      if (i == null) {
        continue;
      }
      String[] mr = sideOf.get(c.id());
      String mergeBody = mr == null || i.parents().size() != 1 ? null : mr[5];
      List<String> from = SquashShares.sources(c.subject(), i.body(), mergeBody);
      String num = from.stream().filter(k -> !k.startsWith("branch/")).findFirst().orElse(null);
      Ref r =
          from.stream()
              .map(byNumber::get)
              .filter(java.util.Objects::nonNull)
              .findFirst()
              .orElse(byTree.get(i.tree()));
      if (r != null) {
        match.put(c.id(), r);
        if (r.tree().equals(i.tree())) {
          treeEqual.add(c.id());
        }
      } else if (num != null
          || mergerSquash.contains(c.id())
          || SQUASHED.matcher(i.body()).find()) {
        suspects.add(c.id());
      }
    }
  }

  /** 3. 같은 내용 — 줄기 커밋이 만든 파일 내용이 브랜치에만 있는 커밋이 만든 내용과 같으면 그 브랜치에서 왔다. */
  private void matchByContent() throws IOException {
    if (refs.isEmpty()) {
      return;
    }
    List<Ref> cands = refs;
    if (cands.size() > MAX_BRANCHES) {
      notes.add(ko("남은 브랜치 {0}개 중 앞 {1}개만 스쿼시 커밋과 견줬다", cands.size(), MAX_BRANCHES));
      cands = cands.subList(0, MAX_BRANCHES);
    }
    Set<String> copies = new HashSet<>(); // 리베이스 머지로 줄기에 옮겨진 원래 커밋(작성자 그대로)
    all.values().forEach(i -> copies.add(i.copyKey()));
    Map<String, Set<String>> refsOfBlob = new HashMap<>();
    Map<String, Ref> byHead = new HashMap<>();
    for (Ref r : cands) {
      byHead.put(r.head(), r);
      List<GitHistory.Commit> o = originals(r);
      o.removeIf(x -> copies.contains(copyKey(x)));
      Set<String> ids = new HashSet<>();
      o.forEach(x -> ids.add(x.id()));
      blobs("HEAD.." + r.head(), null)
          .forEach(
              (id, ks) -> {
                origKeys.put(id, ks);
                if (ids.contains(id)) { // 리베이스 사본은 뺀 원래 커밋만
                  ks.stream()
                      .filter(k -> !k.startsWith(BEFORE))
                      .forEach(
                          k -> refsOfBlob.computeIfAbsent(k, x -> new HashSet<>()).add(r.head()));
                }
              });
    }
    if (refsOfBlob.isEmpty()) {
      return;
    }
    Map<String, Set<String>> raw = blobs("HEAD", since);
    firstSeen(raw);
    Map<String, Set<String>> trunk = novel(raw);
    for (GitHistory.Commit c : commits) {
      if (!match.containsKey(c.id()) && trunk.containsKey(c.id())) {
        String best = sameContent(c, trunk.get(c.id()), refsOfBlob);
        if (best != null) {
          match.put(c.id(), byHead.get(best));
        }
      }
    }
  }

  /**
   * 줄기에 처음 나온 내용만 남긴다(오랜 커밋부터). 되돌리기·설정 왔다 갔다처럼 전에 있던 내용으로 돌아간 것은 어느 브랜치에서 왔다는 근거가 못 된다. 지운 파일도 뺀다.
   */
  private static Map<String, Set<String>> novel(Map<String, Set<String>> newestFirst) {
    List<String> ids = new ArrayList<>(newestFirst.keySet());
    java.util.Collections.reverse(ids);
    Set<String> seen = new HashSet<>();
    Map<String, Set<String>> out = new HashMap<>();
    for (String id : ids) {
      Set<String> ks = new HashSet<>();
      newestFirst.get(id).stream()
          .filter(k -> k.startsWith(BEFORE))
          .forEach(k -> seen.add(k.substring(1))); // 머지 커밋에서 생긴 내용도 전에 있던 것
      for (String k : newestFirst.get(id)) {
        if (!k.startsWith(BEFORE) && seen.add(k) && !k.endsWith(DELETED)) {
          ks.add(k);
        }
      }
      out.put(id, ks);
    }
    return out;
  }

  private void firstSeen(Map<String, Set<String>> newestFirst) {
    newestFirst.forEach(
        (id, ks) -> {
          GitHistory.Commit c = byId.get(id);
          if (c != null) {
            ks.forEach(k -> firstSeen.merge(k, c.time(), Math::min));
          }
        });
  }

  /**
   * 브랜치 커밋이 만든 내용이 모두 그 브랜치의 첫 스쿼시보다 먼저 줄기에 들어와 있었다 — 다른 PR 위에 쌓은 브랜치라 앞 PR 커밋이 딸려 온 것이니 이 브랜치 몫이
   * 아니다.
   */
  private boolean mergedBefore(GitHistory.Commit o, long time) {
    Set<String> ks = new HashSet<>(origKeys.getOrDefault(o.id(), Set.of()));
    ks.removeIf(k -> k.startsWith(BEFORE) || k.endsWith(DELETED));
    return !ks.isEmpty() && ks.stream().allMatch(k -> firstSeen.getOrDefault(k, time) < time);
  }

  /** 가장 많이 겹치는 브랜치 머리(하한 미달·동점·브랜치 커밋이 더 늦으면 null). */
  private String sameContent(GitHistory.Commit c, Set<String> keys, Map<String, Set<String>> of) {
    Map<String, Integer> hits = new HashMap<>();
    keys.forEach(k -> of.getOrDefault(k, Set.of()).forEach(h -> hits.merge(h, 1, Integer::sum)));
    String best = null;
    int top = 0;
    boolean tie = false;
    for (Map.Entry<String, Integer> e : hits.entrySet()) {
      boolean earlier =
          origs.getOrDefault(e.getKey(), List.of()).stream().anyMatch(x -> x.time() <= c.time());
      if (earlier && e.getValue() >= top) {
        tie = e.getValue() == top;
        top = e.getValue();
        best = e.getKey();
      }
    }
    return best != null && !tie && top >= SIMILAR * keys.size() ? best : null;
  }

  /** 4. 브랜치마다 커밋을 스쿼시에 나눠 주기. */
  private void splitBranches() throws IOException {
    Map<String, List<String>> squashesOf = new LinkedHashMap<>();
    Map<String, Ref> refOf = new HashMap<>();
    match.forEach(
        (sq, r) -> {
          squashesOf.computeIfAbsent(r.head(), k -> new ArrayList<>()).add(sq);
          refOf.put(r.head(), r);
        });
    for (Map.Entry<String, List<String>> e : squashesOf.entrySet()) {
      Ref r = refOf.get(e.getKey());
      List<String> sqs = new ArrayList<>(e.getValue());
      sqs.sort(Comparator.comparingLong(id -> byId.get(id).time()));
      long first = byId.get(sqs.get(0)).time();
      List<GitHistory.Commit> o = new ArrayList<>(originals(r));
      o.removeIf(x -> mergedBefore(x, first));
      if (!o.isEmpty()) {
        many += sqs.size() > 1 ? 1 : 0;
        Map<String, List<GitHistory.Commit>> given = SquashShares.partition(sqs, o, byId);
        sqs.forEach(sq -> restore(sq, r, given.getOrDefault(sq, List.of()), o.size(), sqs.size()));
      }
    }
  }

  private void restore(String sq, Ref r, List<GitHistory.Commit> mine, int total, int squashes) {
    GitHistory.Commit s = byId.get(sq);
    if (mine.isEmpty() || mine.stream().allMatch(x -> SquashShares.same(x.email(), s.email()))) {
      return;
    }
    boolean whole = squashes == 1 && treeEqual.contains(sq) && mine.size() == total;
    boolean inferred = squashes > 1 || !whole && !treeEqual.contains(sq) && r.number() == null;
    restored.put(
        sq,
        new Restored(
            SquashShares.BY_BRANCH,
            whole,
            inferred,
            SquashShares.parts(mine),
            SquashShares.byFile(mine)));
    if (whole) {
      exact.put(sq, mine);
      kept++;
    } else {
      split++;
    }
  }

  /** 5. 브랜치가 없으면 Co-authored-by. */
  private void splitCoauthors() {
    for (GitHistory.Commit c : commits) {
      Info i = all.get(c.id());
      if (i != null && !restored.containsKey(c.id())) {
        List<Part> ps =
            SquashShares.coauthors(
                c,
                i.body(),
                mergerSquash.contains(c.id()),
                x -> bots.matcher(x).find() || ai.tool(x) != null);
        if (!ps.isEmpty()) {
          restored.put(c.id(), new Restored(SquashShares.BY_COAUTHOR, false, true, ps, Map.of()));
          coauthored++;
        }
      }
    }
  }

  /** 커밋 목록 다시 짜기: 관측이면 원래 커밋, 추정이면 조각 커밋. */
  private List<GitHistory.Commit> rebuild(Map<String, String> estimated) {
    Set<String> added = new HashSet<>();
    List<GitHistory.Commit> out = new ArrayList<>();
    for (GitHistory.Commit c : commits) {
      Restored r = restored.get(c.id());
      if (r == null) {
        out.add(c);
      } else if (exact.containsKey(c.id())) {
        exact.get(c.id()).stream()
            .filter(o -> added.add(o.id()) && !byId.containsKey(o.id()))
            .forEach(out::add);
      } else {
        for (GitHistory.Commit p : SquashShares.pieces(c, r)) {
          out.add(p);
          estimated.put(p.id(), r.how());
        }
      }
    }
    out.sort(Comparator.comparingLong(GitHistory.Commit::time).reversed());
    return out;
  }

  // ── git ──

  /** 줄기 밖 머리(MR·PR·남은 브랜치). 줄기에 이미 있는 머리는 빼고, 같은 머리는 번호 있는 쪽 하나. */
  private List<Ref> refs() throws IOException {
    String out =
        GitRunner.run(
            root,
            List.of(
                "for-each-ref",
                "--format=%(refname)%1f%(objectname)%1f%(tree)",
                "refs/merge-requests",
                "refs/pull",
                "refs/remotes",
                "refs/heads"));
    String head = GitRunner.run(root, List.of("rev-parse", "HEAD")).strip();
    Map<String, Ref> byHead = new LinkedHashMap<>();
    for (String l : out.split("\n")) {
      String[] p = l.split("\u001f", -1);
      if (p.length < 3 || p[1].equals(head) || all.containsKey(p[1]) || p[0].endsWith("/HEAD")) {
        continue;
      }
      Ref r = new Ref(p[0], p[1], p[2], refNumber(p[0]));
      Ref had = byHead.get(p[1]);
      if (had == null || rank(r.number()) < rank(had.number())) {
        byHead.put(p[1], r);
      }
    }
    return List.copyOf(byHead.values());
  }

  private static int rank(String key) {
    return key == null ? 2 : key.startsWith("branch/") ? 1 : 0;
  }

  /** 참조 → 찾을 열쇠: MR·PR 번호, 브랜치면 "branch/이름"(원격 이름은 뗀다). */
  static String refNumber(String ref) {
    Matcher mr = MR_HEAD.matcher(ref);
    if (mr.find()) {
      return "mr/" + mr.group(2);
    }
    Matcher pr = PR_HEAD.matcher(ref);
    if (pr.find()) {
      return "pull/" + pr.group(2);
    }
    if (ref.startsWith("refs/heads/")) {
      return "branch/" + ref.substring("refs/heads/".length());
    }
    int slash = ref.indexOf('/', "refs/remotes/".length());
    return ref.startsWith("refs/remotes/") && slash > 0
        ? "branch/" + ref.substring(slash + 1)
        : null;
  }

  private List<String> withSince(List<String> args, String s) {
    List<String> a = new ArrayList<>(args);
    if (s != null && !s.isBlank()) {
      a.add("--since=" + s);
    }
    return a;
  }

  /** 줄기 커밋(머지 제외) → 트리·부모·작성자·메시지. */
  private Map<String, Info> infos() throws IOException {
    List<String> args =
        withSince(
            List.of("log", "--no-merges", "--format=%x1e%H%x1f%T%x1f%P%x1f%aE%x1f%at%x1f%s%x1f%B"),
            since);
    args.add("HEAD");
    Map<String, Info> m = new LinkedHashMap<>();
    for (String rec : GitRunner.run(root, args).split("\u001e")) {
      String[] p = rec.split("\u001f", 7);
      if (p.length >= 7) {
        m.put(
            p[0].strip(),
            new Info(p[1], List.of(p[2].split(" ")), p[3].strip(), lnum(p[4]), p[5].strip(), p[6]));
      }
    }
    return m;
  }

  private static long lnum(String s) {
    try {
      return Long.parseLong(s.strip());
    } catch (NumberFormatException e) {
      return 0;
    }
  }

  private static String copyKey(GitHistory.Commit o) {
    return SquashShares.key(o.email()) + "\u0000" + o.time() + "\u0000" + o.subject();
  }

  /** 브랜치에만 있는 원래 커밋(줄기에 없는 것). 시각은 작성 시각 — 리베이스해도 덜 바뀐다. */
  private List<GitHistory.Commit> originals(Ref r) throws IOException {
    List<GitHistory.Commit> had = origs.get(r.head());
    if (had != null) {
      return had;
    }
    String out =
        GitRunner.run(
            root,
            List.of(
                "-c",
                "core.quotepath=off",
                "log",
                "--no-merges",
                "--no-renames",
                "-w",
                "--numstat",
                "--format=%x1e%H%x1f%at%x1f%aN%x1f%aE%x1f%s",
                "HEAD.." + r.head(),
                "--",
                prefix.isEmpty() ? "." : prefix));
    List<GitHistory.Commit> cs = new ArrayList<>(GitHistory.parseLog(out, prefix));
    origs.put(r.head(), cs);
    return cs;
  }

  /** 커밋 → 그 커밋이 만든 (경로, 내용 해시) 열쇠. 지운 파일은 내용 해시가 0 이다. */
  private Map<String, Set<String>> blobs(String range, String s) throws IOException {
    List<String> args =
        withSince(
            List.of(
                "-c",
                "core.quotepath=off",
                "log",
                "--no-merges",
                "--no-renames",
                "--raw",
                "--no-abbrev",
                "--format=%x1e%H"),
            s);
    args.addAll(List.of(range, "--", prefix.isEmpty() ? "." : prefix));
    Map<String, Set<String>> m = new LinkedHashMap<>(); // 최신 먼저
    for (String rec : GitRunner.run(root, args).split("\u001e")) {
      String[] lines = rec.split("\r?\n");
      if (!lines[0].isBlank()) {
        Set<String> ks = new HashSet<>();
        for (int i = 1; i < lines.length; i++) {
          ks.addAll(rawKeys(lines[i]));
        }
        m.put(lines[0].strip(), ks);
      }
    }
    return m;
  }

  /** {@code :100644 100644 <옛> <새> M\t경로} → ["경로\0새", BEFORE + "경로\0옛"]. */
  private static List<String> rawKeys(String l) {
    int tab = l.indexOf('\t');
    if (!l.startsWith(":") || tab < 0) {
      return List.of();
    }
    String[] f = l.substring(1, tab).split(" ");
    if (f.length < 4) {
      return List.of();
    }
    String path = GitHistory.unquote(l.substring(tab + 1)) + "\u0000";
    return List.of(path + f[3], BEFORE + path + f[2]);
  }

  /** 첫 부모 줄기의 머지 커밋: [id, 부모, 시각, 이름, 메일, 메시지]. */
  private List<String[]> mergeRows() throws IOException {
    List<String> args =
        withSince(
            List.of(
                "log",
                "--merges",
                "--first-parent",
                "--format=%x1e%H%x1f%P%x1f%ct%x1f%aN%x1f%aE%x1f%B"),
            since);
    args.add("HEAD");
    List<String[]> rows = new ArrayList<>();
    for (String rec : GitRunner.run(root, args).split("\u001e")) {
      String[] p = rec.split("\u001f", 6);
      if (p.length >= 6) {
        p[0] = p[0].strip();
        p[4] = p[4].strip();
        rows.add(p);
      }
    }
    return rows;
  }

  /** 두 번째 부모가 머지한 사람이 쓴 커밋 하나(부모가 줄기 위)면 스쿼시로 본다(D-140). */
  private boolean squashedSide(Set<String> line, String side, String mergerEmail) {
    Info i = all.get(side);
    return i != null
        && i.parents().size() == 1
        && (line.contains(i.parents().get(0)) || all.containsKey(i.parents().get(0)))
        && i.email().equalsIgnoreCase(mergerEmail.strip());
  }

  private List<GitHistory.Merge> merges() {
    List<GitHistory.Merge> ms = new ArrayList<>();
    for (String[] p : mergeRows) {
      String[] parents = p[1].split(" ");
      String side = parents.length == 2 ? parents[1] : "";
      boolean back = restored.containsKey(side);
      ms.add(
          new GitHistory.Merge(
              p[0],
              Long.parseLong(p[2].strip()),
              p[3].strip(),
              p[4],
              mergerSquash.contains(side) || back,
              back));
    }
    return ms;
  }

  private List<String> notes(List<GitHistory.Merge> ms, long lost) {
    List<String> n = new ArrayList<>();
    if (kept > 0) {
      n.add(ko("스쿼시 커밋 {0}개는 원래 브랜치 커밋을 그대로 되살렸다(트리 일치)", kept));
    }
    if (split > 0) {
      n.add(ko("스쿼시 커밋 {0}개는 원래 브랜치(PR·MR 머리·남은 브랜치) 커밋의 작성자별 줄 수로 나눴다 — 추정", split));
    }
    if (many > 0) {
      n.add(ko("여러 번 스쿼시 머지된 브랜치 {0}개는 머지마다 그 사이 커밋으로 나눠 합산했다 — 추정", many));
    }
    if (coauthored > 0) {
      n.add(ko("스쿼시 커밋 {0}개는 Co-authored-by 공동 작성자에게 고르게 나눴다 — 추정", coauthored));
    }
    if (lost > 0) {
      n.add(
          ko(
              "PR·MR 번호가 있거나 스쿼시로 보이는 커밋 {0}개는 원래 브랜치를 찾지 못해 커밋 작성자 그대로 셌다 — 저장소에서 {1} 뒤 다시 분석하면 나눌 수 있다",
              lost, FETCH_PULLS));
    }
    long squashed = ms.stream().filter(GitHistory.Merge::squashed).count();
    long left = ms.stream().filter(m -> m.squashed() && !m.restored()).count();
    if (left > 0) {
      n.add(
          ko(
              "MR 머지 {0}건 중 {1}건은 스쿼시로 작성자가 머지한 사람으로 바뀐 것으로 보인다({2}건 못 되살림) — 저장소에서 {3} 또는 {4} 뒤 다시 분석하거나, GitLab API 로 sysmri gitlab-authors 를 돌려 --commit-authors 로 준다",
              ms.size(), squashed, left, FETCH_REFS, FETCH_PULLS));
    }
    return n;
  }

  /** 자리 틀 채우기(한국어 원문 — 영어는 사전 틀이 바꾼다). */
  private static String ko(String template, Object... args) {
    String s = template;
    for (int i = 0; i < args.length; i++) {
      s = s.replace("{" + i + "}", String.valueOf(args[i]));
    }
    return s;
  }
}
