package io.github.drsmin.sysmri.core.infra;

import io.github.drsmin.sysmri.core.model.CodeNode;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * XML 설정의 인프라 값(D-122): Spring XML 데이터소스 빈(dbcp·dbcp2·Tomcat JDBC·Hikari·c3p0), Tomcat {@code
 * <Resource>}·{@code <Connector>}, {@code web.xml} 세션 시간, JEUS·WebLogic 데이터소스 풀, MyBatis·iBATIS 문장
 * 시간 제한. 정규식으로 읽는다(주석은 플러그인이 지워 넘긴다).
 */
public final class InfraXml {

  private static final Pattern BEAN = Pattern.compile("(?s)<bean\\b([^>]*?)(/>|>(.*?)</bean>)");
  private static final Pattern ATTR = Pattern.compile("([\\w:.-]+)\\s*=\\s*\"([^\"]*)\"");
  private static final Pattern PROPERTY =
      Pattern.compile(
          "(?s)<property\\s+name=\"([\\w.]+)\"\\s*(?:value=\"([^\"]*)\"\\s*/>|>\\s*<value>([^<]*)</value>)");
  private static final Pattern RESOURCE = Pattern.compile("(?s)<Resource\\b([^>]*?)/?>");
  private static final Pattern CONNECTOR = Pattern.compile("(?s)<Connector\\b([^>]*?)/?>");
  private static final Pattern SESSION =
      Pattern.compile("<session-timeout>\\s*(-?\\d+)\\s*</session-timeout>");
  private static final Pattern STATEMENT =
      Pattern.compile("(?i)defaultStatementTimeout\"?\\s*(?:=|value=)\\s*\"(\\d+)\"");

  private InfraXml() {}

  /** 볼 만한 XML 인가(데이터소스·커넥터·세션·문장 시간). */
  public static boolean relevant(String content) {
    return content.contains("DataSource")
        || content.contains("<Resource")
        || content.contains("<Connector")
        || content.contains("<session-timeout>")
        || content.contains("efaultStatementTimeout")
        || content.contains("<pooling>")
        || content.contains("jdbc-connection-pool-params");
  }

  public static List<CodeNode> scan(
      String language, String path, String content, UnaryOperator<String> resolve) {
    List<CodeNode> out = new ArrayList<>();
    beans(language, path, content, resolve, out);
    resources(language, path, content, resolve, out);
    connectors(language, path, content, resolve, out);
    session(language, path, content, out);
    statement(language, path, content, out);
    InfraWas.scan(language, path, content, out);
    return out;
  }

  static int lineAt(String s, int index) {
    int n = 1;
    for (int i = 0; i < index && i < s.length(); i++) {
      if (s.charAt(i) == '\n') {
        n++;
      }
    }
    return n;
  }

  /** Spring 빈 class → 풀 구현(풀이 아니면 null). */
  static String beanProvider(String cls) {
    if (cls == null) {
      return null;
    }
    if (cls.contains("commons.dbcp2.")) {
      return "dbcp2";
    }
    if (cls.contains("commons.dbcp.")) {
      return "dbcp";
    }
    if (cls.contains("tomcat.jdbc.pool")) {
      return "tomcat";
    }
    if (cls.contains("tomcat.dbcp")) {
      return "tomcat-dbcp";
    }
    if (cls.contains("zaxxer.hikari")) {
      return "hikari";
    }
    return cls.contains("c3p0") ? "c3p0" : null;
  }

  private static void beans(
      String language, String path, String t, UnaryOperator<String> resolve, List<CodeNode> out) {
    Matcher m = BEAN.matcher(t);
    while (m.find()) {
      String head = m.group(1);
      String cls = attr(head, "class");
      String provider = beanProvider(cls);
      if (provider == null) {
        continue;
      }
      String id = attr(head, "id");
      int line = lineAt(t, m.start());
      InfraFact.Builder b =
          new InfraFact.Builder(language, path, line, InfraFact.K_POOL)
              .name(id == null ? cls.substring(cls.lastIndexOf('.') + 1) : id)
              .put(InfraFact.PROVIDER, provider)
              .put(InfraFact.SOURCE, "spring-xml");
      Matcher a = ATTR.matcher(head);
      while (a.find()) {
        if (a.group(1).startsWith("p:")) {
          prop(b, a.group(1).substring(2), resolve.apply(a.group(2)), line);
        }
      }
      if (m.group(3) != null) {
        Matcher p = PROPERTY.matcher(m.group(3));
        while (p.find()) {
          String v = p.group(2) != null ? p.group(2) : p.group(3);
          prop(b, p.group(1), resolve.apply(v), lineAt(t, m.start(3) + p.start()));
        }
      }
      out.add(b.build());
    }
  }

