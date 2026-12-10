package io.github.drsmin.sysmri.core.difficulty;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** 거래 점수 → 모듈 점수(FR-111). 가중치 = 그 거래의 노드 중 그 모듈에 있는 수(많이 걸친 모듈일수록 그 거래 몫이 크다). */
final class ModuleAggregator {

  private ModuleAggregator() {}

  static List<ModuleScore> aggregate(
      List<TransactionScore> ranked, List<TransactionFacts> facts, DifficultyWeights weights) {
    Map<String, TransactionFacts> byEntry = new HashMap<>();
    facts.forEach(f -> byEntry.put(f.tx().entry(), f));
    Map<String, List<TransactionScore>> members = new TreeMap<>();
    for (TransactionScore s : ranked) {
      for (String m : byEntry.get(s.entry()).moduleNodes().keySet()) {
        members.computeIfAbsent(m, k -> new ArrayList<>()).add(s);
      }
    }
    List<ModuleScore> out = new ArrayList<>();
    members.forEach((module, txs) -> out.add(module(module, txs, byEntry, weights.sharedModule())));
    out.sort(Comparator.comparingInt(ModuleScore::score).thenComparing(ModuleScore::module));
    return out;
  }

  private static ModuleScore module(
      String module,
      List<TransactionScore> txs,
      Map<String, TransactionFacts> byEntry,
      int sharedAt) {
    long total = 0;
    long weight = 0;
    Map<Component, Long> comp = new EnumMap<>(Component.class);
    for (TransactionScore s : txs) {
      int w = byEntry.get(s.entry()).moduleNodes().get(module);
      total += (long) w * s.score();
      weight += w;
      for (Component c : Component.values()) {
        comp.merge(c, (long) w * s.component(c), Long::sum);
      }
    }
    Map<Component, Integer> avg = new EnumMap<>(Component.class);
    for (Component c : Component.values()) {
      avg.put(c, round(comp.getOrDefault(c, 0L), weight));
    }
    int min = txs.stream().mapToInt(TransactionScore::score).min().orElse(0);
    int max = txs.stream().mapToInt(TransactionScore::score).max().orElse(0);
    return new ModuleScore(
        module,
        round(total, weight),
        avg,
        txs.size(),
        min,
        max,
        txs.size() >= sharedAt,
        txs.stream().map(TransactionScore::entry).toList());
  }

  private static int round(long sum, long weight) {
    return weight == 0 ? 0 : (int) Math.round((double) sum / weight);
  }
}
