package io.github.drsmin.sysmri.agent;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.Driver;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * 거래 뒤 테이블 상태(FR-55, D-028). 실행기와 같은 클래스로더의 H2 드라이버로 같은 메모리 DB 를 읽는다 — 거래 전·후 행을 떠서 차이만 돌려준다: 테이블마다
 * {@code removed}(사라지거나 바뀌기 전 행)·{@code added}(새로 생기거나 바뀐 뒤 행). 행은 컬럼 → 값(null 컬럼은 뺀다), 목록은 정렬. 거래
 * 중에 찍힌 시각(SYSDATE 등)은 값 대신 {@link #NOW} 로, 문자열 컬럼 속 시각은 {@link TimeText} 표지로 본다(D-033) — 원본과 새 코드가
 * 다른 순간에 돌기 때문이다. 시드에 든 시각은 그대로 비교한다. 시퀀스 값은 상태로 보지 않는다(응답·행에 실린 채번 결과로 비교된다).
 *
 * <p>특성 테스트가 다른 패키지(모은 프로젝트의 공통 테스트 지원 패키지, D-064)에서 쓰는 것은 public 이다. AS-IS(Java 8) 프로젝트 회귀 테스트에도
 * 그대로 실린다(D-098) — Java 8 문법만 쓴다.
 */
public final class DbState {

  static final String NOW = "<실행 시각>";
  public static final Duration SLACK = Duration.ofSeconds(2);

  private final ClassLoader loader;
  private final String url;
  private final List<String> tables;

  public DbState(ClassLoader loader, String url, List<String> tables) {
    this.loader = loader;
    this.url = url;
    this.tables = java.util.Collections.unmodifiableList(new ArrayList<String>(tables));
  }

  /** 테이블 → 행(원값). */
  public Map<String, List<Map<String, Object>>> rows() {
    Map<String, List<Map<String, Object>>> out = new LinkedHashMap<>();
    try (Connection con = connect();
        Statement st = con.createStatement()) {
      for (String t : tables) {
        List<Map<String, Object>> rows = new ArrayList<>();
        try (ResultSet rs = st.executeQuery("SELECT * FROM " + t)) {
          ResultSetMetaData md = rs.getMetaData();
          while (rs.next()) {
            Map<String, Object> row = new TreeMap<>();
            for (int i = 1; i <= md.getColumnCount(); i++) {
              Object v = rs.getObject(i);
              if (v != null) {
                row.put(md.getColumnLabel(i).toUpperCase(java.util.Locale.ROOT), v);
              }
            }
            rows.add(row);
          }
        }
        out.put(t, rows);
      }
    } catch (SQLException e) {
      throw new IllegalStateException("검증 DB 상태를 읽지 못했다(" + url + "): " + e.getMessage(), e);
    }
    return out;
  }

  /** 전후 차이(바뀐 테이블만). {@code from} 이후에 찍힌 시각은 {@link #NOW}. */
  public Map<String, Object> changes(
      Map<String, List<Map<String, Object>>> before,
      Map<String, List<Map<String, Object>>> after,
      Instant from) {
    Instant to = Instant.now().plus(SLACK);
    Instant since = from.minus(SLACK);
    Map<String, Object> out = new TreeMap<>();
    for (String t : tables) {
      List<Object> b = canonical(before.get(t), since, to);
      List<Object> a = canonical(after.get(t), since, to);
      List<Object> removed = minus(b, a);
      List<Object> added = minus(a, b);
      if (!removed.isEmpty() || !added.isEmpty()) {
        Map<String, Object> d = new TreeMap<>();
        if (!removed.isEmpty()) {
          d.put("removed", removed);
        }
        if (!added.isEmpty()) {
          d.put("added", added);
        }
        out.put(t, d);
      }
    }
    return out;
  }

  private static List<Object> canonical(List<Map<String, Object>> rows, Instant since, Instant to) {
    List<Object> out = new ArrayList<>();
    for (Map<String, Object> r : rows) {
      Map<String, Object> row = new TreeMap<>();
      r.forEach((k, v) -> row.put(k, value(v, since, to)));
      out.add(row);
    }
    out.sort(Comparator.comparing(AgentJson::write));
    return out;
  }

  private static Object value(Object v, Instant since, Instant to) {
    Instant at = Canonical.instant(v);
    if (at != null) {
      return !at.isBefore(since) && !at.isAfter(to) ? NOW : v.toString();
    }
    if (v instanceof byte[]) {
      StringBuilder hex = new StringBuilder();
      for (byte b : (byte[]) v) {
        hex.append(Character.forDigit((b >> 4) & 0xF, 16)).append(Character.forDigit(b & 0xF, 16));
      }
      return hex.toString();
    }
    Object c = Canonical.of(v);
    if (c instanceof String) {
      // TO_CHAR(SYSDATE, 'YYYYMMDD') 처럼 문자열 컬럼에 찍힌 실행 시각도 형식을 남겨 가린다(D-033) — 자정을 넘겨 돌아도 같게 본다
      return TimeText.mask((String) c, since, to);
    }
    return c instanceof BigDecimal || c instanceof String || c instanceof Boolean
        ? c
        : String.valueOf(c);
  }

  /** 다중 집합 차: a 에서 b 의 원소를 하나씩 지운 나머지. */
  private static List<Object> minus(List<Object> a, List<Object> b) {
    List<Object> rest = new ArrayList<>(a);
    for (Object x : b) {
      rest.remove(x);
    }
    return rest;
  }

  private Connection connect() throws SQLException {
    try {
      Driver d =
          (Driver)
              Class.forName("org.h2.Driver", true, loader).getDeclaredConstructor().newInstance();
      java.util.Properties p = new java.util.Properties();
      p.setProperty("user", "sa");
      p.setProperty("password", "");
      Connection c = d.connect(url, p);
      if (c == null) {
        throw new SQLException("H2 드라이버가 주소를 받지 않았다: " + url);
      }
      return c;
    } catch (ReflectiveOperationException e) {
      throw new SQLException("실행 클래스패스에 H2 드라이버가 없다", e);
    }
  }
}
