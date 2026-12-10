package io.github.drsmin.sysmri.core.contrib;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * MR 스쿼시 머지로 바뀐 작성자 되살리기(D-140). GitLab(옛 판)은 "스쿼시해서 머지" 하면 스쿼시 커밋의 작성자를 MR 을 머지한 사람으로 만든다 — 그러면
 * 실제로 코딩한 사람이 이력에서 사라지고 승인자에게 줄이 다 몰린다.
 *
 * <ul>
 *   <li>GitLab 은 MR 원래 커밋을 {@code refs/merge-requests/<번호>/head} 로 서버에 남긴다. 그 참조를 받아 둔 저장소면, 스쿼시
 *       커밋과 트리가 같은 MR 머리를 찾아 스쿼시 커밋을 원래 커밋들로 바꾸고(줄 수도 원래 작성자별로), 지금 줄의 주인은 파일마다 그 파일을 가장 많이 바꾼 원래
 *       작성자로 돌린다.
 *   <li>첫 부모 줄기의 머지 커밋은 따로 모아 "머지한 MR" 로만 센다. 두 번째 부모가 머지한 사람이 쓴 커밋 하나뿐이면 스쿼시로 작성자가 바뀐 것으로 보고 몇 건인지
 *       말을 남긴다(되살리는 길과 함께).
 * </ul>
 */
final class GitSquash {

  static final String FETCH_REFS =
      "git fetch origin \"+refs/merge-requests/*/head:refs/merge-requests/*/head\"";

  private static final Pattern MR_HEAD = Pattern.compile("(^|/)merge-requests/\\d+/head$");

  /** 되살린 결과. {@code who} = 스쿼시 커밋 → (파일 → [이름, 메일]), 파일 "" 은 기본. */
  record Result(
      List<GitHistory.Commit> commits,
      Map<String, Map<String, String[]>> who,
      List<GitHistory.Merge> merges,
      List<String> notes) {

    /** {@link GitHistory#reassign} 에 줄 함수. */
    String[] lookup(String commit, String path) {
      Map<String, String[]> m = who.get(commit);
      if (m == null) {
        return null;
      }
      return path != null && m.containsKey(path) ? m.get(path) : m.get("");
    }
  }

  private record Info(String tree, List<String> parents, String email) {}

  private GitSquash() {}

  static Result run(Path root, String prefix, List<GitHistory.Commit> commits, String since)
      throws IOException {
    Map<String, Info> all = infos(root, since);
    Map<String, String> byTree = new HashMap<>();
    all.forEach((id, i) -> byTree.putIfAbsent(i.tree(), id)); // 최신 먼저 — 같은 트리면 앞 것
    Map<String, GitHistory.Commit> byId = new LinkedHashMap<>();
    commits.forEach(c -> byId.put(c.id(), c));
    Map<String, Map<String, String[]>> who = new HashMap<>();
    Set<String> added = new HashSet<>();
    List<GitHistory.Commit> extra = new ArrayList<>();
    for (String line : GitRunner.run(root, refsArgs()).split("\n")) {
      String[] p = line.split("\u001f", -1);
      if (p.length < 3 || !MR_HEAD.matcher(p[0]).find() || all.containsKey(p[1])) {
        continue; // MR 머리가 이미 줄기에 있으면(빨리 감기·보통 머지) 원래 커밋이 그대로 있다
      }
      String squash = byTree.get(p[2]);
      GitHistory.Commit s = squash == null ? null : byId.get(squash);
      if (s == null || who.containsKey(squash)) {
        continue;
      }
      List<GitHistory.Commit> orig = originals(root, prefix, p[1]);
      if (orig.isEmpty() || orig.stream().allMatch(o -> o.email().equalsIgnoreCase(s.email()))) {
        continue;
      }
      who.put(squash, owners(orig));
      orig.stream().filter(o -> added.add(o.id())).forEach(extra::add);
    }
    List<GitHistory.Commit> out = new ArrayList<>();
    for (GitHistory.Commit c : commits) {
      if (!who.containsKey(c.id())) {
        out.add(c);
      }
    }
    extra.stream().filter(o -> !byId.containsKey(o.id())).forEach(out::add);
    out.sort((a, b) -> Long.compare(b.time(), a.time()));
    List<GitHistory.Merge> merges = merges(root, since, all, who.keySet());
    return new Result(out, who, merges, notes(merges, who.size()));
  }

  private static List<String> refsArgs() {
    return List.of(
        "for-each-ref",
        "--format=%(refname)%1f%(objectname)%1f%(tree)",
        "refs/merge-requests",
        "refs/remotes");
  }

