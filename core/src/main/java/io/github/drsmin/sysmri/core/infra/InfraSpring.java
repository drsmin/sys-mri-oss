package io.github.drsmin.sysmri.core.infra;

import io.github.drsmin.sysmri.core.model.CodeNode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Spring Boot 설정 파일({@code application*.properties|yml}·{@code bootstrap*})의 인프라 값(D-122): 커넥션
 * 풀(Hikari· DBCP·Tomcat, 다중 데이터소스 접두 포함), 내장 서버 스레드·연결·세션 시간, 문장·트랜잭션·외부 호출 시간 제한, 운영에 남으면 위험한 JPA
 * 설정. 키는 느슨한 바인딩처럼 소문자·{@code -_} 없앤 꼴로 맞춘다. 자리 표시자는 플러그인이 넘긴 {@code resolve} 로 푼다.
 */
public final class InfraSpring {

  private static final Pattern PROP = Pattern.compile("^([^=:\\s]+)\\s*[=:]\\s*(.*)$");
  private static final Pattern PROFILE =
      Pattern.compile("(?i)^(?:application|bootstrap)-([\\w.-]+)\\.(?:properties|ya?ml)$");

  /** 풀 속성(정규화 끝 이름) → 사실 속성. */
  static final Map<String, String> POOL_KEYS =
      Map.ofEntries(
          Map.entry("maximumpoolsize", InfraFact.MAX),
          Map.entry("maxactive", InfraFact.MAX),
          Map.entry("maxtotal", InfraFact.MAX),
          Map.entry("minimumidle", InfraFact.MIN_IDLE),
          Map.entry("minidle", InfraFact.MIN_IDLE),
          Map.entry("connectiontimeout", InfraFact.WAIT_MS),
          Map.entry("maxwait", InfraFact.WAIT_MS),
          Map.entry("maxwaitmillis", InfraFact.WAIT_MS),
          Map.entry("maxlifetime", InfraFact.LIFETIME_MS),
          Map.entry("maxconnlifetimemillis", InfraFact.LIFETIME_MS),
          Map.entry("maxage", InfraFact.LIFETIME_MS),
          Map.entry("idletimeout", InfraFact.IDLE_MS),
          Map.entry("minevictableidletimemillis", InfraFact.IDLE_MS),
          Map.entry("timebetweenevictionrunsmillis", InfraFact.EVICT_MS),
          Map.entry("connectiontestquery", InfraFact.VALIDATION),
          Map.entry("validationquery", InfraFact.VALIDATION),
          Map.entry("testonborrow", InfraFact.VALIDATION),
          Map.entry("testwhileidle", InfraFact.VALIDATION));

  /** 시간 제한 키(정규화) → {단위, 갈래}. 끝이 같으면 맞는다(feign 클라이언트 이름 등). */
  private static final Map<String, String[]> TIMEOUTS = timeouts();

  private InfraSpring() {}

  /** Spring Boot 설정 파일로 읽을 이름인가. */
  public static boolean bootConfig(String path) {
    String n = InfraFiles.name(path);
    return (n.startsWith("application") || n.startsWith("bootstrap"))
        && (n.endsWith(".properties") || n.endsWith(".yml") || n.endsWith(".yaml"));
  }

  /** 소문자·{@code -_} 뗀 키. */
  static String norm(String key) {
    return key.toLowerCase(Locale.ROOT).replace("-", "").replace("_", "");
  }

