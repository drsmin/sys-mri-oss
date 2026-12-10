package io.github.drsmin.sysmri.core.contrib;

import java.io.IOException;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * GitLab MR 목록(API {@code merge_requests?state=merged} 의 JSON) → 커밋별 실제 작성자 표({@link
 * CommitAuthors}, D-140). 스쿼시로 머지한 MR 만 쓴다: {@code squash_commit_sha} 가 있으면 그것, 없으면(옛 GitLab) 머지
 * 커밋의 두 번째 부모, 머지 커밋도 없으면(빨리 감기) 제목이 MR 제목과 같고 머지 시각 ±10분 안에 커밋된 줄기 커밋. 스쿼시하지 않은 MR 은 원래 커밋이 작성자를
 * 그대로 갖고 있어 건너뛴다.
 */
public final class GitLabAuthors {

  private static final long WINDOW = 600;

  /** 결과: 표 글과 셈. */
  public record Result(String text, int mrs, int squashed, int mapped, List<String> missed) {}

  private GitLabAuthors() {}

  /**
   * @param mrs API 가 준 MR 들(JSON 객체를 Map 으로)
   * @param repo 원문 git 저장소(두 번째 부모·제목 맞추기용, null 이면 squash_commit_sha 만)
   */
  public static Result of(List<Map<String, Object>> mrs, Path repo) throws IOException {
    Map<String, List<String[]>> byTitle = repo == null ? Map.of() : subjects(repo);
    StringBuilder sb = new StringBuilder(CommitAuthors.header());
    int squashed = 0;
    int mapped = 0;
    List<String> missed = new ArrayList<>();
    for (Map<String, Object> mr : mrs) {
      if (!Boolean.TRUE.equals(mr.get("squash"))) {
        continue;
      }
      squashed++;
      Map<String, Object> author = map(mr.get("author"));
      String name = str(author.get("name"));
      String user = str(author.get("username"));
      String sha = commit(mr, repo, byTitle);
      String ref = str(mr.get("references") instanceof Map<?, ?> r ? r.get("full") : null);
      String label = ref.isEmpty() ? "!" + str(mr.get("iid")) : ref;
      if (sha.isEmpty() || name.isEmpty()) {
        missed.add(label + " " + str(mr.get("title")));
        continue;
      }
      // 메일은 API 가 감춘다 — 아이디로 만든 자리 메일(같은 이름이면 git 쪽 사람과 묶인다)
      sb.append("# ").append(label).append(' ').append(clean(str(mr.get("title")))).append('\n');
      sb.append(CommitAuthors.line(sha, name, user.isEmpty() ? "" : user + "@gitlab")).append('\n');
      mapped++;
    }
    return new Result(sb.toString(), mrs.size(), squashed, mapped, missed);
  }

  private static String commit(
      Map<String, Object> mr, Path repo, Map<String, List<String[]>> byTitle) throws IOException {
    String squash = str(mr.get("squash_commit_sha"));
    if (!squash.isEmpty()) {
      return squash;
    }
    String merge = str(mr.get("merge_commit_sha"));
    if (repo == null) {
      return "";
    }
    if (!merge.isEmpty()) {
      try {
        return GitRunner.run(repo, List.of("rev-parse", "--verify", "-q", merge + "^2")).strip();
      } catch (IOException e) {
        return ""; // 저장소에 없는 머지(다른 브랜치)
      }
    }
    String merged = str(mr.get("merged_at"));
    if (merged.isEmpty()) {
      return "";
    }
    long at = OffsetDateTime.parse(merged).toEpochSecond();
    for (String[] c : byTitle.getOrDefault(norm(str(mr.get("title"))), List.of())) {
      if (Math.abs(Long.parseLong(c[1]) - at) <= WINDOW) {
        return c[0];
      }
    }
    return "";
  }

  /** 줄기 커밋 제목 → [해시, 커밋 시각]. */
  private static Map<String, List<String[]>> subjects(Path repo) throws IOException {
    Map<String, List<String[]>> m = new HashMap<>();
    for (String l :
        GitRunner.run(repo, List.of("log", "--no-merges", "--format=%H%x1f%ct%x1f%s", "HEAD"))
            .split("\n")) {
      String[] p = l.split("\u001f", -1);
      if (p.length >= 3) {
        m.computeIfAbsent(norm(p[2]), k -> new ArrayList<>())
            .add(new String[] {p[0], p[1].strip()});
      }
    }
    return m;
  }

  private static String norm(String s) {
    return s.strip().toLowerCase(Locale.ROOT);
  }

  private static String clean(String s) {
    return s.replaceAll("[\\r\\n]", " ");
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> map(Object o) {
    return o instanceof Map<?, ?> m ? (Map<String, Object>) m : Map.of();
  }

  private static String str(Object o) {
    return o == null ? "" : String.valueOf(o).strip();
  }
}
