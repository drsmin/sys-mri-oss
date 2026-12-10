package io.github.drsmin.sysmri.lang.java;

import static io.github.drsmin.sysmri.lang.java.JavaSched.LANG;
import static io.github.drsmin.sysmri.lang.java.JavaSched.RAW_EVERY_MS;
import static io.github.drsmin.sysmri.lang.java.JavaSched.RAW_REFS;

import io.github.drsmin.sysmri.core.batch.SchedFact;
import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.lang.java.JavaSched.BeanSql;
import io.github.drsmin.sysmri.lang.java.JavaSched.Part;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Java 스케줄 사실(D-121) 잇기: 모든 파일의 {@link Part} 를 모아 자리 표시자({@code ${…}})·간격(ms→초)·빈 이름·잡 상세· 리더/라이터
 * 참조·{@code @DisallowConcurrentExecution} 을 풀고 노드를 짓는다.
 */
final class JavaSchedLink {

  private JavaSchedLink() {}

  /** 모든 파일의 몫을 모아 자리 표시자·빈 이름·스텝 참조를 풀고 노드를 짓는다. */
  static List<CodeNode> link(List<Part> parts) {
    Map<String, String> props = new LinkedHashMap<>();
    Map<String, String> beans = new LinkedHashMap<>();
    Map<String, String[]> details = new LinkedHashMap<>();
    Map<String, BeanSql> beanSql = new LinkedHashMap<>();
    Set<String> disallow = new LinkedHashSet<>();
    List<CodeNode> out = new ArrayList<>();
    for (Part p : parts) {
      p.props().forEach(props::putIfAbsent);
      p.beans().forEach(beans::putIfAbsent);
      p.details().forEach(details::putIfAbsent);
      p.beanSql().forEach(beanSql::putIfAbsent);
      disallow.addAll(p.disallow());
      out.addAll(p.ready());
    }
    Ctx ctx = new Ctx(props, beans, details, beanSql, disallow);
    for (Part p : parts) {
      for (SchedFact.Builder b : p.facts()) {
        out.add(resolve(b, ctx));
      }
    }
    return out;
  }

  /** 모든 파일에서 모은 설정 값·빈 id→클래스·잡 상세·빈 SQL·동시 실행 막은 클래스. */
  private record Ctx(
      Map<String, String> props,
      Map<String, String> beans,
      Map<String, String[]> details,
      Map<String, BeanSql> beanSql,
      Set<String> disallow) {}

  private static CodeNode resolve(SchedFact.Builder b, Ctx c) {
    String cron = b.get(SchedFact.CRON);
    if (cron != null) {
      b.put(SchedFact.CRON, placeholders(cron, c.props()));
    }
    String ms = b.remove(RAW_EVERY_MS);
    if (ms != null) {
      String v = placeholders(ms, c.props());
      Long n = millis(v);
      b.put(SchedFact.EVERY, n == null ? v : String.valueOf(Math.max(1, n / 1000)));
    }
    String targets = b.remove(SchedFact.TARGETS);
    if (targets != null) {
      for (String t : targets.split(",")) {
        target(t.trim(), b, c.beans(), c.details());
      }
    }
    String refs = b.remove(RAW_REFS);
    if (refs != null) {
      for (String r : refs.split(",")) {
        ref(r.split("\\|", -1), b, c);
      }
    }
    if (b.get(SchedFact.LOCK) == null && b.get(SchedFact.TARGETS) != null) {
      for (String t : b.get(SchedFact.TARGETS).split(",")) {
        if (c.disallow().contains(t.replaceFirst("^" + LANG + ":", "").replaceFirst("#.*$", ""))) {
          b.put(SchedFact.LOCK, "disallow");
        }
      }
    }
    return b.build();
  }

  /** 리더·라이터·태스클릿 참조 {빈 이름, 타입 id}: 빈 SQL 을 싣거나 대상으로. */
  private static void ref(String[] nt, SchedFact.Builder b, Ctx c) {
    BeanSql s = c.beanSql().get(nt[0]);
    if (s != null) {
      s.reads().forEach(x -> b.add(SchedFact.READS, x));
      s.writes().forEach(x -> b.add(SchedFact.WRITES, x));
      s.ops().forEach(x -> b.add(SchedFact.WRITE_OPS, x));
      s.queries().forEach(x -> b.add(SchedFact.QUERIES, x));
      b.add(SchedFact.TARGETS, s.type());
      b.add(SchedFact.TARGETS, s.type().isEmpty() ? s.method() : "");
    } else if (nt.length > 1 && !nt[1].isEmpty()) {
      b.add(SchedFact.TARGETS, nt[1]);
    } else if (c.beans().containsKey(nt[0])) {
      b.add(SchedFact.TARGETS, LANG + ":" + c.beans().get(nt[0]));
    }
  }

  private static void target(
      String t, SchedFact.Builder b, Map<String, String> beans, Map<String, String[]> details) {
    if (t.startsWith("detail:")) {
      String[] d = details.get(t.substring("detail:".length()));
      if (d == null) {
        return;
      }
      if (!d[1].isEmpty() && b.get(SchedFact.LOCK) == null) {
        b.put(SchedFact.LOCK, d[1]);
      }
      t = d[0];
      if (t.isEmpty()) {
        return;
      }
    }
    if (t.startsWith("bean:")) {
      String ref = t.substring("bean:".length());
      String method = "";
      int hash = ref.indexOf('#');
      if (hash >= 0) {
        method = ref.substring(hash);
        ref = ref.substring(0, hash);
      }
      String cls = beans.get(ref);
      t = cls == null ? ref : LANG + ":" + cls + method;
      if (cls != null) {
        b.add(SchedFact.ALIASES, cls.substring(cls.lastIndexOf('.') + 1));
      }
    }
    b.add(SchedFact.TARGETS, t);
  }

  /** {@code ${키:기본}} 을 설정 값으로(못 풀면 그대로). */
  static String placeholders(String s, Map<String, String> props) {
    Matcher m = Pattern.compile("\\$\\{([^}:]+)(?::([^}]*))?}").matcher(s);
    StringBuilder out = new StringBuilder();
    while (m.find()) {
      String v = props.get(m.group(1).trim());
      if (v == null) {
        v = m.group(2);
      }
      m.appendReplacement(out, Matcher.quoteReplacement(v == null ? m.group() : v));
    }
    m.appendTail(out);
    return out.toString();
  }

  /** "60000"·"60 * 1000"·"5*60000" → 밀리초. ISO 기간(PT5M)도. 못 읽으면 null. */
  static Long millis(String v) {
    String s = v.trim();
    if (s.matches("(?i)PT.*")) {
      try {
        return java.time.Duration.parse(s).toMillis();
      } catch (RuntimeException e) {
        return null;
      }
    }
    long n = 1;
    for (String part : s.split("\\*")) {
      String x = part.trim().replaceAll("[Ll_]", "");
      if (!x.matches("\\d+")) {
        return null;
      }
      n *= Long.parseLong(x);
    }
    return n;
  }
}
