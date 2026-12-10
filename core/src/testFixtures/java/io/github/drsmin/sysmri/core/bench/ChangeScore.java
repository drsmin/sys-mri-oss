package io.github.drsmin.sysmri.core.bench;

import io.github.drsmin.sysmri.core.query.Change;
import io.github.drsmin.sysmri.core.query.ChangeImpact;
import io.github.drsmin.sysmri.core.query.ChangeImpactQuery;
import io.github.drsmin.sysmri.core.query.GraphQuery;
import io.github.drsmin.sysmri.core.query.QueryOptions;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 변경 영향 점수(AC-14): {@code change-impact.tsv} 의 시나리오마다 core {@link ChangeImpactQuery} 를 돌려 Y 는 나와야,
 * N 은 나오면 안 된다. CRUD 는 Y 줄에서 비교만 하고 따로 센다.
 *
 * @param row 기대 Y 수·찾은 수·N 에 걸린 수
 * @param missed 못 찾은 Y
 * @param trapHits 나온 N(오탐)
 * @param crudMismatches CRUD 가 다른 Y
 * @param candidates 후보(낮음 신뢰도)로만 찾은 Y
 * @param unlisted 정답셋 시나리오에 언급되지 않은 결과 항목(참고)
 */
public record ChangeScore(
    Scorecard.Row row,
    List<String> missed,
    List<String> trapHits,
    List<String> crudMismatches,
    List<String> candidates,
    List<String> unlisted) {

  static ChangeScore score(GraphQuery q, List<ExpectedSet.ChangeRow> rows) {
    Map<String, List<ExpectedSet.ChangeRow>> byScenario = new LinkedHashMap<>();
    rows.forEach(
        r ->
            byScenario
                .computeIfAbsent(r.scenario() + "\t" + r.change(), k -> new ArrayList<>())
                .add(r));
    ChangeImpactQuery query = new ChangeImpactQuery(q);
    List<String> missed = new ArrayList<>();
    List<String> traps = new ArrayList<>();
    List<String> crud = new ArrayList<>();
    List<String> candidates = new ArrayList<>();
    List<String> unlisted = new ArrayList<>();
    int expected = 0;
    int crudChecked = 0;
    for (List<ExpectedSet.ChangeRow> group : byScenario.values()) {
      ExpectedSet.ChangeRow first = group.get(0);
      ChangeImpact result =
          query.run(List.of(Change.parse(first.change())), QueryOptions.DEFAULT.withLimit(10_000));
      Map<String, ChangeImpact.Item> got = index(result);
      Set<String> mentioned = new HashSet<>();
      for (ExpectedSet.ChangeRow r : group) {
        String key = r.kind() + " " + r.id();
        mentioned.add(key);
        ChangeImpact.Item hit = got.get(key);
        String label = r.scenario() + " " + key;
        if (!r.affected()) {
          if (hit != null) {
            traps.add(label + " (" + hit.confidence().label() + ")");
          }
          continue;
        }
        expected++;
        if (hit == null) {
          missed.add(label);
          continue;
        }
        if (hit.candidate()) {
          candidates.add(label);
        }
        if (!r.crud().equals("-")) {
          crudChecked++;
          if (!normalize(r.crud()).equals(hit.crud())) {
            crud.add(label + " 기대 " + normalize(r.crud()) + ", 실제 " + hit.crud());
          }
        }
      }
      got.keySet().stream()
          .filter(k -> !mentioned.contains(k))
          .sorted()
          .forEach(k -> unlisted.add(first.scenario() + " " + k));
    }
    int found = expected - missed.size();
    String note =
        "CRUD 일치 "
            + (crudChecked - crud.size())
            + "/"
            + crudChecked
            + ", 후보로만 찾음 "
            + candidates.size();
    return new ChangeScore(
        new Scorecard.Row("변경 영향(AC-14)", true, expected, found, traps.size(), note),
        missed,
        traps,
        crud,
        candidates,
        unlisted);
  }

  /** "종류 id" → 항목. */
  private static Map<String, ChangeImpact.Item> index(ChangeImpact r) {
    Map<String, ChangeImpact.Item> out = new HashMap<>();
    r.screens().forEach(i -> out.put("SCREEN " + i.id(), i));
    r.transactions().forEach(i -> out.put("TXCODE " + i.id(), i));
    r.tables().forEach(i -> out.put("TABLE " + i.id(), i));
    r.code().forEach(i -> out.put("CODE " + i.id(), i));
    return out;
  }

  private static String normalize(String crud) {
    StringBuilder out = new StringBuilder();
    for (char c : "CRUD".toCharArray()) {
      if (crud.indexOf(c) >= 0) {
        out.append(c);
      }
    }
    return out.toString();
  }
}
