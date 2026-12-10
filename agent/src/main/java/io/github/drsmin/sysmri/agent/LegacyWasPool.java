package io.github.drsmin.sysmri.agent;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * JEUS·WebLogic 데이터소스 풀 값을 HikariCP 로 옮기는 규칙(D-071). D-065 와 같게 뜻이 같은 것만 옮기고, 나머지는 검토·옮길 값 없음으로
 * 남긴다. 규칙 이름은 경로 끝 이름이다(JEUS 6 {@code connection-pool/check-query} 와 7+ {@code
 * connection-validation/check-query} 가 같은 규칙).
 *
 * <p>JEUS {@code wait-time}·{@code check-query-timeout}·{@code check-query-period}·{@code period} 는
 * 밀리초다(JEUS 9 서버 안내서 "DB Connection Pool and JDBC" 의 Unit: milliseconds). WebLogic {@code
 * *-seconds} 는 이름대로 초다.
 */
final class LegacyWasPool {

  private static final Map<String, LegacyPool.Rule> JEUS = jeus();
  private static final Map<String, LegacyPool.Rule> WEBLOGIC = weblogic();
  private static final String CHECK_TIMEOUT_UNDER_1S =
      "JEUS 는 1000ms 미만을 0(검사 제한 없음)으로 바꿔 썼다(JEUS 9 서버 안내서) — HikariCP 는 제한이 250ms 이상이어야 해"
          + " 운영 값을 정한다";
  private static final Pattern TABLE = Pattern.compile("[A-Za-z_][\\w$#.]*");

  private LegacyWasPool() {}

  static Map<String, LegacyPool.Rule> rules(String type) {
    return type.startsWith(LegacyWas.WEBLOGIC) ? WEBLOGIC : JEUS;
  }

  /** 빈 전체를 본 뒤의 검토 — 없는 설정의 WAS 기본값이 Hikari 와 다를 때. */
  static void after(LegacyDataSources.Bean bean, LegacyPool.Acc a) {
    if (bean.type().startsWith(LegacyWas.JEUS) && !a.has("enable-wait")) {
      a.review.add(
          new LegacyPool.Note(
              "wait-free-connection/enable-wait 없음",
              "JEUS 기본값(false)이면 풀이 다 찼을 때 기다리지 않고 풀 밖 임시 연결을 만든다 — Hikari 는"
                  + " connection-timeout 만큼 기다리고 실패한다. 피크 때 동시 연결 수를 확인해 maximum-pool-size 를 정한다"));
    }
  }

