package io.github.drsmin.sysmri.core.contrib;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 스쿼시 커밋 나누기(D-153)의 순수 계산: 메시지 단서(PR·MR 번호·Co-authored-by), 원래 작성자별 몫, 몫대로 줄 나누기. git 을 부르지 않는다
 * ({@link GitSquash} 가 부른다).
 */
final class SquashShares {

  /** 추정 까닭: 브랜치 커밋 줄 수로 나눔. */
  static final String BY_BRANCH = "branch";

  /** 추정 까닭: Co-authored-by 로 고르게 나눔. */
  static final String BY_COAUTHOR = "co-authored";

  /** 추정 까닭: 원래 커밋은 그대로지만 지금 줄을 여러 작성자에게 나눔. */
  static final String BY_BLAME = "blame";

  /** 제목·메시지·머지 커밋 메시지에서 PR·MR 번호(앞: 종류). */
  private static final List<Object[]> NUMBERS =
      List.of(
          new Object[] {"pull/", Pattern.compile("\\(#(\\d+)\\)\\s*$")},
          new Object[] {"mr/", Pattern.compile("\\(!(\\d+)\\)\\s*$")},
          new Object[] {"mr/", Pattern.compile("See merge request \\S*!(\\d+)")},
          new Object[] {"pull/", Pattern.compile("^Merge pull request #(\\d+)\\b")},
          new Object[] {
            "branch/", Pattern.compile("^Merge (?:remote-tracking )?branch '([^']+)'")
          });

  private static final Pattern COAUTHOR =
      Pattern.compile("(?im)^[ \\t]*co-authored-by:[ \\t]*(.*?)[ \\t]*<([^>\\s]+)>[ \\t]*$");

  /** 몫 하나: 원래 작성자와 무게(줄 수). */
  record Part(String name, String email, double weight) {}

  /**
   * 스쿼시 커밋 하나를 어떻게 되살렸나.
   *
   * @param how 까닭(branch·co-authored)
   * @param exact 원래 커밋을 그대로 썼다(관측)
   * @param inferred 브랜치를 내용으로 찾았거나 여러 번 머지를 시각으로 갈랐다 — 한 사람 몫이어도 추정
   * @param all 전체 몫(무게 큰 순)
   * @param byFile 파일마다 몫
   */
  record Restored(
      String how, boolean exact, boolean inferred, List<Part> all, Map<String, List<Part>> byFile) {

    List<Part> parts(String path) {
      return path != null && byFile.containsKey(path) ? byFile.get(path) : all;
    }
  }

  private SquashShares() {}

  /**
   * 스쿼시 커밋이 온 곳 후보(앞이 더 확실): "pull/12"·"mr/12"·"branch/이름". 머지 커밋 메시지({@code mergeBody}, 없으면 null)도
   * 본다 — GitLab 머지 커밋 {@code Merge branch 'a' into 'b'} 의 'a' 는 남은 브랜치 이름으로 찾는다.
   */
  static List<String> sources(String subject, String body, String mergeBody) {
    List<String> out = new ArrayList<>();
    for (String text : new String[] {subject, body, mergeBody}) {
      if (text == null) {
        continue;
      }
      for (Object[] n : NUMBERS) {
        Matcher m = ((Pattern) n[1]).matcher(text);
        if (m.find() && !out.contains(n[0] + m.group(1))) {
          out.add(n[0] + m.group(1));
        }
      }
    }
    out.sort(java.util.Comparator.comparing((String k) -> k.startsWith("branch/")));
    return out;
  }

  /** 가장 확실한 후보 하나(없으면 null). */
  static String number(String subject, String body, String mergeBody) {
    List<String> s = sources(subject, body, mergeBody);
    return s.isEmpty() ? null : s.get(0);
  }

