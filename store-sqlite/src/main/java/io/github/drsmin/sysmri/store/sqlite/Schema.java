package io.github.drsmin.sysmri.store.sqlite;

import io.github.drsmin.sysmri.core.store.StoreException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;

/**
 * 스키마 버전 관리. 버전은 SQLite {@code PRAGMA user_version} 에 두고, {@code schema/V<n>__*.sql} 을 차례로 올린다. 파일
 * 이름은 Flyway 규칙과 같게 둬서 서버 DB 어댑터(store-jdbc)가 같은 스크립트를 Flyway 로 돌릴 수 있다(D-015).
 */
final class Schema {

  /** 이 빌드가 아는 최신 버전. 스크립트를 더하면 같이 올린다. */
  static final int CURRENT = 1;

  private static final List<String> SCRIPTS = List.of("V1__init.sql");

  private Schema() {}

  static void migrate(Connection connection) throws SQLException {
    int version = version(connection);
    if (version > CURRENT) {
      throw new StoreException(
          "스냅샷 DB 스키마 v" + version + " 는 이 SYS-MRI(v" + CURRENT + " 까지 앎)보다 새롭다. 새 버전으로 연다.");
    }
    for (int v = version + 1; v <= CURRENT; v++) {
      boolean auto = connection.getAutoCommit();
      connection.setAutoCommit(false);
      try (Statement st = connection.createStatement()) {
        for (String sql : statements(SCRIPTS.get(v - 1))) {
          st.execute(sql);
        }
        st.execute("PRAGMA user_version = " + v);
        connection.commit();
      } catch (SQLException | RuntimeException e) {
        connection.rollback();
        throw e;
      } finally {
        connection.setAutoCommit(auto);
      }
    }
  }

  static int version(Connection connection) throws SQLException {
    try (Statement st = connection.createStatement();
        ResultSet rs = st.executeQuery("PRAGMA user_version")) {
      return rs.next() ? rs.getInt(1) : 0;
    }
  }

  /** 스크립트를 문장으로 나눈다. 주석 줄은 버리고 {@code ;} 로 끊는다(스크립트 안에 문자열 속 ; 를 쓰지 않는다). */
  private static List<String> statements(String script) {
    String text = read("schema/" + script);
    StringBuilder body = new StringBuilder();
    for (String line : text.split("\n")) {
      if (!line.strip().startsWith("--")) {
        body.append(line).append('\n');
      }
    }
    return List.of(body.toString().split(";")).stream()
        .map(String::strip)
        .filter(s -> !s.isEmpty())
        .toList();
  }

  private static String read(String resource) {
    try (InputStream in = Schema.class.getResourceAsStream(resource)) {
      if (in == null) {
        throw new StoreException("스키마 스크립트가 jar 에 없다: " + resource);
      }
      return new String(in.readAllBytes(), StandardCharsets.UTF_8);
    } catch (IOException e) {
      throw new StoreException("스키마 스크립트를 읽지 못했다: " + resource, e);
    }
  }
}
