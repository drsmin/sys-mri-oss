package io.github.drsmin.sysmri.core.contrib;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * 형상 관리 이력(D-127): 커밋(누가·언제·어느 파일을 몇 줄)과 지금 줄의 주인({@code git blame}). 경로는 분석 원문 루트 기준({@code --src}
 * 가 저장소 안 하위 폴더면 그 앞을 뗀다). {@link GitRunner} 가 저장소에서 모으고, 같은 내용을 글 파일({@code sysmri-git/1})로 쓰고 읽어
 * git 이 없는 자리(망 분리)에서도 다시 분석한다.
 *
 * @param head 기준 커밋(HEAD)
 * @param headTime 기준 커밋 시각(초). "최근"·"활동 중" 은 벽시계가 아니라 이 시각으로 잰다 — 같은 이력 → 같은 답
 * @param shallow 얕은 복제라 이력이 잘렸다
 * @param commits 커밋(병합 커밋 제외, 최신 먼저)
 * @param blame 파일 → 지금 줄의 주인(커밋별 줄 수)
 * @param notes 모으면서 남긴 말(뺀 파일 수·시간 제한 등)
 * @param merges 첫 부모 줄기의 머지 커밋(MR 머지 승인, D-140) — 기여 줄로는 세지 않고 "머지한 MR" 수로만
 * @param estimated 작성자가 추정인 커밋 id → 까닭(D-153). 스쿼시 커밋을 원래 작성자별로 나눈 조각({@code <해시>~<n>})이 커밋과 지금
 *     줄(blame) 양쪽에 쓰인다. 까닭: branch(브랜치 커밋 줄 수로 나눔)·co-authored(공동 작성자에게 고르게)·blame(지금 줄만 나눔)
 * @param ai 커밋 → 메시지의 AI·공동 작성 단서 줄(D-154). 어느 AI 도우미인지는 분석 때 기준 contrib.ai.tools 로 가린다
 */
