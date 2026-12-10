package io.github.drsmin.sysmri.agent;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;
import java.util.regex.Pattern;

/**
 * 원본 commons-dbcp 풀 설정을 생성 프로젝트 운영 datasource(HikariCP) 값으로 옮긴다(D-065). 뜻이 같은 속성만 옮기고, 같은 설정이 없거나
 * 값이 Hikari 범위를 벗어나거나 자리표시자를 못 풀면 틀린 값 대신 SYS-MRI 기본값을 두고 "검토" 목록에 남긴다. 접속 주소·계정·비밀번호는 옮기지 않는다(환경
 * 변수, D-042).
 */
final class LegacyPool {

  /** Hikari 키 → 환경 변수(배포 때 덮어쓸 수 있게 남긴다). */
  static final Map<String, String> ENV =
      Map.of(
          "maximum-pool-size", "SYSMRI_DB_POOL_MAX",
          "minimum-idle", "SYSMRI_DB_POOL_MIN",
          "connection-timeout", "SYSMRI_DB_CONNECT_TIMEOUT_MS");

  /** 원본에서 옮긴 값이 없을 때의 SYS-MRI 기본값(D-042 틀 그대로). 순서가 파일 순서다. */
  static final Map<String, String> DEFAULTS = defaults();

  private static final List<String> ENV_PROPS =
      List.of("driverClassName", "url", "username", "password");
  private static final Pattern SECRET =
      Pattern.compile("(?i).*(pass|secret|connectionProperties).*");
  private static final String[] ISOLATION = {
    "",
    "TRANSACTION_READ_UNCOMMITTED",
    "TRANSACTION_READ_COMMITTED",
    "",
    "TRANSACTION_REPEATABLE_READ",
    "",
    "",
    "",
    "TRANSACTION_SERIALIZABLE"
  };

  /**
   * Hikari 줄 하나.
   *
   * @param origin 원본 속성 설명(예 {@code maxActive=${jdbc.maxActive} (= 20)})
   */
  record Line(String key, String value, String origin) {}

  /** 옮기지 않은 원본 속성과 까닭. */
  record Note(String property, String reason) {}

  /**
   * @param source 원본 데이터소스 위치(없으면 빈 문자열)
   * @param lines 옮긴 Hikari 값(키 → 줄)
   * @param review 사람이 봐야 할 것
   * @param same 옮길 값 없이 Hikari 가 이미 그렇게 하는 것
   */
  record Mapping(String source, Map<String, Line> lines, List<Note> review, List<Note> same) {

    Mapping {
      lines = Map.copyOf(lines);
      review = List.copyOf(review);
      same = List.copyOf(same);
    }

    static Mapping none(String why) {
      return new Mapping(
          "", Map.of(), why.isEmpty() ? List.of() : List.of(new Note("", why)), List.of());
    }
  }

  /** 옮기기 규칙 하나: (원본 속성, 빈 전체) → 줄을 더하거나 까닭을 남긴다. */
  interface Rule extends BiFunction<Map.Entry<String, LegacyDataSources.Prop>, Acc, Void> {}

  private static final Map<String, Rule> RULES = rules();

  private LegacyPool() {}

  /** 원본 모듈의 데이터소스 빈에서 풀 값을 읽어 옮긴다. JNDI 는 {@link LegacyJndi} 가 본다(D-067). */
  static Mapping read(Path legacyModule) throws IOException {
    return map(LegacyDataSources.read(legacyModule), new ArrayList<>());
  }

  /** dbcp 빈만 본다. extra: 앞에 둘 검토(예 JNDI 를 켜지 않은 까닭, D-067). */
  static Mapping map(LegacyDataSources.Found f, List<Note> extra) {
    for (String o : f.others()) {
      extra.add(new Note("", "commons-dbcp 가 아닌 데이터소스 " + o + " 는 옮기지 않았다"));
    }
    LegacyDataSources.Bean bean = pick(f.dbcp(), extra);
    if (bean == null) {
      if (extra.isEmpty()) {
        extra.add(new Note("", "원본에서 commons-dbcp 데이터소스 빈을 찾지 못했다 — 아래는 SYS-MRI 기본값"));
      }
      return new Mapping("", Map.of(), extra, List.of());
    }
    return bean(bean, extra);
  }