  /** 설정 파일 하나 → 사실. */
  public static List<CodeNode> scan(
      String language, String path, String content, UnaryOperator<String> resolve) {
    List<YamlLite.Entry> es = entries(path, content);
    Matcher pm = PROFILE.matcher(InfraFiles.name(path));
    String fileProfile = pm.matches() ? pm.group(1) : "";
    Map<String, InfraFact.Builder> pools = new LinkedHashMap<>();
    InfraFact.Builder server = null;
    List<CodeNode> out = new ArrayList<>();
    String profile = fileProfile;
    for (YamlLite.Entry raw : es) {
      String k = norm(raw.path());
      if (k.equals("spring.profiles") || k.equals("spring.config.activate.onprofile")) {
        profile = raw.value();
        continue;
      }
      YamlLite.Entry e = new YamlLite.Entry(raw.path(), resolve.apply(raw.value()), raw.line());
      if (pool(language, path, k, e, pools, profile)) {
        continue;
      }
      if (serverKey(k) != null) {
        if (server == null) {
          server =
              new InfraFact.Builder(language, path, e.line(), InfraFact.K_SERVER)
                  .name("spring-boot")
                  .put(InfraFact.PROFILE, profile);
        }
        server(server, k, e);
        continue;
      }
      CodeNode t = timeout(language, path, k, e, profile);
      if (t == null) {
        t = config(language, path, k, e, profile);
      }
      if (t != null) {
        out.add(t);
      }
    }
    pools.values().forEach(b -> out.add(b.build()));
    if (server != null) {
      out.add(server.build());
    }
    return out;
  }

  /** properties 또는 yml → 줄. */
  static List<YamlLite.Entry> entries(String path, String content) {
    String n = InfraFiles.name(path);
    if (n.endsWith(".yml") || n.endsWith(".yaml")) {
      List<YamlLite.Entry> out = new ArrayList<>();
      for (YamlLite.Entry e : YamlLite.flat(content)) {
        out.add(new YamlLite.Entry(e.path().replaceAll("\\[\\d+]", ""), e.value(), e.line()));
      }
      return out;
    }
    List<YamlLite.Entry> out = new ArrayList<>();
    String[] lines = content.replace("\r", "").split("\n");
    for (int i = 0; i < lines.length; i++) {
      String l = lines[i].trim();
      if (l.isEmpty() || l.startsWith("#") || l.startsWith("!")) {
        continue;
      }
      Matcher m = PROP.matcher(l);
      if (m.matches()) {
        out.add(new YamlLite.Entry(m.group(1), m.group(2).trim(), i + 1));
      }
    }
    return out;
  }

  private static boolean pool(
      String language,
      String path,
      String k,
      YamlLite.Entry e,
      Map<String, InfraFact.Builder> pools,
      String profile) {
    int dot = k.lastIndexOf('.');
    if (dot < 0) {
      return false;
    }
    String leaf = k.substring(dot + 1);
    String prefix = k.substring(0, dot);
    String attr = POOL_KEYS.get(leaf);
    if (attr == null
        || !(prefix.contains("datasource")
            || prefix.contains("hikari")
            || prefix.contains("dbcp"))) {
      return false;
    }
    InfraFact.Builder b =
        pools.computeIfAbsent(
            prefix,
            p ->
                new InfraFact.Builder(language, path, e.line(), InfraFact.K_POOL)
                    .name(p)
                    .put(InfraFact.PROVIDER, provider(p, leaf))
                    .put(InfraFact.SOURCE, "spring-boot")
                    .put(InfraFact.PROFILE, profile));
    InfraPool.put(b, attr, leaf, e.value(), e.line());
    return true;
  }

  static String provider(String prefix, String leaf) {
    if (prefix.contains("hikari")) {
      return "hikari";
    }
    if (prefix.contains("dbcp2")) {
      return "dbcp2";
    }
    if (prefix.contains("tomcat")) {
      return "tomcat";
    }
    if (prefix.contains("dbcp")) {
      return "dbcp";
    }
    return switch (leaf) {
      case "maxactive", "maxwait", "maxage" -> "tomcat";
      case "maxtotal", "maxwaitmillis" -> "dbcp2";
      default -> "hikari";
    };
  }

  private static String serverKey(String k) {
    return switch (k) {
      case "server.tomcat.threads.max",
          "server.tomcat.maxthreads",
          "server.undertow.threads.worker",
          "server.jetty.threads.max" ->
          InfraFact.THREADS;
      case "server.tomcat.connectiontimeout", "server.connectiontimeout" ->
          InfraFact.CONN_TIMEOUT_MS;
      case "server.servlet.session.timeout", "server.session.timeout" -> InfraFact.SESSION_MIN;
      default -> null;
    };
  }

