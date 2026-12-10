package io.github.drsmin.sysmri.core.mri;

import io.github.drsmin.sysmri.core.mri.MriColumns.ColBox;
import io.github.drsmin.sysmri.core.mri.MriColumns.ColLink;
import io.github.drsmin.sysmri.core.mri.MriFlowMap.Cell;
import io.github.drsmin.sysmri.core.mri.MriFlowMap.Key;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * 거래 흐름 지도 접기(D-073): 열마다 상자 상한을 넘으면 거래가 많은 상자부터 {@code 상한-1} 개만 두고 나머지는 "기타" 하나로. 선은 접은 뒤 상자끼리 거래
 * 집합을 합친다(같은 거래는 한 번만 센다). 같은 열 안의 선은 그림에서 뺀다(표에는 남는다).
 */
final class MriFlowFold {

  private static final List<String> PARTS = List.of("화면", "컨트롤러", "서비스", "DAO", "SQL", "배치", "기타");
  private static final List<String> TONE = List.of("base", "ext", "base", "db");

  private final Map<Key, Cell> cells;
  private final Map<Key, Key> to = new HashMap<>();
  private final Map<Integer, int[]> foldCount = new HashMap<>();
  private final List<ColBox> boxes = new ArrayList<>();
  private final List<ColLink> links = new ArrayList<>();
  private int omitted;

  /** 열 사이 틈 하나에 그리는 선 상한(거래 많은 순). */
  static final int MAX_GAP_LINKS = 12;

  /** 열 사이 틈 하나에서 숫자를 적는 선 상한. */
  static final int MAX_GAP_LABELS = 6;

  /** 부품 표시 이름(말투 D-110: DAO·컨트롤러). */
  private final Map<String, String> partNames;

  MriFlowFold(
      Map<Key, Cell> cells,
      Map<List<Key>, Set<String>> hops,
      Set<List<Key>> strong,
      Map<String, String> partNames) {
    this.cells = cells;
    this.partNames = partNames;
    for (int col = 0; col < MriFlowMap.COLUMN_COUNT; col++) {
      fold(col);
    }
    links(hops, strong);
  }

  private void fold(int col) {
    List<Key> keys = new ArrayList<>(cells.keySet().stream().filter(k -> k.col() == col).toList());
    keys.sort(
        Comparator.comparingInt((Key k) -> -cells.get(k).transactions.size())
            .thenComparing(Key::name));
    int limit = col == 3 ? MriFlowMap.MAX_TABLES : MriFlowMap.MAX_PER_COL;
    int keep = keys.size() > limit ? limit - 1 : keys.size();
    for (Key k : keys.subList(0, keep)) {
      to.put(k, k);
      boxes.add(box(k, cells.get(k)));
    }
    if (keep == keys.size()) {
      return;
    }
    List<Key> rest = keys.subList(keep, keys.size());
    Key other = new Key(col, (col == 3 ? "기타 테이블 " : "기타 ") + rest.size() + "개");
    Cell sum = new Cell();
    for (Key k : rest) {
      to.put(k, other);
      sum.transactions.addAll(cells.get(k).transactions);
    }
    foldCount.put(col, new int[] {keys.size(), rest.size()});
    boxes.add(new ColBox(col, id(other), other.name(), "거래 " + sum.transactions.size(), "more"));
  }

  private ColBox box(Key k, Cell c) {
    String sub;
    if (k.col() == 3) {
      sub =
          (c.crud.isEmpty() ? "" : String.join("", c.crud) + " · ") + "거래 " + c.transactions.size();
    } else if (k.col() == 1) {
      sub =
          k.name().equals(MriFlowMap.DIRECT)
              ? "연계 단계 없음 · 거래 " + c.transactions.size()
              : "코드 "
                  + c.parts.getOrDefault("코드", Set.of()).size()
                  + "개 · 거래 "
                  + c.transactions.size();
    } else {
      List<String> ps = new ArrayList<>();
      for (String p : PARTS) {
        if (c.parts.containsKey(p)) {
          ps.add(partNames.getOrDefault(p, p) + " " + c.parts.get(p).size());
        }
      }
      sub = String.join(" · ", ps);
    }
    return new ColBox(k.col(), id(k), k.name(), sub, TONE.get(k.col()));
  }

  private void links(Map<List<Key>, Set<String>> hops, Set<List<Key>> strong) {
    Map<List<Key>, Set<String>> agg = new LinkedHashMap<>();
    Map<List<Key>, Boolean> high = new HashMap<>();
    hops.forEach(
        (h, txs) -> {
          Key a = to.get(h.get(0));
          Key b = to.get(h.get(1));
          if (a.col() != b.col()) {
            List<Key> g = List.of(a, b);
            agg.computeIfAbsent(g, x -> new TreeSet<>()).addAll(txs);
            high.merge(g, strong.contains(h), Boolean::logicalOr);
          }
        });
    int max = agg.values().stream().mapToInt(Set::size).max().orElse(1);
    List<Map.Entry<List<Key>, Set<String>>> es = new ArrayList<>(agg.entrySet());
    es.sort(
        Comparator.comparingInt((Map.Entry<List<Key>, Set<String>> e) -> -e.getValue().size())
            .thenComparing(e -> id(e.getKey().get(0)) + "\t" + id(e.getKey().get(1))));
    Map<Integer, Integer> perGap = new HashMap<>();
    for (Map.Entry<List<Key>, Set<String>> e : es) {
      List<Key> g = e.getKey();
      int n = perGap.merge(g.get(0).col(), 1, Integer::sum);
      if (n > MAX_GAP_LINKS) {
        omitted++;
        continue;
      }
      int txs = e.getValue().size();
      links.add(
          new ColLink(
              id(g.get(0)),
              id(g.get(1)),
              n <= MAX_GAP_LABELS ? txs + "건" : "",
              MriModuleMap.weight(txs, max),
              !high.get(g)));
    }
  }

  private static String id(Key k) {
    return k.col() + ":" + k.name();
  }

  List<ColBox> boxes() {
    return boxes;
  }

  List<ColLink> links() {
    return links;
  }

  /** 접었으면 그 규칙 문장(앞에 공백). */
  String note(List<String> columns) {
    StringBuilder sb = new StringBuilder();
    foldCount.entrySet().stream()
        .sorted(Map.Entry.comparingByKey())
        .forEach(
            e ->
                sb.append(' ')
                    .append(columns.get(e.getKey()))
                    .append(" 상자 ")
                    .append(e.getValue()[0])
                    .append("개 가운데 거래가 적은 ")
                    .append(e.getValue()[1])
                    .append("개는 '기타' 하나로 접었다."));
    if (omitted > 0) {
      sb.append(" 열 사이마다 거래가 많은 선 ")
          .append(MAX_GAP_LINKS)
          .append("개만 그리고 ")
          .append(omitted)
          .append("개는 뺐다(숫자는 많은 ")
          .append(MAX_GAP_LABELS)
          .append("개에만).");
    }
    if (sb.length() > 0) {
      sb.append(" 접기 전 전체 구간은 xlsx 의 '거래 흐름 구간' 표에 있다.");
    }
    return sb.toString();
  }
}