  /** 줄기의 커밋(머지 제외) → 트리·부모·작성자 메일. */
  private static Map<String, Info> infos(Path root, String since) throws IOException {
    List<String> args =
        new ArrayList<>(List.of("log", "--no-merges", "--format=%H%x1f%T%x1f%P%x1f%aE"));
    if (since != null && !since.isBlank()) {
      args.add("--since=" + since);
    }
    args.add("HEAD");
    Map<String, Info> m = new LinkedHashMap<>();
    for (String l : GitRunner.run(root, args).split("\n")) {
      String[] p = l.split("\u001f", -1);
      if (p.length >= 4) {
        m.put(p[0], new Info(p[1], List.of(p[2].split(" ")), p[3].strip()));
      }
    }
    return m;
  }

  /** MR 머리에만 있는 원래 커밋(줄기에 없는 것). */
  private static List<GitHistory.Commit> originals(Path root, String prefix, String mrHead)
      throws IOException {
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
                "--format=%x1e%H%x1f%ct%x1f%aN%x1f%aE%x1f%s",
                "HEAD.." + mrHead,
                "--",
                prefix.isEmpty() ? "." : prefix));
    return GitHistory.parseLog(out, prefix);
  }

  /** 파일마다 그 파일에 줄을 가장 많이 더한 원래 작성자, "" 은 전체에서 가장 많이 더한 사람. */
  static Map<String, String[]> owners(List<GitHistory.Commit> orig) {
    Map<String, Map<String, Integer>> byFile = new HashMap<>();
    Map<String, Integer> total = new HashMap<>();
    Map<String, String[]> ident = new HashMap<>();
    for (GitHistory.Commit c : orig) {
      String k = c.email().toLowerCase(Locale.ROOT);
      ident.putIfAbsent(k, new String[] {c.name(), c.email()});
      total.merge(k, 1, Integer::sum); // 줄이 없는 커밋도 사람은 남긴다
      for (GitHistory.Change f : c.changes()) {
        int a = Math.max(0, f.added()) + 1;
        byFile.computeIfAbsent(f.path(), x -> new HashMap<>()).merge(k, a, Integer::sum);
        total.merge(k, a, Integer::sum);
      }
    }
    Map<String, String[]> out = new HashMap<>();
    out.put("", ident.get(best(total)));
    byFile.forEach((path, m) -> out.put(path, ident.get(best(m))));
    return out;
  }

  private static String best(Map<String, Integer> m) {
    return m.entrySet().stream()
        .max(
            Map.Entry.<String, Integer>comparingByValue().thenComparing(Map.Entry.comparingByKey()))
        .map(Map.Entry::getKey)
        .orElseThrow();
  }

  /** 첫 부모 줄기의 머지 커밋. 두 번째 부모가 머지한 사람이 쓴 커밋 하나(부모가 줄기 위)면 스쿼시로 본다. */
  private static List<GitHistory.Merge> merges(
      Path root, String since, Map<String, Info> all, Set<String> restored) throws IOException {
    List<String> args =
        new ArrayList<>(
            List.of("log", "--merges", "--first-parent", "--format=%H%x1f%P%x1f%ct%x1f%aN%x1f%aE"));
    if (since != null && !since.isBlank()) {
      args.add("--since=" + since);
    }
    args.add("HEAD");
    String out = GitRunner.run(root, args);
    Set<String> line = new HashSet<>();
    List<String[]> rows = new ArrayList<>();
    for (String l : out.split("\n")) {
      String[] p = l.split("\u001f", -1);
      if (p.length >= 5) {
        rows.add(p);
        line.add(p[1].split(" ")[0]);
      }
    }
    List<GitHistory.Merge> ms = new ArrayList<>();
    for (String[] p : rows) {
      String[] parents = p[1].split(" ");
      boolean squashed = false;
      boolean back = false;
      if (parents.length == 2) {
        Info side = all.get(parents[1]);
        squashed =
            side != null
                && side.parents().size() == 1
                && (line.contains(side.parents().get(0)) || all.containsKey(side.parents().get(0)))
                && side.email().equalsIgnoreCase(p[4].strip());
        back = restored.contains(parents[1]);
      }
      ms.add(
          new GitHistory.Merge(
              p[0],
              Long.parseLong(p[2].strip()),
              p[3].strip(),
              p[4].strip(),
              squashed || back,
              back));
    }
    return ms;
  }

  private static List<String> notes(List<GitHistory.Merge> ms, int restored) {
    List<String> n = new ArrayList<>();
    long squashed = ms.stream().filter(GitHistory.Merge::squashed).count();
    long left = ms.stream().filter(m -> m.squashed() && !m.restored()).count();
    if (restored > 0) {
      n.add("MR 스쿼시 커밋 " + restored + "개의 작성자를 MR 원래 커밋(refs/merge-requests)에서 되살렸다");
    }
    if (left > 0) {
      n.add(
          "MR 머지 "
              + ms.size()
              + "건 중 "
              + squashed
              + "건은 스쿼시로 작성자가 머지한 사람으로 바뀐 것으로 보인다("
              + left
              + "건 못 되살림) — 저장소에서 "
              + FETCH_REFS
              + " 뒤 다시 분석하거나, GitLab API 로 sysmri gitlab-authors 를 돌려 --commit-authors 로 준다");
    }
    return n;
  }
}