  private static Map<String, LegacyPool.Rule> jeus() {
    Map<String, LegacyPool.Rule> r = new LinkedHashMap<>();
    r.put(
        "max",
        (e, a) ->
            LegacyPool.positive(e, a, "maximum-pool-size", 1, "0·음수는 Hikari 가 받지 않는다(상한이 있어야 한다)"));
    r.put("min", (e, a) -> LegacyPool.positive(e, a, "minimum-idle", 0, "음수는 Hikari 가 받지 않는다"));
    r.put(
        "wait-time",
        (e, a) -> {
          if (!"true".equalsIgnoreCase(trim(a.leafValue("enable-wait")))) {
            a.review(e, "enable-wait 가 true 가 아니라 JEUS 는 이 대기 시간을 쓰지 않았다(풀이 차면 임시 연결)");
            return null;
          }
          return LegacyPool.positive(
              e, a, "connection-timeout", 250, "0·음수는 무한 대기, 250ms 미만은 Hikari 하한 밖이다");
        });
    r.put(
        "enable-wait",
        (e, a) -> {
          if ("true".equalsIgnoreCase(trim(e.getValue().value()))) {
            a.same(e, "HikariCP 도 풀이 다 차면 connection-timeout 만큼 기다린다");
          } else {
            a.review(
                e,
                "JEUS 는 풀이 다 차면 기다리지 않고 풀 밖 임시 연결을 만든다 — Hikari 는 기다리고 실패한다."
                    + " 피크 동시 연결 수로 maximum-pool-size 를 정한다");
          }
          return null;
        });
    LegacyPool.review(r, "step", "HikariCP 는 연결을 하나씩 늘린다 — 늘림 단위를 정하지 않는다");
    LegacyPool.review(
        r, "period", "JEUS 풀 크기 조정 주기(min 위 유휴 연결을 줄인다) — Hikari 는 연결마다 idle-timeout 으로 줄인다");
    r.put(
        "max-use-count",
        (e, a) -> {
          if (LegacyPool.number(e.getValue().value()) == 0) {
            a.same(e, "0 은 사용 횟수 제한 없음 — HikariCP 도 횟수로 연결을 바꾸지 않는다");
          } else {
            a.review(e, "HikariCP 는 사용 횟수로 연결을 바꾸지 않는다 — max-lifetime(시간)으로 정한다");
          }
          return null;
        });
    r.put("check-query", (e, a) -> LegacyPool.text(e, a, "connection-test-query"));
    r.put(
        "check-query-timeout",
        (e, a) -> LegacyPool.positive(e, a, "validation-timeout", 1000, CHECK_TIMEOUT_UNDER_1S));
    same(r, "check-query-period", "HikariCP 는 쉬는 연결을 keepalive·max-lifetime 으로 관리한다");
    same(r, "non-validation-interval", "HikariCP 는 방금 쓴 연결(500ms 안)은 빌려 줄 때 검사하지 않는다");
    LegacyPool.review(
        r, "destroy-policy-on-check-query", "HikariCP 는 검사에 실패한 연결 하나만 버린다 — 풀 전체를 비우지 않는다");
    LegacyPool.review(r, "dba-timeout", "HikariCP 에 같은 설정이 없다 — 오래 걸린 문장은 DB·MyBatis 제한 시간으로 끊는다");
    LegacyPool.review(
        r, "stmt-caching-size", "문장 캐시는 HikariCP 에 없다 — 드라이버 설정(Oracle implicit cache 등)으로 옮긴다");
    LegacyPool.review(
        r, "stmt-fetch-size", "fetch 크기는 HikariCP 에 없다 — 드라이버 속성·MyBatis defaultFetchSize 로 옮긴다");
    LegacyPool.review(
        r,
        "stmt-query-timeout",
        "문장 제한 시간은 HikariCP 에 없다 — MyBatis defaultStatementTimeout 등으로 옮긴다");
    LegacyPool.review(
        r, "login-timeout", "HikariCP 는 connection-timeout 안에서 로그인까지 기다린다 — 따로 정하지 않는다");
    LegacyPool.review(r, "pool-destroy-timeout", "HikariCP 에 같은 설정이 없다");
    r.put(
        "auto-commit",
        (e, a) -> {
          if ("driver".equalsIgnoreCase(trim(e.getValue().value()))) {
            a.review(e, "driver 는 드라이버 기본값을 따른다 — HikariCP 는 auto-commit=true 로 둔다(JDBC 기본과 같다)");
            return null;
          }
          return LegacyPool.bool(e, a, "auto-commit");
        });
    r.put("isolation-level", LegacyPool::isolation);
    return r;
  }

