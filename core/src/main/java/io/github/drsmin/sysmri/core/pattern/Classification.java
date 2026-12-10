package io.github.drsmin.sysmri.core.pattern;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 시스템 전체 분류 결과: 거래 목록·패턴 통계(FR-86)·검토 대기열(FR-83).
 *
 * @param rules 쓴 규칙 묶음(버전 확인용)
 * @param transactions 거래(진입점 id 순)
 */
public record Classification(PatternRules rules, List<Transaction> transactions) {

  public Classification {
    transactions = List.copyOf(transactions);
  }

  /**
   * 패턴 하나의 통계.
   *
   * @param pattern 패턴
   * @param transactions 대표 패턴이 이것인 거래 수
   * @param full 그중 FULL·VARIANT
   * @param averageRate 평균 일치율(거래 없으면 0)
   * @param entries 거래 진입점 id(순서대로)
   */
  public record PatternStat(
      PatternDef pattern, int transactions, int full, int averageRate, List<String> entries) {

    public PatternStat {
      entries = List.copyOf(entries);
    }
  }

  /** 패턴별 통계(규칙 파일 순, 꺼진 패턴 제외). */
  public List<PatternStat> stats() {
    Map<String, List<Transaction>> by = new LinkedHashMap<>();
    rules.enabledPatterns().forEach(p -> by.put(p.id(), new ArrayList<>()));
    for (Transaction t : transactions) {
      if (t.pattern() != null) {
        by.computeIfAbsent(t.pattern().id(), k -> new ArrayList<>()).add(t);
      }
    }
    List<PatternStat> out = new ArrayList<>();
    for (PatternDef p : rules.enabledPatterns()) {
      List<Transaction> ts = by.get(p.id());
      int full =
          (int)
              ts.stream()
                  .filter(
                      t ->
                          t.level() == Transaction.Level.FULL
                              || t.level() == Transaction.Level.VARIANT)
                  .count();
      int avg =
          ts.isEmpty()
              ? 0
              : (int) Math.round(ts.stream().mapToInt(Transaction::rate).average().orElse(0));
      out.add(
          new PatternStat(p, ts.size(), full, avg, ts.stream().map(Transaction::entry).toList()));
    }
    return out;
  }

  /** 미분류 거래. */
  public List<Transaction> unclassified() {
    return transactions.stream().filter(t -> t.level() == Transaction.Level.NONE).toList();
  }

  /** 검토 대기열: 일치율 낮은 순 → 진입점 id 순. 예외 표시는 뺀다. */
  public List<Transaction> reviewQueue(int threshold) {
    return transactions.stream()
        .filter(t -> t.needsReview(threshold))
        .sorted(Comparator.comparingInt(Transaction::rate).thenComparing(Transaction::entry))
        .toList();
  }

  /** 비정형 비율(%): FULL·VARIANT 가 아닌 거래 ÷ 전체 — 현대화 리스크 지표 입력(FR-86→FR-50). */
  public int irregularPercent() {
    if (transactions.isEmpty()) {
      return 0;
    }
    long irregular =
        transactions.stream()
            .filter(
                t -> t.level() != Transaction.Level.FULL && t.level() != Transaction.Level.VARIANT)
            .count();
    return (int) Math.round(100.0 * irregular / transactions.size());
  }

  /** 진입점 id 로 찾기. */
  public Optional<Transaction> find(String entry) {
    return transactions.stream().filter(t -> t.entry().equals(entry)).findFirst();
  }
}