  /** 빈(또는 WAS 컨텍스트 자원, D-067) 하나의 풀 속성을 옮긴다. dbcp·Tomcat 풀 속성 이름이 같다. */
  static Mapping bean(LegacyDataSources.Bean bean, List<Note> extra) {
    Acc acc = new Acc(bean);
    boolean was = LegacyWas.isWas(bean.type());
    Map<String, Rule> rules = was ? LegacyWasPool.rules(bean.type()) : RULES;
    String kind = was ? bean.type() : "dbcp";
    String where = was ? "WAS 설정에서(WAS 변수)" : bean.tomcat() ? "Tomcat 설정에서(시스템 속성)" : "원본 속성 파일에서";
    for (Map.Entry<String, LegacyDataSources.Prop> e : bean.props().entrySet()) {
      if (ENV_PROPS.contains(e.getKey())) {
        continue; // 접속 값은 환경 변수(D-042) — 값을 옮기지 않는다
      }
      Rule r = rules.get(leaf(e.getKey()));
      if (e.getValue().value() == null) {
        acc.review(e, "자리표시자 ${" + e.getValue().unresolved() + "} 를 " + where + " 못 풀었다");
      } else if (r == null) {
        acc.review(e, "SYS-MRI 가 모르는 " + kind + " 속성이다");
      } else {
        r.apply(e, acc);
      }
    }
    if (was) {
      LegacyWasPool.after(bean, acc);
    }
    acc.checkTimeouts();
    List<Note> review = new ArrayList<>(extra);
    review.addAll(acc.review);
    return new Mapping(bean.label(), acc.lines, review, acc.same);
  }

  /** {@code pooling/max} → {@code max}(WAS 설정은 경로 이름, D-071). */
  static String leaf(String key) {
    return key.substring(key.lastIndexOf('/') + 1);
  }

  /** 거래마다 읽은 풀 설정이 다르면(원본 모듈이 다르다) 모은 프로젝트에는 기본값과 검토를 둔다. */
  static Mapping conflict(List<String> txs) {
    return Mapping.none(
        "거래마다 원본 풀 설정이 다르다(" + String.join(", ", txs) + ") — 하나로 고르지 않았다. 각 거래 생성 폴더의 같은 파일을 본다");
  }

  private static LegacyDataSources.Bean pick(List<LegacyDataSources.Bean> beans, List<Note> extra) {
    if (beans.isEmpty()) {
      return null;
    }
    LegacyDataSources.Bean chosen =
        beans.size() == 1
            ? beans.get(0)
            : beans.stream().filter(b -> b.id().equals("dataSource")).findFirst().orElse(null);
    for (LegacyDataSources.Bean b : beans) {
      if (b != chosen) {
        extra.add(
            new Note(
                "",
                chosen == null
                    ? "commons-dbcp 데이터소스가 여럿이라(" + b.label() + " 등) 어느 것도 옮기지 않았다"
                    : "다른 데이터소스 " + b.label() + " 는 옮기지 않았다(Boot 기본 datasource 는 하나)"));
      }
    }
    return chosen;
  }

  /** 생성 파일에 쓸 원본 표기. 비밀 같은 속성은 값을 적지 않는다. */
  static String shown(String name, LegacyDataSources.Prop p) {
    if (SECRET.matcher(name).matches()) {
      return name + "=(값 생략)";
    }
    String raw = p.raw().replace("\n", ", ");
    return p.value() == null || p.value().equals(p.raw())
        ? name + "=" + raw
        : name + "=" + raw + " (= " + p.value().replace("\n", ", ") + ")";
  }

  /** 빈 하나를 옮기는 동안 모으는 것. */
  static final class Acc {
    final LegacyDataSources.Bean bean;
    final Map<String, Line> lines = new LinkedHashMap<>();
    final List<Note> review = new ArrayList<>();
    final List<Note> same = new ArrayList<>();

    Acc(LegacyDataSources.Bean bean) {
      this.bean = bean;
    }

    void put(Map.Entry<String, LegacyDataSources.Prop> e, String key, String value) {
      lines.put(key, new Line(key, value, shown(e.getKey(), e.getValue())));
    }

    void review(Map.Entry<String, LegacyDataSources.Prop> e, String why) {
      review.add(new Note(shown(e.getKey(), e.getValue()), why));
    }

    void same(Map.Entry<String, LegacyDataSources.Prop> e, String why) {
      same.add(new Note(shown(e.getKey(), e.getValue()), why));
    }

    String value(String prop) {
      LegacyDataSources.Prop p = bean.props().get(prop);
      return p == null ? null : p.value();
    }

    /** 경로 끝 이름으로 찾은 값(WAS 설정, D-071). 없으면 null. */
    String leafValue(String leaf) {
      return bean.props().entrySet().stream()
          .filter(e -> leaf(e.getKey()).equals(leaf))
          .map(e -> e.getValue().value())
          .findFirst()
          .orElse(null);
    }

    boolean has(String leaf) {
      return bean.props().keySet().stream().anyMatch(k -> leaf(k).equals(leaf));
    }