  /**
   * 공동 작성자 몫(고르게, AI 도우미·봇은 {@code notPerson} 으로 뺀다 — D-154 에서 따로 센다). 사람이 하나뿐이고 작성자 본인이면 되살릴 것이
   * 없다.
   */
  static List<Part> coauthors(
      GitHistory.Commit c,
      String body,
      boolean byMerger,
      java.util.function.Predicate<String> notPerson) {
    Map<String, Part> ps = new LinkedHashMap<>();
    if (!byMerger) {
      ps.put(key(c.email()), new Part(c.name(), c.email(), 1));
    }
    Matcher m = COAUTHOR.matcher(body);
    boolean any = false;
    while (m.find()) {
      String name = m.group(1).strip();
      String mail = m.group(2).strip();
      if (notPerson.test(name) || notPerson.test(mail)) {
        continue;
      }
      any = true;
      ps.putIfAbsent(key(mail), new Part(name.isEmpty() ? mail : name, mail, 1));
    }
    boolean onlyAuthor = ps.size() == 1 && same(ps.values().iterator().next().email(), c.email());
    return !any || ps.isEmpty() || onlyAuthor ? List.of() : List.copyOf(ps.values());
  }

  /** 브랜치 커밋(오랜 것 먼저)을 그 시각 뒤 첫 스쿼시에. 마지막 스쿼시 뒤 커밋은 아직 머지 안 됨. */
  static Map<String, List<GitHistory.Commit>> partition(
      List<String> squashes, List<GitHistory.Commit> o, Map<String, GitHistory.Commit> byId) {
    Map<String, List<GitHistory.Commit>> m = new LinkedHashMap<>();
    List<GitHistory.Commit> sorted = new ArrayList<>(o);
    sorted.sort(Comparator.comparingLong(GitHistory.Commit::time));
    for (GitHistory.Commit c : sorted) {
      squashes.stream()
          .filter(sq -> c.time() <= byId.get(sq).time())
          .findFirst()
          .ifPresent(sq -> m.computeIfAbsent(sq, k -> new ArrayList<>()).add(c));
    }
    return m;
  }

  /** 사람별 무게: 바꾼 줄(더함+지움) + 커밋마다 1. */
  static List<Part> parts(List<GitHistory.Commit> cs) {
    Map<String, double[]> w = new LinkedHashMap<>();
    Map<String, String[]> ident = new HashMap<>();
    for (GitHistory.Commit c : cs) {
      ident.putIfAbsent(key(c.email()), new String[] {c.name(), c.email()});
      w.computeIfAbsent(key(c.email()), x -> new double[1])[0] += 1 + c.lines();
    }
    return sorted(w, ident);
  }

  static Map<String, List<Part>> byFile(List<GitHistory.Commit> cs) {
    Map<String, Map<String, double[]>> w = new HashMap<>();
    Map<String, String[]> ident = new HashMap<>();
    for (GitHistory.Commit c : cs) {
      ident.putIfAbsent(key(c.email()), new String[] {c.name(), c.email()});
      for (GitHistory.Change f : c.changes()) {
        int n = Math.max(0, f.added()) + Math.max(0, f.deleted()) + 1;
        w.computeIfAbsent(f.path(), x -> new LinkedHashMap<>())
                .computeIfAbsent(key(c.email()), x -> new double[1])[0] +=
            n;
      }
    }
    Map<String, List<Part>> out = new HashMap<>();
    w.forEach((path, m) -> out.put(path, sorted(m, ident)));
    return out;
  }

  private static List<Part> sorted(Map<String, double[]> w, Map<String, String[]> ident) {
    List<Part> ps = new ArrayList<>();
    w.forEach((k, v) -> ps.add(new Part(ident.get(k)[0], ident.get(k)[1], v[0])));
    ps.sort(Comparator.comparingDouble(Part::weight).reversed().thenComparing(p -> key(p.email())));
    return List.copyOf(ps);
  }

