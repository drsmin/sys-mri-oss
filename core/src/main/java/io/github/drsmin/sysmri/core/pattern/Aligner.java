package io.github.drsmin.sysmri.core.pattern;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 결정론적 정렬(FR-82): 관측 단계와 패턴 단계의 최장 공통 부분열. 일치율 = 맞은 단계 ÷ (필수 단계 + 맞은 선택 단계 + 추가 단계). 7단계 패턴에서 하나가
 * 빠지면 6/7 = 86% 다(FR-83 의 예). 같은 이름이 누락과 추가에 모두 있으면 순서가 다른 것으로 본다.
 */
final class Aligner {

  private Aligner() {}

  static Match align(List<Step> observed, PatternDef p) {
    List<Stage> want = p.stages();
    int n = observed.size();
    int m = want.size();
    int[][] dp = table(observed, want);
    List<Step> extra = new ArrayList<>();
    List<Stage> missing = new ArrayList<>();
    int matched = 0;
    int matchedOptional = 0;
    int i = 0;
    int j = 0;
    while (i < n || j < m) {
      if (i < n
          && j < m
          && same(observed.get(i), want.get(j))
          && dp[i][j] == dp[i + 1][j + 1] + 1) {
        matched++;
        matchedOptional += want.get(j).optional() ? 1 : 0;
        i++;
        j++;
      } else if (j < m && (i == n || dp[i][j + 1] >= dp[i + 1][j])) {
        missing.add(want.get(j++));
      } else {
        extra.add(observed.get(i++));
      }
    }
    return result(p, matched, matchedOptional, extra, missing);
  }

  /** {@code dp[i][j]} = observed[i..] 와 want[j..] 의 최장 공통 부분열 길이. */
  private static int[][] table(List<Step> observed, List<Stage> want) {
    int n = observed.size();
    int m = want.size();
    int[][] dp = new int[n + 1][m + 1];
    for (int i = n - 1; i >= 0; i--) {
      for (int j = m - 1; j >= 0; j--) {
        dp[i][j] =
            same(observed.get(i), want.get(j))
                ? dp[i + 1][j + 1] + 1
                : Math.max(dp[i + 1][j], dp[i][j + 1]);
      }
    }
    return dp;
  }

  private static Match result(
      PatternDef p, int matched, int matchedOptional, List<Step> extra, List<Stage> missing) {
    Set<String> missingRequired = new LinkedHashSet<>();
    List<String> skipped = new ArrayList<>();
    for (Stage s : missing) {
      if (s.optional()) {
        skipped.add(s.name());
      } else {
        missingRequired.add(s.name());
      }
    }
    List<Deviation> dev = new ArrayList<>();
    Set<String> reordered = new LinkedHashSet<>();
    for (Step s : extra) {
      if (missingRequired.contains(s.stage()) && reordered.add(s.stage())) {
        dev.add(new Deviation(Deviation.Type.ORDER, s.stage(), s.ref(), s.location()));
      }
    }
    for (String s : missingRequired) {
      if (!reordered.contains(s)) {
        dev.add(new Deviation(Deviation.Type.MISSING, s, "", ""));
      }
    }
    for (Step s : extra) {
      if (!reordered.contains(s.stage())) {
        dev.add(new Deviation(Deviation.Type.EXTRA, s.stage(), s.ref(), s.location()));
      }
    }
    int denom = p.required() + matchedOptional + extra.size();
    int rate = denom == 0 ? 0 : (int) Math.round(100.0 * matched / denom);
    return new Match(p, null, rate, dev, skipped);
  }

  private static boolean same(Step s, Stage t) {
    return s.stage().equals(t.name());
  }
}