    /** Hikari 는 validation-timeout 이 connection-timeout 보다 작아야 한다 — 어기면 옮긴 값을 거두고 검토로. */
    void checkTimeouts() {
      long conn = number(get("connection-timeout"));
      long valid = number(get("validation-timeout"));
      if (conn > 0 && valid > 0 && valid >= conn) {
        Line v = lines.remove("validation-timeout");
        review.add(
            new Note(
                v == null ? "" : v.origin(),
                (v == null ? "기본 검사 제한 " + valid + "ms" : "검사 제한")
                    + " 이 연결 대기("
                    + conn
                    + "ms) 이상이라 Hikari 가 받지 않는다 — validation-timeout 을 줄인다"));
      }
    }

    private String get(String key) {
      Line l = lines.get(key);
      return l == null ? DEFAULTS.get(key) : l.value();
    }
  }

  /** 숫자면 값, 아니면 null. */
  static Long parse(String s) {
    try {
      return s == null ? null : Long.valueOf(s.trim());
    } catch (NumberFormatException e) {
      return null;
    }
  }

  /** 숫자가 아니면 -1. */
  static long number(String s) {
    Long v = parse(s);
    return v == null ? -1 : v;
  }

  private static Map<String, String> defaults() {
    Map<String, String> m = new LinkedHashMap<>();
    m.put("maximum-pool-size", "10");
    m.put("minimum-idle", "2");
    m.put("connection-timeout", "5000");
    m.put("validation-timeout", "3000");
    m.put("max-lifetime", "1800000");
    return m;
  }

  private static Map<String, Rule> rules() {
    Map<String, Rule> r = new LinkedHashMap<>();
    Rule maxPool =
        (e, a) -> positive(e, a, "maximum-pool-size", 1, "0·음수는 무제한인데 Hikari 는 상한이 있어야 한다");
    r.put("maxActive", maxPool);
    r.put("maxTotal", maxPool);
    r.put("minIdle", (e, a) -> positive(e, a, "minimum-idle", 0, "음수는 Hikari 가 받지 않는다"));
    Rule wait =
        (e, a) -> positive(e, a, "connection-timeout", 250, "0·음수는 무한 대기, 250ms 미만은 Hikari 하한 밖이다");
    r.put("maxWait", wait);
    r.put("maxWaitMillis", wait);
    r.put("maxConnLifetimeMillis", LegacyPool::lifetime);
    r.put("minEvictableIdleTimeMillis", LegacyPool::idle);
    r.put("validationQueryTimeout", LegacyPool::validationTimeout);
    r.put("validationQuery", (e, a) -> text(e, a, "connection-test-query"));
    r.put("defaultCatalog", (e, a) -> text(e, a, "catalog"));
    r.put("connectionInitSqls", LegacyPool::initSql);
    r.put("defaultAutoCommit", (e, a) -> bool(e, a, "auto-commit"));
    r.put("defaultReadOnly", (e, a) -> bool(e, a, "read-only"));
    r.put("defaultTransactionIsolation", LegacyPool::isolation);
    unmapped(r);
    return r;
  }

  /** 같은 설정이 없는 속성 — 까닭을 남긴다. */
  private static void unmapped(Map<String, Rule> r) {
    review(r, "maxIdle", "HikariCP 에 유휴 상한이 따로 없다(minimum-idle·idle-timeout 으로 줄인다)");
    review(r, "initialSize", "HikariCP 는 시작 때 minimum-idle 까지 채운다 — 처음 개수를 따로 정하지 않는다");
    review(r, "timeBetweenEvictionRunsMillis", "HikariCP 는 유휴 정리 주기를 정하지 않는다(내부 30초)");
    review(r, "numTestsPerEvictionRun", "HikariCP 에 같은 설정이 없다");
    review(r, "removeAbandoned", "HikariCP 는 버려진 연결을 거두지 않는다 — leak-detection-threshold 는 알리기만 한다");
    review(
        r,
        "removeAbandonedTimeout",
        "HikariCP 는 버려진 연결을 거두지 않는다 — leak-detection-threshold(ms)는 알리기만 한다");
    review(r, "removeAbandonedOnBorrow", "HikariCP 는 버려진 연결을 거두지 않는다");
    review(r, "removeAbandonedOnMaintenance", "HikariCP 는 버려진 연결을 거두지 않는다");
    review(r, "logAbandoned", "HikariCP 는 leak-detection-threshold 를 켜면 스택을 남긴다");
    review(
        r,
        "poolPreparedStatements",
        "문장 캐시는 HikariCP 에 없다 — 드라이버 설정(Oracle implicit cache 등)으로 옮긴다");
    review(r, "maxOpenPreparedStatements", "문장 캐시는 HikariCP 에 없다 — 드라이버 설정으로 옮긴다");
    review(
        r,
        "connectionProperties",
        "드라이버 속성은 data-source-properties.* 로 하나씩 옮긴다(값에 비밀이 있을 수 있어 자동으로 옮기지 않는다)");
    review(r, "accessToUnderlyingConnectionAllowed", "HikariCP 는 unwrap 으로 늘 허용한다 — 쓰던 코드를 확인한다");
    for (String p : List.of("testOnBorrow", "testWhileIdle", "testOnReturn", "testOnCreate")) {
      r.put(
          p,
          (e, a) -> {
            if ("false".equalsIgnoreCase(e.getValue().value().trim()) && p.equals("testOnBorrow")) {
              a.review(e, "HikariCP 는 빌릴 때 검사를 끌 수 없다(오래 쉰 연결만 검사)");
            } else {
              a.same(e, "HikariCP 는 빌려 줄 때 검사하고 쉬는 연결은 keepalive·max-lifetime 으로 관리한다");
            }
            return null;
          });
    }
  }

