package io.github.drsmin.sysmri.store.sqlite;

import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.store.GraphStore;
import io.github.drsmin.sysmri.core.store.Limited;
import io.github.drsmin.sysmri.core.store.NodeQuery;
import io.github.drsmin.sysmri.core.store.SearchHit;
import io.github.drsmin.sysmri.core.store.SnapshotInfo;
import io.github.drsmin.sysmri.core.store.SnapshotRef;
import io.github.drsmin.sysmri.core.store.StoreException;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.sqlite.SQLiteConfig;

/**
 * SQLite 파일 하나에 스냅샷을 담는 {@link GraphStore}(D-010). 연결 하나를 잠금으로 나눠 쓴다 — 분석은 한 번에 쓰고 질의는 메모리 그래프가 하므로
 * 이 정도로 충분하다. 서버 모드의 동시 다중 사용자는 store-jdbc 가 맡는다(D-011).
 */
final class SqliteGraphStore implements GraphStore {

  private final Path file;
  private final Connection connection;

  private SqliteGraphStore(Path file, Connection connection) {
    this.file = file;
    this.connection = connection;
  }

  static SqliteGraphStore open(Path file) {
    try {
      Path parent = file.toAbsolutePath().getParent();
      if (parent != null) {
        Files.createDirectories(parent);
      }
      SQLiteConfig config = new SQLiteConfig();
      config.setBusyTimeout(5_000);
      Connection connection = config.createConnection("jdbc:sqlite:" + file);
      try {
        Schema.migrate(connection);
      } catch (SQLException | RuntimeException e) {
        connection.close();
        throw e;
      }
      return new SqliteGraphStore(file, connection);
    } catch (IOException | SQLException e) {
      throw new StoreException("SQLite 스냅샷 파일을 열지 못했다: " + file + " (" + e.getMessage() + ")", e);
    }
  }

  @Override
  public synchronized SnapshotInfo save(SnapshotRef ref, CodeGraph graph) {
    SnapshotInfo info =
        new SnapshotInfo(ref, Instant.now(), graph.nodes().size(), graph.edges().size());
    return inTransaction(
        "저장",
        () -> {
          Writer.deleteSnapshot(connection, ref);
          Writer.write(connection, info, graph);
          return info;
        });
  }

  @Override
  public synchronized Optional<CodeGraph> load(SnapshotRef ref) {
    return guard(
        "읽기", () -> exists(ref) ? Optional.of(Reader.load(connection, ref)) : Optional.empty());
  }

  @Override
  public synchronized List<SnapshotInfo> snapshots(String systemId) {
    String sql =
        "SELECT system_id, snapshot_id, saved_at, node_count, edge_count FROM snapshots"
            + (systemId == null ? "" : " WHERE system_id = ?")
            + " ORDER BY system_id, snapshot_id";
    return guard(
        "목록",
        () -> {
          try (PreparedStatement ps = connection.prepareStatement(sql)) {
            if (systemId != null) {
              ps.setString(1, systemId);
            }
            List<SnapshotInfo> out = new ArrayList<>();
            try (ResultSet rs = ps.executeQuery()) {
              while (rs.next()) {
                out.add(
                    new SnapshotInfo(
                        new SnapshotRef(rs.getString(1), rs.getString(2)),
                        Instant.parse(rs.getString(3)),
                        rs.getInt(4),
                        rs.getInt(5)));
              }
            }
            return out;
          }
        });
  }

  @Override
  public synchronized boolean delete(SnapshotRef ref) {
    return inTransaction("삭제", () -> Writer.deleteSnapshot(connection, ref));
  }

  @Override
  public synchronized Limited<SearchHit> search(SnapshotRef ref, String text, int limit) {
    return guard("전문검색", () -> Search.text(connection, ref, text, limit));
  }

  @Override
  public synchronized Limited<CodeNode> findNodes(SnapshotRef ref, NodeQuery query) {
    return guard("조건 검색", () -> Search.nodes(connection, ref, query));
  }

  @Override
  public synchronized void close() {
    try {
      connection.close();
    } catch (SQLException e) {
      throw new StoreException("SQLite 연결을 닫지 못했다: " + file, e);
    }
  }

  private boolean exists(SnapshotRef ref) throws SQLException {
    try (PreparedStatement ps =
        connection.prepareStatement(
            "SELECT 1 FROM snapshots WHERE system_id = ? AND snapshot_id = ?")) {
      ps.setString(1, ref.systemId());
      ps.setString(2, ref.snapshotId());
      try (ResultSet rs = ps.executeQuery()) {
        return rs.next();
      }
    }
  }

  @FunctionalInterface
  private interface Work<T> {
    T run() throws SQLException;
  }

  private <T> T guard(String what, Work<T> work) {
    try {
      return work.run();
    } catch (SQLException e) {
      throw new StoreException("SQLite " + what + " 실패(" + file + "): " + e.getMessage(), e);
    }
  }

  private <T> T inTransaction(String what, Work<T> work) {
    return guard(
        what,
        () -> {
          connection.setAutoCommit(false);
          try {
            T result = work.run();
            connection.commit();
            return result;
          } catch (SQLException | RuntimeException e) {
            connection.rollback();
            throw e;
          } finally {
            connection.setAutoCommit(true);
          }
        });
  }
}
