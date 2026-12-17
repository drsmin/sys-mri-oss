package io.github.drsmin.sysmri.core.contrib;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * AI 도우미별 기여 세기(D-154). 사람 몫은 그대로 두고 따로 센다: 함께 쓴 커밋(꼬리말·Generated with 줄)과 AI 가 작성자인 커밋, 그 줄, 지금
 * 코드에 남은 줄. 스쿼시 조각({@code <해시>~<n>})은 한 커밋으로 센다.
 */
final class ContribAiTally {

  private static final class Use {
    final Set<String> commits = new HashSet<>();
    final Set<String> authored = new HashSet<>();
    final Set<String> people = new HashSet<>();
    int lines;
    int current;
  }

  private final ContribAi ai;
  private final GitHistory h;
  private final Map<String, Use> uses = new TreeMap<>();
  private int total;

  ContribAiTally(ContribAi ai, GitHistory h) {
    this.ai = ai;
    this.h = h;
  }

  /** 이 커밋을 함께 쓴 AI 도우미(작성자가 AI 면 그것만). */
  Set<String> tools(String commit, String name, String email) {
    String a = ai.author(name, email);
    return a != null ? Set.of(a) : ai.tools(h.aiEvidence(commit));
  }

  /** 기간 안 센 커밋 하나. {@code who} 는 사람(AI 가 작성자면 null). */
  void commit(String commit, Set<String> tools, String who, int lines) {
    String base = base(commit);
    for (String t : tools) {
      Use u = uses.computeIfAbsent(t, k -> new Use());
      if (u.commits.add(base) || commit.contains("~")) {
        u.lines += lines; // 조각은 줄만 더한다
      }
      if (who == null) {
        u.authored.add(base);
      } else {
        u.people.add(who);
      }
    }
  }

  /** 지금 줄 한 덩이(대량·뺄 파일 제외). */
  void owned(Set<String> tools, int lines) {
    total += lines;
    tools.forEach(t -> uses.computeIfAbsent(t, k -> new Use()).current += lines);
  }

  List<Contrib.AiUse> result() {
    List<Contrib.AiUse> out = new ArrayList<>();
    uses.forEach(
        (t, u) -> {
          if (!u.commits.isEmpty() || u.current > 0) {
            out.add(
                new Contrib.AiUse(
                    t,
                    u.commits.size(),
                    u.authored.size(),
                    u.lines,
                    u.people.size(),
                    u.current,
                    total == 0 ? 0 : (double) u.current / total));
          }
        });
    out.sort(
        Comparator.comparingInt(Contrib.AiUse::commits)
            .reversed()
            .thenComparing(Contrib.AiUse::tool));
    return out;
  }

  private static String base(String commit) {
    int t = commit.indexOf('~');
    return t < 0 ? commit : commit.substring(0, t);
  }
}
