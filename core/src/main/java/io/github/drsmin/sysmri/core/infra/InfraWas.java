package io.github.drsmin.sysmri.core.infra;

import io.github.drsmin.sysmri.core.model.CodeNode;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * JEUS({@code domain.xml}·{@code JEUSMain.xml})·WebLogic({@code *-jdbc.xml}) 데이터소스 풀(D-122). 단위는
 * D-071 과 같다: JEUS {@code wait-time} ms, WebLogic {@code *-seconds} 초(×1000). JEUS 는 {@code
 * enable-wait} 가 없거나 false 면 기다리지 않고 임시 연결을 만든다. WebLogic {@code
 * connection-reserve-timeout-seconds} 0 은 끝없이 기다림, -1 은 바로 실패.
 */
final class InfraWas {

  private static final Pattern JEUS_BLOCK =
      Pattern.compile("(?s)<(database|data-source)>(.*?)</\\1>");
  private static final Pattern WL_BLOCK =
      Pattern.compile("(?s)<jdbc-data-source\\b[^>]*>(.*?)</jdbc-data-source>");

  private InfraWas() {}

  static void scan(String language, String path, String t, List<CodeNode> out) {
    if (t.contains("<pooling>")) {
      jeus(language, path, t, out);
    }
    if (t.contains("jdbc-connection-pool-params")) {
      weblogic(language, path, t, out);
    }
  }

  private static String tag(String s, String name) {
    Matcher m = Pattern.compile("<" + name + ">\\s*([^<]*?)\\s*</" + name + ">").matcher(s);
    return m.find() ? m.group(1) : null;
  }

  private static int tagLine(String t, int base, String block, String name) {
    int i = block.indexOf("<" + name + ">");
    return InfraXml.lineAt(t, base + Math.max(0, i));
  }

  private static void jeus(String language, String path, String t, List<CodeNode> out) {
    Matcher m = JEUS_BLOCK.matcher(t);
    while (m.find()) {
      String b = m.group(2);
      if (!b.contains("<pooling>")) {
        continue;
      }
      int base = m.start(2);
      String name = tag(b, "export-name");
      if (name == null) {
        name = tag(b, "data-source-id");
      }
      InfraFact.Builder f =
          new InfraFact.Builder(language, path, InfraXml.lineAt(t, m.start()), InfraFact.K_POOL)
              .name(name)
              .put(InfraFact.PROVIDER, "jeus")
              .put(InfraFact.SOURCE, "jeus");
      Matcher pm = Pattern.compile("(?s)<pooling>(.*?)</pooling>").matcher(b);
      if (pm.find()) {
        String pooling = pm.group(1);
        put(f, InfraFact.MAX, "max", tag(pooling, "max"), tagLine(t, base, b, "max"));
        put(f, InfraFact.MIN_IDLE, "min", tag(pooling, "min"), tagLine(t, base, b, "min"));
      }
      String enable = tag(b, "enable-wait");
      if ("true".equals(enable)) {
        String w = tag(b, "wait-time");
        put(
            f,
            InfraFact.WAIT_MS,
            "wait-time",
            w == null ? "10000" : w,
            tagLine(t, base, b, "wait-time"));
      } else {
        f.add(InfraFact.EVIDENCE, "enable-wait=" + (enable == null ? "(없음=false)" : enable));
      }
      String check = tag(b, "check-query");
      if (check != null && !check.isBlank()) {
        f.put(InfraFact.VALIDATION, "query", tagLine(t, base, b, "check-query"));
      }
      out.add(f.build());
    }
  }

  private static void weblogic(String language, String path, String t, List<CodeNode> out) {
    Matcher m = WL_BLOCK.matcher(t);
    while (m.find()) {
      String b = m.group(1);
      int base = m.start(1);
      InfraFact.Builder f =
          new InfraFact.Builder(language, path, InfraXml.lineAt(t, m.start()), InfraFact.K_POOL)
              .name(tag(b, "name"))
              .put(InfraFact.PROVIDER, "weblogic")
              .put(InfraFact.SOURCE, "weblogic");
      put(
          f,
          InfraFact.MAX,
          "max-capacity",
          tag(b, "max-capacity"),
          tagLine(t, base, b, "max-capacity"));
      put(
          f,
          InfraFact.MIN_IDLE,
          "min-capacity",
          tag(b, "min-capacity"),
          tagLine(t, base, b, "min-capacity"));
      String wait = tag(b, "connection-reserve-timeout-seconds");
      if (wait != null && !wait.trim().equals("-1")) {
        Long s = InfraUnits.number(wait);
        put(
            f,
            InfraFact.WAIT_MS,
            "connection-reserve-timeout-seconds",
            s == null ? wait : String.valueOf(s * 1000),
            tagLine(t, base, b, "connection-reserve-timeout-seconds"));
      }
      String inactive = tag(b, "inactive-connection-timeout-seconds");
      Long in = InfraUnits.number(inactive);
      if (in != null) {
        f.add(InfraFact.EVIDENCE, "inactive-connection-timeout-seconds=" + inactive);
      }
      if ("true".equals(tag(b, "test-connections-on-reserve"))) {
        f.put(InfraFact.VALIDATION, "borrow", tagLine(t, base, b, "test-connections-on-reserve"));
      }
      out.add(f.build());
    }
  }

  private static void put(InfraFact.Builder f, String attr, String label, String v, int line) {
    if (v == null || v.isBlank()) {
      return;
    }
    f.put(attr, v.trim(), line);
    f.add(InfraFact.EVIDENCE, label + "=" + v.trim());
  }
}