  /** n 을 무게 비율로 나눈 정수(큰 나머지 순, 같으면 앞 사람). */
  static int[] shares(int n, List<Part> ps) {
    int[] out = new int[ps.size()];
    double sum = ps.stream().mapToDouble(Part::weight).sum();
    if (n <= 0 || sum <= 0) {
      return out;
    }
    double[] rem = new double[ps.size()];
    int given = 0;
    for (int i = 0; i < ps.size(); i++) {
      double v = n * ps.get(i).weight() / sum;
      out[i] = (int) Math.floor(v);
      rem[i] = v - out[i];
      given += out[i];
    }
    for (; given < n; given++) {
      int best = 0;
      for (int i = 1; i < rem.length; i++) {
        best = rem[i] > rem[best] + 1e-12 ? i : best;
      }
      out[best]++;
      rem[best] = -1;
    }
    return out;
  }

  /** 조각 커밋 id {@code <해시>~<n>} — n 은 전체 몫 안 자리. */
  static String pieceId(String commit, List<Part> all, Part p) {
    for (int i = 0; i < all.size(); i++) {
      if (same(all.get(i).email(), p.email())) {
        return commit + "~" + i;
      }
    }
    return commit + "~" + all.size();
  }

  /** 스쿼시 커밋 하나 → 사람별 조각 커밋(줄은 파일마다 몫대로). */
  static List<GitHistory.Commit> pieces(GitHistory.Commit c, Restored r) {
    Map<String, Part> who = new LinkedHashMap<>();
    Map<String, List<GitHistory.Change>> byPerson = new HashMap<>();
    r.all().forEach(p -> who.put(key(p.email()), p));
    for (GitHistory.Change f : c.changes()) {
      List<Part> ps = r.parts(f.path());
      int[] a = f.added() < 0 ? null : shares(f.added(), ps);
      int[] d = f.deleted() < 0 ? null : shares(f.deleted(), ps);
      for (int i = 0; i < ps.size(); i++) {
        who.putIfAbsent(key(ps.get(i).email()), ps.get(i));
        int ai = a == null ? -1 : a[i];
        int di = d == null ? -1 : d[i];
        if (ai != 0 || di != 0) {
          byPerson
              .computeIfAbsent(key(ps.get(i).email()), x -> new ArrayList<>())
              .add(new GitHistory.Change(f.path(), ai, di));
        }
      }
    }
    List<GitHistory.Commit> out = new ArrayList<>();
    for (Part p : who.values()) {
      List<GitHistory.Change> fs = byPerson.getOrDefault(key(p.email()), List.of());
      if (!fs.isEmpty() || c.changes().isEmpty()) {
        out.add(
            new GitHistory.Commit(
                pieceId(c.id(), r.all(), p), c.time(), p.name(), p.email(), c.subject(), fs));
      }
    }
    return out;
  }

  /** 지금 줄 한 덩이를 몫대로. 원래 커밋 그대로(관측)이고 한 사람 몫이면 추정 아님. 추정 조각은 {@code est} 에 적는다. */
  static List<GitHistory.Owned> split(
      GitHistory.Owned o, Restored r, String path, Map<String, String> est) {
    List<Part> ps = r.parts(path);
    if (ps.size() == 1 && r.exact()) {
      Part p = ps.get(0);
      return List.of(new GitHistory.Owned(o.commit(), o.time(), p.name(), p.email(), o.lines()));
    }
    int[] n = shares(o.lines(), ps);
    List<GitHistory.Owned> out = new ArrayList<>();
    for (int i = 0; i < ps.size(); i++) {
      if (n[i] > 0) {
        Part p = ps.get(i);
        String id = pieceId(o.commit(), r.all(), p);
        est.put(id, r.exact() ? BY_BLAME : r.how());
        out.add(new GitHistory.Owned(id, o.time(), p.name(), p.email(), n[i]));
      }
    }
    return out;
  }

  static boolean same(String a, String b) {
    return a != null && a.equalsIgnoreCase(b);
  }

  static String key(String email) {
    return email.toLowerCase(Locale.ROOT);
  }
}