  static void review(Map<String, Rule> r, String prop, String why) {
    r.put(
        prop,
        (e, a) -> {
          a.review(e, why);
          return null;
        });
  }

  static Void positive(
      Map.Entry<String, LegacyDataSources.Prop> e, Acc a, String key, long min, String why) {
    Long v = parse(e.getValue().value());
    if (v == null) {
      a.review(e, "숫자가 아니다");
    } else if (v < min) {
      a.review(e, why);
    } else {
      a.put(e, key, Long.toString(v));
    }
    return null;
  }

  private static Void lifetime(Map.Entry<String, LegacyDataSources.Prop> e, Acc a) {
    Long v = parse(e.getValue().value());
    if (v == null) {
      a.review(e, "숫자가 아니다");
    } else if (v <= 0) {
      a.put(e, "max-lifetime", "0"); // 원본 무제한 = Hikari 0(무제한)
    } else if (v >= 30000) {
      a.put(e, "max-lifetime", Long.toString(v));
    } else {
      a.review(e, "HikariCP 최대 수명은 30000ms 이상이어야 한다");
    }
    return null;
  }

  private static Void idle(Map.Entry<String, LegacyDataSources.Prop> e, Acc a) {
    long runs = number(a.value("timeBetweenEvictionRunsMillis"));
    long v = number(e.getValue().value());
    if (runs <= 0) {
      a.review(e, "원본은 유휴 정리가 꺼져 있어(timeBetweenEvictionRunsMillis 없음·0 이하) 이 값이 쓰이지 않았다");
    } else if (v >= 10000) {
      a.put(e, "idle-timeout", Long.toString(v));
    } else {
      a.review(e, "HikariCP 유휴 제한은 10000ms 이상이어야 한다");
    }
    return null;
  }

  private static Void validationTimeout(Map.Entry<String, LegacyDataSources.Prop> e, Acc a) {
    long sec = number(e.getValue().value());
    if (sec > 0) {
      a.put(e, "validation-timeout", Long.toString(sec * 1000)); // dbcp 는 초, Hikari 는 ms
    } else {
      a.review(e, "0·음수는 무제한인데 HikariCP 검사 제한은 250ms 이상이어야 한다");
    }
    return null;
  }

  static Void text(Map.Entry<String, LegacyDataSources.Prop> e, Acc a, String key) {
    String v = e.getValue().value().trim();
    if (v.isEmpty() || v.contains("\n")) {
      a.review(e, "값이 비었거나 여러 줄이다");
    } else {
      a.put(e, key, v);
    }
    return null;
  }

  private static Void initSql(Map.Entry<String, LegacyDataSources.Prop> e, Acc a) {
    if (e.getValue().value().contains("\n")) {
      a.review(e, "HikariCP connection-init-sql 은 문장 하나다 — 여럿을 하나로 묶거나 고른다");
      return null;
    }
    return text(e, a, "connection-init-sql");
  }

  static Void bool(Map.Entry<String, LegacyDataSources.Prop> e, Acc a, String key) {
    String v = e.getValue().value().trim().toLowerCase(java.util.Locale.ROOT);
    if (v.equals("true") || v.equals("false")) {
      a.put(e, key, v);
    } else {
      a.review(e, "true·false 가 아니다");
    }
    return null;
  }

  static Void isolation(Map.Entry<String, LegacyDataSources.Prop> e, Acc a) {
    String v = e.getValue().value().trim();
    long n = number(v);
    String name =
        n > 0 && n < ISOLATION.length
            ? ISOLATION[(int) n]
            : List.of(ISOLATION).contains(v) && !v.isEmpty() ? v : "";
    if (name.isEmpty()) {
      a.review(e, "JDBC 격리 수준(1·2·4·8 또는 TRANSACTION_*)이 아니다");
    } else {
      a.put(e, "transaction-isolation", name);
    }
    return null;
  }
}
