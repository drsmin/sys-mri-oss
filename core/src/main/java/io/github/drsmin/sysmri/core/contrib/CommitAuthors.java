package io.github.drsmin.sysmri.core.contrib;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 커밋별 실제 작성자 표(D-140, {@code --commit-authors}, {@code sysmri-commit-authors/1}): {@code <커밋 해시(7자
 * 이상)> = 이름 <메일>}. MR 스쿼시 머지로 작성자가 머지한 사람으로 바뀐 커밋을 MR 작성자로 돌린다. {@code sysmri gitlab-authors} 가
 * GitLab API 로 만들고, 사람이 고쳐 써도 된다. 메일이 없으면 이름으로 만든 자리 메일을 쓴다(같은 이름은 한 사람으로 묶인다).
 */
public final class CommitAuthors {

  public static final String FORMAT = "sysmri-commit-authors/1";

  private static final Pattern LINE =
      Pattern.compile("([0-9a-fA-F]{7,40})\\s*=\\s*([^<]+?)\\s*(?:<([^>]*)>)?\\s*");

  private final Map<String, List<String[]>> byShort;

  private CommitAuthors(Map<String, List<String[]>> byShort) {
    this.byShort = byShort;
  }

  public static CommitAuthors none() {
    return new CommitAuthors(Map.of());
  }

  public boolean empty() {
    return byShort.isEmpty();
  }

  /** 표 한 줄. */
  public static String line(String sha, String name, String email) {
    return sha
        + " = "
        + name.strip()
        + (email == null || email.isBlank() ? "" : " <" + email.strip() + ">");
  }

  /** 머리와 함께 쓴 글. */
  public static String header() {
    return "# " + FORMAT + "\n# <커밋 해시> = 이름 <메일> — MR 스쿼시 커밋을 실제 작성자로 돌린다\n";
  }

  public static CommitAuthors read(String text, String where) {
    String[] lines = text.split("\r?\n");
    if (lines.length == 0 || !lines[0].strip().equals("# " + FORMAT)) {
      throw new IllegalArgumentException(where + ":1 작성자 표 머리가 '# " + FORMAT + "' 가 아니다");
    }
    Map<String, List<String[]>> m = new HashMap<>();
    for (int i = 1; i < lines.length; i++) {
      String l = lines[i].strip();
      if (l.isEmpty() || l.startsWith("#")) {
        continue;
      }
      Matcher x = LINE.matcher(l);
      if (!x.matches()) {
        throw new IllegalArgumentException(
            where + ":" + (i + 1) + " '<커밋 해시> = 이름 <메일>' 꼴이 아니다: " + l);
      }
      String sha = x.group(1).toLowerCase(Locale.ROOT);
      String name = x.group(2).strip();
      String mail =
          x.group(3) == null || x.group(3).isBlank() ? placeholder(name) : x.group(3).strip();
      m.computeIfAbsent(sha.substring(0, 7), k -> new ArrayList<>())
          .add(new String[] {sha, name, mail});
    }
    return new CommitAuthors(m);
  }

  static String placeholder(String name) {
    return ContribAuthors.norm(name) + "@commit-authors";
  }

  public static CommitAuthors load(List<Path> files) throws IOException {
    Map<String, List<String[]>> m = new HashMap<>();
    for (Path f : files) {
      read(Files.readString(f, StandardCharsets.UTF_8), f.getFileName().toString())
          .byShort
          .forEach((k, v) -> m.computeIfAbsent(k, x -> new ArrayList<>()).addAll(v));
    }
    return new CommitAuthors(m);
  }

  /** 커밋 해시 → [이름, 메일](없으면 null). 표의 해시가 앞자리만이면 앞자리로 맞춘다. */
  String[] find(String commit) {
    if (commit == null || commit.length() < 7) {
      return null;
    }
    String c = commit.toLowerCase(Locale.ROOT);
    for (String[] e : byShort.getOrDefault(c.substring(0, 7), List.of())) {
      if (c.startsWith(e[0])) {
        return new String[] {e[1], e[2]};
      }
    }
    return null;
  }

  /** 이력에 얹는다(커밋 작성자·그 커밋이 남긴 지금 줄의 주인). */
  public GitHistory apply(GitHistory h) {
    if (empty() || h.empty()) {
      return h;
    }
    Set<String> hit = new HashSet<>();
    h.commits().stream().filter(c -> find(c.id()) != null).forEach(c -> hit.add(c.id()));
    List<String> note = List.of("작성자 표(--commit-authors)로 커밋 " + hit.size() + "개의 작성자를 바로잡았다");
    return h.reassign((id, path) -> find(id), note);
  }
}