  private static void server(InfraFact.Builder b, String k, YamlLite.Entry e) {
    String attr = serverKey(k);
    String v = e.value();
    if (attr.equals(InfraFact.THREADS)) {
      b.put(attr, v, e.line());
    } else if (attr.equals(InfraFact.CONN_TIMEOUT_MS)) {
      Long ms = InfraUnits.millis(v, "ms");
      b.put(attr, ms == null ? v : String.valueOf(ms), e.line());
    } else {
      Long ms = InfraUnits.millis(v, "s");
      b.put(attr, ms == null ? v : String.valueOf(ms / 60_000), e.line());
    }
    b.add(InfraFact.EVIDENCE, e.path() + "=" + v);
  }

  private static Map<String, String[]> timeouts() {
    Map<String, String[]> m = new LinkedHashMap<>();
    m.put("spring.transaction.defaulttimeout", new String[] {"s", "tx"});
    m.put("mybatis.configuration.defaultstatementtimeout", new String[] {"s", "query"});
    m.put("spring.jdbc.template.querytimeout", new String[] {"s", "query"});
    m.put("persistence.query.timeout", new String[] {"ms", "query"});
    m.put("spring.mvc.async.requesttimeout", new String[] {"ms", "http"});
    m.put("connecttimeout", new String[] {"ms", "http"});
    m.put("readtimeout", new String[] {"ms", "http"});
    m.put("spring.redis.timeout", new String[] {"ms", "redis"});
    m.put("spring.data.redis.timeout", new String[] {"ms", "redis"});
    return m;
  }

  /** 시간 제한 키면 사실 하나. 외부 호출 키는 feign·ribbon·client·http·rest 아래만. */
  static CodeNode timeout(
      String language, String path, String k, YamlLite.Entry e, String profile) {
    String[] spec = null;
    for (Map.Entry<String, String[]> t : TIMEOUTS.entrySet()) {
      if (k.equals(t.getKey()) || k.endsWith("." + t.getKey())) {
        spec = t.getValue();
        break;
      }
    }
    if (spec == null
        || spec[1].equals("http")
            && !k.startsWith("spring.mvc")
            && !k.matches(".*(feign|ribbon|client|http|rest|webclient).*")) {
      return null;
    }
    Long ms = InfraUnits.millis(e.value(), spec[0]);
    return new InfraFact.Builder(language, path, e.line(), InfraFact.K_TIMEOUT)
        .name(e.path())
        .put(InfraFact.KEY, e.path())
        .put(InfraFact.VALUE, e.value())
        .put(InfraFact.TIMEOUT_MS, ms == null ? null : String.valueOf(ms))
        .put(InfraFact.SOURCE, spec[1])
        .put(InfraFact.PROFILE, profile)
        .put(InfraFact.EVIDENCE, e.path() + "=" + e.value())
        .build();
  }

  private static CodeNode config(
      String language, String path, String k, YamlLite.Entry e, String profile) {
    String v = e.value().toLowerCase(Locale.ROOT).trim();
    boolean ddl =
        k.equals("spring.jpa.hibernate.ddlauto") && v.matches("create|create-drop|update");
    boolean sql =
        (k.equals("spring.jpa.showsql") || k.equals("spring.jpa.properties.hibernate.showsql"))
            && v.equals("true");
    if (!ddl && !sql) {
      return null;
    }
    return new InfraFact.Builder(language, path, e.line(), InfraFact.K_CONFIG)
        .name(ddl ? "ddl-auto" : "show-sql")
        .put(InfraFact.KEY, e.path())
        .put(InfraFact.VALUE, e.value())
        .put(InfraFact.PROFILE, profile)
        .put(InfraFact.EVIDENCE, e.path() + "=" + e.value())
        .build();
  }
}