public record GitHistory(
    String head,
    long headTime,
    boolean shallow,
    List<GitHistory.Commit> commits,
    Map<String, List<GitHistory.Owned>> blame,
    List<String> notes,
    List<GitHistory.Merge> merges,
    Map<String, String> estimated,
    Map<String, String> ai) {

  public static final String FORMAT = "sysmri-git/1";

  /**
   * 커밋 하나.
   *
   * @param id 커밋 해시
   * @param time 작성 시각(초)
   * @param name 작성자 이름(.mailmap 적용 후)
   * @param email 작성자 메일(.mailmap 적용 후)
   * @param subject 제목 한 줄
   * @param changes 바꾼 파일(공백만 바뀐 줄은 뺀 수)
   */
  public record Commit(
      String id, long time, String name, String email, String subject, List<Change> changes) {

    public Commit {
      changes = List.copyOf(changes);
    }

    /** 더하고 지운 줄 합(이진 파일 제외). */
    public int lines() {
      return changes.stream()
          .mapToInt(c -> Math.max(0, c.added()) + Math.max(0, c.deleted()))
          .sum();
    }
  }

  /** 바꾼 파일 하나. 이진 파일이면 더함·지움이 -1. */
  public record Change(String path, int added, int deleted) {}

  /**
   * 머지 커밋 하나(D-140).
   *
   * @param id 머지 커밋
   * @param time 시각(초)
   * @param name 머지한 사람
   * @param email 메일
   * @param squashed 두 번째 부모 쪽이 머지한 사람이 쓴 커밋 하나뿐(스쿼시로 작성자가 바뀐 것으로 보임)
   * @param restored 그 스쿼시 커밋의 작성자를 MR 원래 커밋에서 되살렸다
   */
  public record Merge(
      String id, long time, String name, String email, boolean squashed, boolean restored) {}

  /** 파일의 지금 줄 중 한 커밋이 남긴 것. */
  public record Owned(String commit, long time, String name, String email, int lines) {}

  public GitHistory {
    commits = List.copyOf(commits);
    Map<String, List<Owned>> b = new TreeMap<>();
    blame.forEach((k, v) -> b.put(k, List.copyOf(v)));
    blame = java.util.Collections.unmodifiableMap(b);
    notes = List.copyOf(notes);
    merges = merges == null ? List.of() : List.copyOf(merges);
    estimated =
        estimated == null
            ? Map.of()
            : java.util.Collections.unmodifiableMap(new TreeMap<>(estimated));
    ai = ai == null ? Map.of() : java.util.Collections.unmodifiableMap(new TreeMap<>(ai));
  }

  /** 커밋(조각이면 원래 스쿼시 커밋)의 AI·공동 작성 단서 줄(D-154, 없으면 null). */
  public String aiEvidence(String commit) {
    String e = ai.get(commit);
    int t = commit.indexOf('~');
    return e != null || t < 0 ? e : ai.get(commit.substring(0, t));
  }

  /** 작성자가 추정인 커밋(스쿼시를 나눈 조각)인가(D-153). */
  public boolean estimated(String commit) {
    return estimated.containsKey(commit);
  }

  public GitHistory(
      String head,
      long headTime,
      boolean shallow,
      List<Commit> commits,
      Map<String, List<Owned>> blame,
      List<String> notes) {
    this(head, headTime, shallow, commits, blame, notes, List.of(), Map.of(), Map.of());
  }

  public static GitHistory none() {
    return new GitHistory("", 0, false, List.of(), Map.of(), List.of());
  }

  /** 커밋·주인 줄의 작성자를 바꾼 사본(D-140). {@code who} 는 (커밋, 파일) → 새 (이름, 메일), null 이면 그대로. */
  public GitHistory reassign(
      java.util.function.BiFunction<String, String, String[]> who, List<String> moreNotes) {
    List<Commit> cs = new ArrayList<>();
    Map<String, String> est = new TreeMap<>(estimated); // 작성자 표로 바로잡은 조각은 더는 추정이 아니다
    for (Commit c : commits) {
      String[] w = who.apply(c.id(), null);
      if (w != null) {
        est.remove(c.id());
      }
      cs.add(w == null ? c : new Commit(c.id(), c.time(), w[0], w[1], c.subject(), c.changes()));
    }
    Map<String, List<Owned>> b = new TreeMap<>();
    blame.forEach(
        (path, os) -> {
          List<Owned> out = new ArrayList<>();
          for (Owned o : os) {
            String[] w = who.apply(o.commit(), path);
            if (w != null) {
              est.remove(o.commit());
            }
            out.add(w == null ? o : new Owned(o.commit(), o.time(), w[0], w[1], o.lines()));
          }
          b.put(path, out);
        });
    List<String> ns = new ArrayList<>(notes);
    ns.addAll(moreNotes);
    return new GitHistory(head, headTime, shallow, cs, b, ns, merges, est, ai);
  }

  public boolean empty() {
    return commits.isEmpty() && blame.isEmpty();
  }

  /**
   * {@code git log --no-merges --no-renames -w --numstat
   * --format=%x1e%H%x1f%ct%x1f%aN%x1f%aE%x1f%s} 출력 읽기.
   *
   * @param prefix 저장소 루트 기준 원문 폴더({@code a/b/}, 루트면 빈 값). 밖의 파일은 버린다
   */
  public static List<Commit> parseLog(String text, String prefix) {
    List<Commit> out = new ArrayList<>();
    for (String rec : text.split("\u001e")) {
      if (rec.isBlank()) {
        continue;
      }
      String[] lines = rec.split("\r?\n");
      String[] h = lines[0].split("\u001f", -1);
      if (h.length < 5) {
        continue;
      }
      List<Change> cs = new ArrayList<>();
      for (int i = 1; i < lines.length; i++) {
        String[] p = lines[i].split("\t", 3);
        if (p.length < 3) {
          continue;
        }
        String path = strip(unquote(p[2]), prefix);
        if (path == null) {
          continue;
        }
        cs.add(new Change(path, num(p[0]), num(p[1])));
      }
      out.add(new Commit(h[0], lnum(h[1]), h[2].strip(), h[3].strip(), h[4].strip(), cs));
    }
    return out;
  }

  /** {@code git blame --porcelain} 출력 → 커밋별 줄 수(처음 나온 순). */
  public static List<Owned> parseBlame(String text) {
    Map<String, String[]> info = new LinkedHashMap<>();
    Map<String, Integer> count = new LinkedHashMap<>();
    String cur = null;
    for (String l : text.split("\n", -1)) {
      if (l.startsWith("\t")) {
        if (cur != null) {
          count.merge(cur, 1, Integer::sum);
        }
        continue;
      }
      int sp = l.indexOf(' ');
      String first = sp < 0 ? l : l.substring(0, sp);
      if (first.length() == 40 && first.chars().allMatch(c -> Character.digit(c, 16) >= 0)) {
        cur = first;
        info.computeIfAbsent(cur, k -> new String[] {"", "", "0"});
      } else if (cur != null && sp > 0) {
        String v = l.substring(sp + 1);
        switch (first) {
          case "author" -> info.get(cur)[0] = v.strip();
          case "author-mail" -> info.get(cur)[1] = v.strip().replaceAll("^<|>$", "");
          case "author-time" -> info.get(cur)[2] = v.strip();
          default -> {}
        }
      }
    }
    List<Owned> out = new ArrayList<>();
    count.forEach(
        (c, n) -> {
          String[] i = info.get(c);
          out.add(new Owned(c, lnum(i[2]), i[0], i[1], n));
        });
    return out;
  }

  /** 저장소 루트 기준 경로 → 원문 루트 기준(밖이면 null). */
  static String strip(String path, String prefix) {
    if (prefix == null || prefix.isEmpty()) {
      return path;
    }
    return path.startsWith(prefix) ? path.substring(prefix.length()) : null;
  }

  /** git 이 따옴표로 감싼 경로("a\303\251.java")를 푼다. */
  static String unquote(String p) {
    if (p.length() < 2 || p.charAt(0) != '"' || p.charAt(p.length() - 1) != '"') {
      return p;
    }
    java.io.ByteArrayOutputStream buf = new java.io.ByteArrayOutputStream();
    String s = p.substring(1, p.length() - 1);
    for (int i = 0; i < s.length(); i++) {
      char c = s.charAt(i);
      if (c == '\\' && i + 1 < s.length()) {
        char n = s.charAt(++i);
        if (n >= '0' && n <= '7' && i + 2 < s.length()) {
          buf.write(Integer.parseInt(s.substring(i, i + 3), 8));
          i += 2;
        } else {
          buf.write(
              switch (n) {
                case 't' -> '\t';
                case 'n' -> '\n';
                default -> n;
              });
        }
      } else {
        byte[] b = String.valueOf(c).getBytes(StandardCharsets.UTF_8);
        buf.write(b, 0, b.length);
      }
    }
    return buf.toString(StandardCharsets.UTF_8);
  }

  private static int num(String s) {
    try {
      return Integer.parseInt(s.trim());
    } catch (NumberFormatException e) {
      return -1; // 이진 파일 "-"
    }
  }

  private static long lnum(String s) {
    try {
      return Long.parseLong(s.trim());
    } catch (NumberFormatException e) {
      return 0;
    }
  }

  // ── 글 파일 sysmri-git/1 ──

  /** 글 파일로 쓴다(탭 구분, 이름·제목의 탭·줄바꿈은 빈칸으로). */
  public String write() {
    StringBuilder sb = new StringBuilder();
    sb.append("# ").append(FORMAT).append('\n');
    sb.append("head\t").append(head).append('\t').append(headTime).append('\n');
    if (shallow) {
      sb.append("shallow\n");
    }
    for (String n : notes) {
      sb.append("note\t").append(clean(n)).append('\n');
    }
    for (Merge m : merges) {
      sb.append("M\t")
          .append(m.id())
          .append('\t')
          .append(m.time())
          .append('\t')
          .append(clean(m.name()))
          .append('\t')
          .append(clean(m.email()))
          .append('\t')
          .append(m.squashed() ? 1 : 0)
          .append('\t')
          .append(m.restored() ? 1 : 0)
          .append('\n');
    }
    estimated.forEach(
        (id, how) -> sb.append("E\t").append(id).append('\t').append(how).append('\n'));
    ai.forEach((id, e) -> sb.append("A\t").append(id).append('\t').append(clean(e)).append('\n'));
    for (Commit c : commits) {
      sb.append("C\t")
          .append(c.id())
          .append('\t')
          .append(c.time())
          .append('\t')
          .append(clean(c.name()))
          .append('\t')
          .append(clean(c.email()))
          .append('\t')
          .append(clean(c.subject()))
          .append('\n');
      for (Change f : c.changes()) {
        sb.append("F\t")
            .append(f.added())
            .append('\t')
            .append(f.deleted())
            .append('\t')
            .append(clean(f.path()))
            .append('\n');
      }
    }
    blame.forEach(
        (path, os) -> {
          sb.append("B\t").append(clean(path)).append('\n');
          for (Owned o : os) {
            sb.append("O\t")
                .append(o.lines())
                .append('\t')
                .append(o.time())
                .append('\t')
                .append(o.commit())
                .append('\t')
                .append(clean(o.name()))
                .append('\t')
                .append(clean(o.email()))
                .append('\n');
          }
        });
    return sb.toString();
  }

  private static String clean(String s) {
    return s == null ? "" : s.replaceAll("[\\t\\r\\n]", " ");
  }

  public void writeTo(Path file) throws IOException {
    Files.writeString(file, write(), StandardCharsets.UTF_8);
  }

  /** 글 파일 읽기. 형식 머리가 없거나 줄이 깨졌으면 줄 번호와 함께 거절한다. */
  public static GitHistory read(String text, String where) {
    String[] lines = text.split("\r?\n");
    if (lines.length == 0 || !lines[0].strip().equals("# " + FORMAT)) {
      throw new IllegalArgumentException(where + ":1 형상 이력 파일 머리가 '# " + FORMAT + "' 가 아니다");
    }
    Reader r = new Reader();
    for (int i = 1; i < lines.length; i++) {
      String l = lines[i];
      if (l.isBlank() || l.startsWith("#")) {
        continue;
      }
      try {
        r.line(l.split("\t", -1));
      } catch (ArrayIndexOutOfBoundsException | NumberFormatException e) {
        throw new IllegalArgumentException(where + ":" + (i + 1) + " 칸이 모자라거나 숫자가 아니다: " + l);
      } catch (IllegalArgumentException e) {
        throw new IllegalArgumentException(where + ":" + (i + 1) + " " + e.getMessage());
      }
    }
    return r.done();
  }

  /** 글 파일 한 줄씩. */
  private static final class Reader {
    private String head = "";
    private long headTime;
    private boolean shallow;
    private final List<String> notes = new ArrayList<>();
    private final List<Merge> merges = new ArrayList<>();
    private final Map<String, String> estimated = new TreeMap<>();
    private final Map<String, String> ai = new TreeMap<>();
    private final List<Commit> commits = new ArrayList<>();
    private final Map<String, List<Owned>> blame = new TreeMap<>();
    private String[] cur;
    private List<Change> changes = new ArrayList<>();
    private List<Owned> owned;

    void line(String[] p) {
      switch (p[0]) {
        case "head" -> {
          head = p[1];
          headTime = Long.parseLong(p[2]);
        }
        case "shallow" -> shallow = true;
        case "note" -> notes.add(p[1]);
        case "M" ->
            merges.add(
                new Merge(
                    p[1], Long.parseLong(p[2]), p[3], p[4], "1".equals(p[5]), "1".equals(p[6])));
        case "E" -> estimated.put(p[1], p[2]);
        case "A" -> ai.put(p[1], p[2]);
        case "C" -> {
          flush();
          cur = new String[] {p[1], p[2], p[3], p[4], p[5]};
          changes = new ArrayList<>();
        }
        case "F" -> file(p);
        case "B" -> {
          owned = new ArrayList<>();
          blame.put(p[1], owned);
        }
        case "O" -> owner(p);
        default -> throw new IllegalArgumentException("모르는 줄 종류 " + p[0]);
      }
    }

    private void file(String[] p) {
      if (cur == null) {
        throw new IllegalArgumentException("커밋(C) 줄 앞의 파일(F) 줄");
      }
      changes.add(new Change(p[3], Integer.parseInt(p[1]), Integer.parseInt(p[2])));
    }

    private void owner(String[] p) {
      if (owned == null) {
        throw new IllegalArgumentException("파일(B) 줄 앞의 주인(O) 줄");
      }
      owned.add(new Owned(p[3], Long.parseLong(p[2]), p[4], p[5], Integer.parseInt(p[1])));
    }

    private void flush() {
      if (cur != null) {
        commits.add(new Commit(cur[0], Long.parseLong(cur[1]), cur[2], cur[3], cur[4], changes));
      }
    }

    GitHistory done() {
      flush();
      return new GitHistory(head, headTime, shallow, commits, blame, notes, merges, estimated, ai);
    }
  }

  public static GitHistory load(Path file) throws IOException {
    return read(Files.readString(file, StandardCharsets.UTF_8), file.getFileName().toString());
  }
}