  private static void prop(InfraFact.Builder b, String name, String value, int line) {
    String leaf = InfraSpring.norm(name);
    String a = InfraPool.attr(leaf);
    if (a != null) {
      InfraPool.put(b, a, leaf, value, line);
    }
  }

  private static void resources(
      String language, String path, String t, UnaryOperator<String> resolve, List<CodeNode> out) {
    Matcher m = RESOURCE.matcher(t);
    while (m.find()) {
      String head = m.group(1);
      String type = attr(head, "type");
      if (type == null || !type.contains("DataSource")) {
        continue;
      }
      String factory = attr(head, "factory");
      String provider =
          factory != null && factory.contains("tomcat.jdbc.pool")
              ? "tomcat"
              : head.contains("maxTotal") || head.contains("maxWaitMillis")
                  ? "dbcp2"
                  : "tomcat-dbcp";
      int line = lineAt(t, m.start());
      InfraFact.Builder b =
          new InfraFact.Builder(language, path, line, InfraFact.K_POOL)
              .name(attr(head, "name"))
              .put(InfraFact.PROVIDER, provider)
              .put(InfraFact.SOURCE, "tomcat");
      Matcher a = ATTR.matcher(head);
      while (a.find()) {
        prop(b, a.group(1), resolve.apply(a.group(2)), line);
      }
      out.add(b.build());
    }
  }

  private static void connectors(
      String language, String path, String t, UnaryOperator<String> resolve, List<CodeNode> out) {
    Matcher m = CONNECTOR.matcher(t);
    while (m.find()) {
      String head = m.group(1);
      String protocol = attr(head, "protocol");
      if (protocol != null && protocol.toUpperCase(Locale.ROOT).startsWith("AJP")) {
        continue;
      }
      int line = lineAt(t, m.start());
      InfraFact.Builder b =
          new InfraFact.Builder(language, path, line, InfraFact.K_SERVER)
              .name("tomcat:" + (attr(head, "port") == null ? "" : attr(head, "port")))
              .put(InfraFact.EVIDENCE, "<Connector" + head.replaceAll("\\s+", " ") + ">");
      String threads = attr(head, "maxThreads");
      b.put(InfraFact.THREADS, threads == null ? null : resolve.apply(threads), line);
      String ct = attr(head, "connectionTimeout");
      b.put(InfraFact.CONN_TIMEOUT_MS, ct == null ? null : resolve.apply(ct), line);
      out.add(b.build());
    }
  }

  private static void session(String language, String path, String t, List<CodeNode> out) {
    Matcher m = SESSION.matcher(t);
    if (m.find()) {
      int line = lineAt(t, m.start());
      out.add(
          new InfraFact.Builder(language, path, line, InfraFact.K_SERVER)
              .name("web.xml")
              .put(InfraFact.SESSION_MIN, m.group(1), line)
              .put(InfraFact.EVIDENCE, m.group())
              .build());
    }
  }

  private static void statement(String language, String path, String t, List<CodeNode> out) {
    Matcher m = STATEMENT.matcher(t);
    if (m.find()) {
      int line = lineAt(t, m.start());
      out.add(
          new InfraFact.Builder(language, path, line, InfraFact.K_TIMEOUT)
              .name("defaultStatementTimeout")
              .put(InfraFact.KEY, "defaultStatementTimeout")
              .put(InfraFact.VALUE, m.group(1))
              .put(InfraFact.TIMEOUT_MS, String.valueOf(Long.parseLong(m.group(1)) * 1000))
              .put(InfraFact.SOURCE, "query")
              .put(InfraFact.EVIDENCE, m.group())
              .build());
    }
  }

  static String attr(String head, String name) {
    Matcher m =
        Pattern.compile("\\b" + Pattern.quote(name) + "\\s*=\\s*\"([^\"]*)\"").matcher(head);
    return m.find() ? m.group(1) : null;
  }
}
