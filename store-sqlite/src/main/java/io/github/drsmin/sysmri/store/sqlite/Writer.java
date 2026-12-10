package io.github.drsmin.sysmri.store.sqlite;

import io.github.drsmin.sysmri.core.model.CodeEdge;
import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.store.SearchFields;
import io.github.drsmin.sysmri.core.store.SnapshotInfo;
import io.github.drsmin.sysmri.core.store.SnapshotRef;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;

/** 스냅샷 쓰기·지우기. 호출자가 트랜잭션을 연다. */
final class Writer {

  private static final int BATCH = 1_000;

  private static final List<String> TABLES =
      List.of("search_text", "edge_attributes", "edges", "node_attributes", "nodes", "snapshots");

  private Writer() {}

  /** 스냅샷의 모든 행을 지운다. 지운 스냅샷이 있었으면 참. */
  static boolean deleteSnapshot(Connection c, SnapshotRef ref) throws SQLException {
    int removed = 0;
    for (String table : TABLES) {
      try (PreparedStatement ps =
          c.prepareStatement("DELETE FROM " + table + " WHERE system_id = ? AND snapshot_id = ?")) {
        bindRef(ps, ref);
        removed = ps.executeUpdate();
      }
    }
    return removed > 0; // 마지막 표가 snapshots
  }

  static void write(Connection c, SnapshotInfo info, CodeGraph graph) throws SQLException {
    SnapshotRef ref = info.ref();
    try (PreparedStatement ps =
        c.prepareStatement(
            "INSERT INTO snapshots (system_id, snapshot_id, saved_at, node_count, edge_count)"
                + " VALUES (?, ?, ?, ?, ?)")) {
      bindRef(ps, ref);
      ps.setString(3, info.savedAt().toString());
      ps.setInt(4, info.nodeCount());
      ps.setInt(5, info.edgeCount());
      ps.executeUpdate();
    }
    writeNodes(c, ref, graph);
    writeEdges(c, ref, graph);
  }

  private static void writeNodes(Connection c, SnapshotRef ref, CodeGraph graph)
      throws SQLException {
    try (PreparedStatement node =
            c.prepareStatement(
                "INSERT INTO nodes (system_id, snapshot_id, node_id, kind, language, name, location)"
                    + " VALUES (?, ?, ?, ?, ?, ?, ?)");
        PreparedStatement attr =
            c.prepareStatement(
                "INSERT INTO node_attributes (system_id, snapshot_id, node_id, attr_key, attr_value)"
                    + " VALUES (?, ?, ?, ?, ?)");
        PreparedStatement text =
            c.prepareStatement(
                "INSERT INTO search_text (system_id, snapshot_id, node_id, field, body)"
                    + " VALUES (?, ?, ?, ?, ?)")) {
      int n = 0;
      for (CodeNode v : graph.nodes().values()) {
        bindRef(node, ref);
        node.setString(3, v.id());
        node.setString(4, v.kind().name());
        node.setString(5, v.language());
        node.setString(6, v.name());
        node.setString(7, v.location());
        node.addBatch();
        addPairs(attr, ref, v.id(), v.attributes());
        addPairs(text, ref, v.id(), SearchFields.of(v));
        if (++n % BATCH == 0) {
          flush(node, attr, text);
        }
      }
      flush(node, attr, text);
    }
  }

  private static void writeEdges(Connection c, SnapshotRef ref, CodeGraph graph)
      throws SQLException {
    try (PreparedStatement edge =
            c.prepareStatement(
                "INSERT INTO edges (system_id, snapshot_id, from_id, kind, to_id, origin)"
                    + " VALUES (?, ?, ?, ?, ?, ?)");
        PreparedStatement attr =
            c.prepareStatement(
                "INSERT INTO edge_attributes"
                    + " (system_id, snapshot_id, from_id, kind, to_id, attr_key, attr_value)"
                    + " VALUES (?, ?, ?, ?, ?, ?, ?)")) {
      int n = 0;
      for (CodeEdge e : graph.edges()) {
        bindEdge(edge, ref, e);
        edge.setString(6, e.origin().name());
        edge.addBatch();
        for (Map.Entry<String, String> a : e.attributes().entrySet()) {
          bindEdge(attr, ref, e);
          attr.setString(6, a.getKey());
          attr.setString(7, a.getValue());
          attr.addBatch();
        }
        if (++n % BATCH == 0) {
          flush(edge, attr);
        }
      }
      flush(edge, attr);
    }
  }

  private static void addPairs(
      PreparedStatement ps, SnapshotRef ref, String nodeId, Map<String, String> pairs)
      throws SQLException {
    for (Map.Entry<String, String> p : pairs.entrySet()) {
      bindRef(ps, ref);
      ps.setString(3, nodeId);
      ps.setString(4, p.getKey());
      ps.setString(5, p.getValue());
      ps.addBatch();
    }
  }

  private static void bindEdge(PreparedStatement ps, SnapshotRef ref, CodeEdge e)
      throws SQLException {
    bindRef(ps, ref);
    ps.setString(3, e.from());
    ps.setString(4, e.kind().name());
    ps.setString(5, e.to());
  }

  static void bindRef(PreparedStatement ps, SnapshotRef ref) throws SQLException {
    ps.setString(1, ref.systemId());
    ps.setString(2, ref.snapshotId());
  }

  private static void flush(PreparedStatement... statements) throws SQLException {
    for (PreparedStatement ps : statements) {
      ps.executeBatch();
    }
  }
}
