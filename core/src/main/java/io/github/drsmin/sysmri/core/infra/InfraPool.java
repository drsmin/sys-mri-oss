package io.github.drsmin.sysmri.core.infra;

import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 커넥션 풀 속성 하나를 사실 속성으로 옮기고(D-122), 구현마다 기본값을 안다. 속성 이름·단위는 현대화 에이전트의 풀 옮기기(D-065 dbcp·D-071
 * JEUS·WebLogic)와 같은 지식이다: dbcp {@code maxWait} ms, JEUS {@code wait-time} ms, WebLogic {@code
 * *-seconds} 초.
 */
public final class InfraPool {

  /** c3p0 등 다른 이름 → 같은 사실 속성. */
  static final Map<String, String> EXTRA_KEYS =
      Map.of(
          "maxpoolsize", InfraFact.MAX,
          "minpoolsize", InfraFact.MIN_IDLE,
          "checkouttimeout", InfraFact.WAIT_MS,
          "preferredtestquery", InfraFact.VALIDATION,
          "testconnectiononcheckout", InfraFact.VALIDATION,
          "idleconnectiontestperiod", InfraFact.VALIDATION,
          "maxconnectionage", InfraFact.LIFETIME_MS,
          "maxidletime", InfraFact.IDLE_MS);

  /** 대기 시간을 적지 않으면 끝없이 기다리는 구현(commons-dbcp·dbcp2 maxWait -1, c3p0 checkoutTimeout 0). */
  public static final Set<String> WAIT_FOREVER_DEFAULT =
      Set.of("dbcp", "dbcp2", "tomcat-dbcp", "c3p0");

  /** 검증 설정이 없으면 끊긴 연결을 그대로 내주는 구현(Hikari·dbcp2 는 JDBC4 isValid 로 기본 검증). */
  public static final Set<String> NO_DEFAULT_VALIDATION =
      Set.of("dbcp", "tomcat", "tomcat-dbcp", "c3p0", "jeus", "weblogic");

  /** 초 단위 속성(정규화 끝 이름). */
  private static final Set<String> SECONDS = Set.of("maxconnectionage", "maxidletime");

  private InfraPool() {}

  /** 속성 끝 이름(정규화)에 맞는 사실 속성(모르면 null). */
  public static String attr(String leaf) {
    String a = InfraSpring.POOL_KEYS.get(leaf);
    return a != null ? a : EXTRA_KEYS.get(leaf);
  }

  /**
   * 값 하나를 넣는다.
   *
   * @param attr 사실 속성({@link #attr})
   * @param leaf 원문 속성 끝 이름(정규화)
   */
  public static void put(InfraFact.Builder b, String attr, String leaf, String value, int line) {
    String v = value == null ? "" : value.trim();
    if (v.isEmpty()) {
      return;
    }
    b.add(InfraFact.EVIDENCE, leaf + "=" + v);
    if (attr.equals(InfraFact.VALIDATION)) {
      validation(b, leaf, v, line);
      return;
    }
    if (attr.equals(InfraFact.MAX) || attr.equals(InfraFact.MIN_IDLE)) {
      b.put(attr, v, line);
      return;
    }
    Long ms = InfraUnits.millis(v, SECONDS.contains(leaf) ? "s" : "ms");
    b.put(attr, ms == null ? v : String.valueOf(ms), line);
  }

  private static void validation(InfraFact.Builder b, String leaf, String v, int line) {
    String low = v.toLowerCase(Locale.ROOT);
    if (low.equals("false") || low.equals("0")) {
      return;
    }
    String kind =
        switch (leaf) {
          case "testonborrow", "testconnectiononcheckout" -> "borrow";
          case "testwhileidle", "idleconnectiontestperiod" -> "idle";
          default -> "query";
        };
    b.put(InfraFact.VALIDATION, kind, line);
  }

  /** 사람이 읽는 구현 이름. */
  public static String label(String provider) {
    return switch (provider == null ? "" : provider) {
      case "hikari" -> "HikariCP";
      case "dbcp" -> "commons-dbcp";
      case "dbcp2" -> "commons-dbcp2";
      case "tomcat" -> "Tomcat JDBC Pool";
      case "tomcat-dbcp" -> "Tomcat DBCP";
      case "c3p0" -> "c3p0";
      case "jeus" -> "JEUS";
      case "weblogic" -> "WebLogic";
      default -> provider == null ? "" : provider;
    };
  }
}