  private static Map<String, LegacyPool.Rule> weblogic() {
    Map<String, LegacyPool.Rule> r = new LinkedHashMap<>();
    r.put(
        "max-capacity",
        (e, a) ->
            LegacyPool.positive(e, a, "maximum-pool-size", 1, "0·음수는 Hikari 가 받지 않는다(상한이 있어야 한다)"));
    r.put(
        "min-capacity",
        (e, a) -> LegacyPool.positive(e, a, "minimum-idle", 0, "음수는 Hikari 가 받지 않는다"));
    LegacyPool.review(
        r, "initial-capacity", "HikariCP 는 시작 때 minimum-idle 까지 채운다 — 처음 개수를 따로 정하지 않는다");
    LegacyPool.review(r, "capacity-increment", "HikariCP 는 연결을 하나씩 늘린다 — 늘림 단위를 정하지 않는다");
    LegacyPool.review(
        r, "shrink-frequency-seconds", "HikariCP 는 연결마다 idle-timeout 으로 줄인다 — 줄이는 주기를 정하지 않는다");
    r.put(
        "connection-reserve-timeout-seconds",
        (e, a) -> {
          long v = LegacyPool.number(e.getValue().value());
          if (v > 0) {
            a.put(e, "connection-timeout", Long.toString(v * 1000)); // WebLogic 은 초, Hikari 는 ms
          } else if (v == -1 && "-1".equals(trim(e.getValue().value()))) {
            a.review(e, "-1 은 기다리지 않고 바로 실패 — HikariCP 대기 하한은 250ms 다");
          } else if (v == 0 && "0".equals(trim(e.getValue().value()))) {
            a.review(e, "0 은 무한 대기 — HikariCP 는 상한이 있어야 한다");
          } else {
            a.review(e, "숫자가 아니다");
          }
          return null;
        });
    r.put("test-table-name", LegacyWasPool::testTable);
    r.put("init-sql", LegacyWasPool::initSql);
    r.put(
        "test-connections-on-reserve",
        (e, a) -> {
          if ("false".equalsIgnoreCase(trim(e.getValue().value()))) {
            a.review(e, "HikariCP 는 빌릴 때 검사를 끌 수 없다(오래 쉰 연결만 검사)");
          } else {
            a.same(e, "HikariCP 도 빌려 줄 때 검사한다");
          }
          return null;
        });
    same(r, "test-frequency-seconds", "HikariCP 는 쉬는 연결을 keepalive·max-lifetime 으로 관리한다");
    same(
        r,
        "seconds-to-trust-an-idle-pool-connection",
        "HikariCP 는 방금 쓴 연결(500ms 안)은 빌려 줄 때 검사하지 않는다");
    r.put(
        "inactive-connection-timeout-seconds",
        (e, a) -> {
          if (LegacyPool.number(e.getValue().value()) == 0) {
            a.same(e, "0 은 거두기 꺼짐 — HikariCP 도 버려진 연결을 거두지 않는다");
          } else {
            a.review(e, "HikariCP 는 버려진 연결을 거두지 않는다 — leak-detection-threshold(ms)는 알리기만 한다");
          }
          return null;
        });
    LegacyPool.review(
        r, "statement-cache-size", "문장 캐시는 HikariCP 에 없다 — 드라이버 설정(Oracle implicit cache 등)으로 옮긴다");
    LegacyPool.review(r, "statement-cache-type", "문장 캐시는 HikariCP 에 없다 — 드라이버 설정으로 옮긴다");
    r.put(
        "statement-timeout",
        (e, a) -> {
          if (LegacyPool.number(e.getValue().value()) == -1) {
            a.same(e, "-1 은 제한 없음 — HikariCP 도 문장 제한 시간을 두지 않는다");
          } else {
            a.review(e, "문장 제한 시간은 HikariCP 에 없다 — MyBatis defaultStatementTimeout 등으로 옮긴다");
          }
          return null;
        });
    LegacyPool.review(r, "highest-num-waiters", "HikariCP 는 기다리는 요청 수를 제한하지 않는다");
    LegacyPool.review(
        r,
        "connection-creation-retry-frequency-seconds",
        "HikariCP 는 연결 생성을 스스로 다시 시도한다 — 주기를 정하지 않는다");
    LegacyPool.review(r, "pinned-to-thread", "HikariCP 에 스레드 고정 연결이 없다");
    return r;
  }

  /**
   * WebLogic 검사: {@code SQL …} 이면 그 문장, 테이블 이름이면 WebLogic 이 돌리던 {@code select count(*) from 테이블}.
   */
  private static Void testTable(
      java.util.Map.Entry<String, LegacyDataSources.Prop> e, LegacyPool.Acc a) {
    String v = trim(e.getValue().value());
    if (v.regionMatches(true, 0, "SQL ", 0, 4) && v.length() > 4) {
      a.put(e, "connection-test-query", v.substring(4).trim());
    } else if (TABLE.matcher(v).matches()) {
      a.put(e, "connection-test-query", "select count(*) from " + v);
    } else {
      a.review(e, "SQL 문장(SQL …)도 테이블 이름도 아니다");
    }
    return null;
  }

  private static Void initSql(
      java.util.Map.Entry<String, LegacyDataSources.Prop> e, LegacyPool.Acc a) {
    String v = trim(e.getValue().value());
    if (v.regionMatches(true, 0, "SQL ", 0, 4) && v.length() > 4) {
      a.put(e, "connection-init-sql", v.substring(4).trim());
    } else {
      a.review(e, "SQL 문장(SQL …)이 아니다 — WebLogic 테이블 이름 꼴은 옮기지 않는다");
    }
    return null;
  }

  private static void same(Map<String, LegacyPool.Rule> r, String prop, String why) {
    r.put(
        prop,
        (e, a) -> {
          a.same(e, why);
          return null;
        });
  }

  private static String trim(String s) {
    return s == null ? "" : s.trim();
  }
}
