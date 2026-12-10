package io.github.drsmin.sysmri.store.sqlite;

import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.NodeKind;
import io.github.drsmin.sysmri.core.store.Limited;
import io.github.drsmin.sysmri.core.store.NodeQuery;
import io.github.drsmin.sysmri.core.store.SearchHit;
import io.github.drsmin.sysmri.core.store.SnapshotRef;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * 전문검색(FR-28)과 조건 검색(FR-29). 사용자 입력은 언제나 바인딩 변수로만 넘긴다.
 *
 * <p>전문검색 낱말 규칙({@code SearchFields}): 세 글자 이상은 FTS5 trigram {@code MATCH} 에 따옴표 구로 넣어 색인을 타고, 세 글자
 * 미만은 trigram 이 못 잡아 {@code LIKE} 로 거른다. 둘 다 부분 문자열·대소문자 무시라 결과 규칙은 같다.
 */
final class Search {

  private static final int TRIGRAM = 3;

  private Search() {}

  static Limited<SearchHit> text(Connection c, SnapshotRef ref, String text, int limit)
      throws SQLException {
    List<String> terms =
        List.of(text.strip().split("\\s+")).stream().filter(t -> !t.isEmpty()).toList();
    if (terms.isEmpty()) {
      return new Limited<>(List.of(), false);
    }
    List<String> phrases = new ArrayList<>();
    List<String> params = new ArrayList<>(List.of(ref.systemId(), ref.snapshotId()));
    StringBuilder sql =
        new StringBuilder(
            "SELECT node_id, field FROM search_text WHERE system_id = ? AND snapshot_id = ?");
    for (String term : terms) {
      if (term.codePointCount(0, term.length()) >= TRIGRAM) {
        phrases.add("\"" + term.replace("\"", "\"\"") + "\"");
      } else {
        sql.append(" AND body LIKE ? ESCAPE '\\'");
        params.add("%" + term.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%");
      }
    }
    if (!phrases.isEmpty()) {
      sql.append(" AND search_text MATCH ?");
      params.add(String.join(" AND ", phrases));
    }
    sql.append(" ORDER BY node_id, field LIMIT ?");
    List<String[]> rows = new ArrayList<>();
    try (PreparedStatement ps = c.prepareStatement(sql.toString())) {
      bindAll(ps, params);
      ps.setInt(params.size() + 1, limit + 1);
      try (ResultSet rs = ps.executeQuery()) {
        while (rs.next()) {
          rows.add(new String[] {rs.getString(1), rs.getString(2)});
        }
      }
    }
    List<String> ids = rows.stream().map(r -> r[0]).distinct().toList();
    Map<String, CodeNode> nodes = index(Reader.nodes(c, ref, ids));
    List<SearchHit> hits = rows.stream().map(r -> new SearchHit(nodes.get(r[0]), r[1])).toList();
    return Limited.of(hits, limit);
  }

  static Limited<CodeNode> nodes(Connection c, SnapshotRef ref, NodeQuery q) throws SQLException {
    List<String> params = new ArrayList<>(List.of(ref.systemId(), ref.snapshotId()));
    StringBuilder sql =
        new StringBuilder("SELECT node_id FROM nodes n WHERE system_id = ? AND snapshot_id = ?");
    in(sql, params, "kind", q.kinds().stream().map(NodeKind::name).toList());
    in(sql, params, "language", List.copyOf(q.languages()));
    if (q.locationPrefix() != null) {
      String prefix = q.locationPrefix();
      sql.append(" AND substr(location, 1, ")
          .append(prefix.codePointCount(0, prefix.length()))
          .append(") = ?");
      params.add(prefix);
    }
    for (Map.Entry<String, String> a : q.attributes().entrySet()) {
      sql.append(
          " AND EXISTS (SELECT 1 FROM node_attributes a WHERE a.system_id = n.system_id"
              + " AND a.snapshot_id = n.snapshot_id AND a.node_id = n.node_id"
              + " AND a.attr_key = ? AND a.attr_value = ?)");
      params.add(a.getKey());
      params.add(a.getValue());
    }
    sql.append(" ORDER BY node_id LIMIT ?");
    List<String> ids = new ArrayList<>();
    try (PreparedStatement ps = c.prepareStatement(sql.toString())) {
      bindAll(ps, params);
      ps.setInt(params.size() + 1, q.limit() + 1);
      try (ResultSet rs = ps.executeQuery()) {
        while (rs.next()) {
          ids.add(rs.getString(1));
        }
      }
    }
    return Limited.of(Reader.nodes(c, ref, ids), q.limit());
  }

  private static void in(
      StringBuilder sql, List<String> params, String column, List<String> values) {
    if (!values.isEmpty()) {
      List<String> sorted = values.stream().sorted().toList();
      sql.append(" AND ")
          .append(column)
          .append(" IN (")
          .append(String.join(", ", Collections.nCopies(sorted.size(), "?")))
          .append(')');
      params.addAll(sorted);
    }
  }

  private static void bindAll(PreparedStatement ps, List<String> params) throws SQLException {
    for (int i = 0; i < params.size(); i++) {
      ps.setString(i + 1, params.get(i));
    }
  }

  private static Map<String, CodeNode> index(List<CodeNode> nodes) {
    return nodes.stream()
        .collect(java.util.stream.Collectors.toMap(CodeNode::id, Function.identity()));
  }
}
