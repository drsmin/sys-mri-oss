package io.github.drsmin.sysmri.core.contrib;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.ToIntFunction;
import java.util.regex.Pattern;

/**
 * 담당자 이름(D-127): 같은 사람 묶기({@link ContribAuthors})·사람 아님(봇·공용 계정) 표시·표시 이름(별칭 표 → 가장 많이 쓴 이름) · 익명이면
 * 지금 줄 많은 순 "개발자 A·B…". 같은 표시 이름이 둘이면 뒤에 번호.
 */
final class ContribNames {

  private final ContribAuthors authors;
  private final ContribConfig cfg;
  private final ContribAi ai;
  private final Set<String> nonHuman = new HashSet<>();
  private final Map<String, String> names = new HashMap<>();
  private final Map<String, Map<String, Integer>> seen = new HashMap<>();

  ContribNames(GitHistory h, ContribConfig cfg, ContribAuthors authors) {
    this.authors = authors;
    this.cfg = cfg;
    this.ai = ContribAi.of(cfg);
    for (GitHistory.Commit c : h.commits()) {
      authors.see(c.name(), c.email());
    }
    h.blame().values().forEach(os -> os.forEach(o -> authors.see(o.name(), o.email())));
    h.merges().forEach(m -> authors.see(m.name(), m.email()));
    for (GitHistory.Commit c : h.commits()) {
      look(c.name(), c.email(), 1);
    }
    h.blame().values().forEach(os -> os.forEach(o -> look(o.name(), o.email(), 0)));
    h.merges().forEach(m -> look(m.name(), m.email(), 0));
    seen.forEach(
        (id, ns) ->
            names.putIfAbsent(
                id,
                ns.entrySet().stream()
                    .max(
                        Map.Entry.<String, Integer>comparingByValue()
                            .thenComparing(Map.Entry::getKey, Comparator.<String>reverseOrder()))
                    .map(Map.Entry::getKey)
                    .orElse(id)));
  }

  private void look(String name, String email, int weight) {
    Pattern bots = cfg.bots();
    String id = authors.id(name, email);
    seen.computeIfAbsent(id, k -> new TreeMap<>()).merge(name, weight, Integer::sum);
    if (bots.matcher(name).find()
        || bots.matcher(email).find()
        || ai.author(name, email) != null) { // AI 도우미가 직접 커밋(D-154) — 따로 센다
      nonHuman.add(id);
    }
    String a = authors.aliasName(name, email);
    if (a != null) {
      names.putIfAbsent(id, a);
    }
  }

  String id(String name, String email) {
    return authors.id(name, email);
  }

  ContribAi ai() {
    return ai;
  }

  boolean nonHuman(String id) {
    return nonHuman.contains(id);
  }

  String name(String id) {
    return names.getOrDefault(id, id);
  }

  int identities(String id) {
    return Math.max(1, seen.getOrDefault(id, Map.of()).size());
  }

  /** 사람이 다 정해진 뒤 표시 이름을 확정한다. */
  void finish(Set<String> people, Map<String, Integer> owned, ToIntFunction<String> commits) {
    if (!cfg.anonymize()) {
      Map<String, Integer> dup = new HashMap<>();
      for (String p : people) {
        String n = name(p);
        int k = dup.merge(n, 1, Integer::sum);
        names.put(p, k == 1 ? n : n + " (" + k + ")");
      }
      return;
    }
    List<String> order = new ArrayList<>(people);
    order.sort(
        Comparator.<String>comparingInt(p -> -owned.getOrDefault(p, 0))
            .thenComparingInt(p -> -commits.applyAsInt(p))
            .thenComparing(this::name));
    for (int i = 0; i < order.size(); i++) {
      names.put(order.get(i), "개발자 " + letters(i));
    }
  }

  static String letters(int i) {
    StringBuilder sb = new StringBuilder();
    int n = i;
    do {
      sb.insert(0, (char) ('A' + n % 26));
      n = n / 26 - 1;
    } while (n >= 0);
    return sb.toString();
  }
}
