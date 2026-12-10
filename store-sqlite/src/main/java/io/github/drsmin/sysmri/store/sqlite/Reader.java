package io.github.drsmin.sysmri.store.sqlite;

import io.github.drsmin.sysmri.core.model.CodeEdge;
import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.EdgeKind;
import io.github.drsmin.sysmri.core.model.EdgeOrigin;
import io.github.drsmin.sysmri.core.model.NodeKind;
import io.github.drsmin.sysmri.core.store.SnapshotRef;
import io.github.drsmin.sysmri.core.store.StoreException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 스냅샷 읽기. 노드는 id 순, 엣지는 from·kind·to 순으로 돌려준다. */
final class Reader {

  /** IN 목록 한 번에 묶는 id 수(SQLite 변수 상한 32766 보다 넉넉히 작게). */
  private static final int CHUNK = 500;

  private Reader() {}

  static CodeGraph load(Connection c, SnapshotRef ref) throws SQLException {
    Map<String, Map<String, String>> nodeAttrs = attributes(c, ref);
    List<CodeNode> nodes = new ArrayList<>();
    try (PreparedStatement ps =
        c.prepareStatement(
            "SELECT node_id, kind, language, name, location FROM nodes"
                + " WHERE system_id = ? AND snapshot_id = ? ORDER BY node_id")) {
      Writer.bindRef(ps, ref);
      try (ResultSet rs = ps.executeQuery()) {
        while (rs.next()) {
          nodes.add(node(rs, nodeAttrs.getOrDefault(rs.getString(1), Map.of())));
        }
      }
    }
    return new CodeGraph(nodes, edges(c, ref));
  }

  /** 주어진 id 의 노드들. 없는 id 는 빠진다. 결과 순서는 {@code ids} 순. */
  static List<CodeNode> nodes(Connection c, SnapshotRef ref, List<String> ids) throws SQLException {
    Map<String, CodeNode> byId = new HashMap<>();
    for (int from = 0; from < ids.size(); from += CHUNK) {
      List<String> chunk = ids.subList(from, Math.min(ids.size(), from + CHUNK));
      String in = String.join(", ", Collections.nCopies(chunk.size(), "?"));
      Map<String, Map<String, String>> attrs = new HashMap<>();
      try (PreparedStatement ps =
          c.prepareStatement(
              "SELECT node_id, attr_key, attr_value FROM node_attributes"
                  + " WHERE system_id = ? AND snapshot_id = ? AND node_id IN ("
                  + in
                  + ")")) {
        bind(ps, ref, chunk);
        try (ResultSet rs = ps.executeQuery()) {
          while (rs.next()) {
            attrs
                .computeIfAbsent(rs.getString(1), k -> new HashMap<>())
                .put(rs.getString(2), rs.getString(3));
          }
        }
      }
      try (PreparedStatement ps =
          c.prepareStatement(
              "SELECT node_id, kind, language, name, location FROM nodes"
                  + " WHERE system_id = ? AND snapshot_id = ? AND node_id IN ("
                  + in
                  + ")")) {
        bind(ps, ref, chunk);
        try (ResultSet rs = ps.executeQuery()) {
          while (rs.next()) {
            byId.put(rs.getString(1), node(rs, attrs.getOrDefault(rs.getString(1), Map.of())));
          }
        }
      }
    }
    return ids.stream().filter(byId::containsKey).map(byId::get).toList();
  }

  private static void bind(PreparedStatement ps, SnapshotRef ref, List<String> ids)
      throws SQLException {
    Writer.bindRef(ps, ref);
    for (int i = 0; i < ids.size(); i++) {
      ps.setString(3 + i, ids.get(i));
    }
  }

  private static CodeNode node(ResultSet rs, Map<String, String> attributes) throws SQLException {
    return new CodeNode(
        rs.getString(1),
        enumOf(NodeKind.class, rs.getString(2)),
        rs.getString(3),
        rs.getString(4),
        rs.getString(5),
        attributes);
  }

  private static Map<String, Map<String, String>> attributes(Connection c, SnapshotRef ref)
      throws SQLException {
    Map<String, Map<String, String>> out = new HashMap<>();
    try (PreparedStatement ps =
        c.prepareStatement(
            "SELECT node_id, attr_key, attr_value FROM node_attributes"
                + " WHERE system_id = ? AND snapshot_id = ?")) {
      Writer.bindRef(ps, ref);
      try (ResultSet rs = ps.executeQuery()) {
        while (rs.next()) {
          out.computeIfAbsent(rs.getString(1), k -> new HashMap<>())
              .put(rs.getString(2), rs.getString(3));
        }
      }
    }
    return out;
  }

  private static List<CodeEdge> edges(Connection c, SnapshotRef ref) throws SQLException {
    Map<CodeEdge.Key, Map<String, String>> attrs = new HashMap<>();
    try (PreparedStatement ps =
        c.prepareStatement(
            "SELECT from_id, kind, to_id, attr_key, attr_value FROM edge_attributes"
                + " WHERE system_id = ? AND snapshot_id = ?")) {
      Writer.bindRef(ps, ref);
      try (ResultSet rs = ps.executeQuery()) {
        while (rs.next()) {
          CodeEdge.Key key =
              new CodeEdge.Key(
                  rs.getString(1), enumOf(EdgeKind.class, rs.getString(2)), rs.getString(3));
          attrs.computeIfAbsent(key, k -> new HashMap<>()).put(rs.getString(4), rs.getString(5));
        }
      }
    }
    Map<CodeEdge.Key, CodeEdge> edges = new LinkedHashMap<>();
    try (PreparedStatement ps =
        c.prepareStatement(
            "SELECT from_id, kind, to_id, origin FROM edges"
                + " WHERE system_id = ? AND snapshot_id = ? ORDER BY from_id, kind, to_id")) {
      Writer.bindRef(ps, ref);
      try (ResultSet rs = ps.executeQuery()) {
        while (rs.next()) {
          EdgeKind kind = enumOf(EdgeKind.class, rs.getString(2));
          CodeEdge.Key key = new CodeEdge.Key(rs.getString(1), kind, rs.getString(3));
          EdgeOrigin origin = enumOf(EdgeOrigin.class, rs.getString(4));
          edges.put(
              key,
              new CodeEdge(key.from(), key.to(), kind, origin, attrs.getOrDefault(key, Map.of())));
        }
      }
    }
    return List.copyOf(edges.values());
  }

  private static <E extends Enum<E>> E enumOf(Class<E> type, String value) {
    try {
      return Enum.valueOf(type, value);
    } catch (IllegalArgumentException e) {
      throw new StoreException(
          "스냅샷에 이 SYS-MRI 가 모르는 " + type.getSimpleName() + " '" + value + "' 가 있다. 새 버전으로 연다.", e);
    }
  }
}
