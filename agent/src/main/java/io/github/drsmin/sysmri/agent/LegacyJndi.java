package io.github.drsmin.sysmri.agent;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 원본이 WAS 의 JNDI 데이터소스를 쓰면 생성 프로젝트 운영 설정의 {@code spring.datasource.jndi-name} 을 켠다(D-067). 원본
 * Spring XML 의 {@code jee:jndi-lookup}·{@code JndiObjectFactoryBean}(기본 데이터소스 하나), 그것이 없고 Spring
 * 데이터소스 빈도 없으면 web.xml {@code resource-ref} 하나를 본다. 이름이 {@code java:comp/env/…} 면 외부 WAS(Tomcat) 용
 * {@code META-INF/context.xml} 자원 틀을 쓰고, 풀 값은 원본 context.xml 의 같은 자원에서 D-065 규칙으로 옮긴다. 어느 것을 켤지 못
 * 정하면 켜지 않고 까닭을 검토로 남긴다.
 */
final class LegacyJndi {

  static final String CONTEXT_XML = "src/main/webapp/META-INF/context.xml";
  static final String ENV = "SYSMRI_DB_JNDI";

  private static final String COMP_ENV = "java:comp/env/";

  /**
   * 켠 JNDI.
   *
   * @param name {@code spring.datasource.jndi-name} 값(Spring 이 찾던 이름)
   * @param origin 원본 표기
   * @param resource Tomcat 컨텍스트 자원 이름({@code java:comp/env/} 뒤). WAS 전역 이름이면 빈 문자열
   */
  record Choice(String name, String origin, String resource) {}

  /**
   * @param jndi 켠 JNDI(안 켰으면 null)
   * @param pool 풀 값 — JNDI 면 원본 context.xml 자원에서(java -jar 로 끈 때와 context.xml 틀에 쓴다), 아니면 dbcp
   *     빈에서(D-065)
   */
  record Plan(Choice jndi, LegacyPool.Mapping pool) {

    static Plan none() {
      return new Plan(null, LegacyPool.Mapping.none(""));
    }
  }

  private LegacyJndi() {}

  static Plan read(Path legacyModule) throws IOException {
    return read(legacyModule, List.of());
  }

  /**
   * @param was 모듈 밖 WAS 설정 파일·폴더(D-072, {@code was.config}·{@code --was-config})
   */
  static Plan read(Path legacyModule, List<Path> was) throws IOException {
    return plan(LegacyDataSources.read(legacyModule, was));
  }

  static Plan plan(LegacyDataSources.Found f) {
    List<LegacyPool.Note> notes = new ArrayList<>();
    Choice c = choose(f, notes);
    if (c == null) {
      return new Plan(null, LegacyPool.map(f, notes));
    }
    for (LegacyDataSources.Bean b : f.dbcp()) {
      notes.add(note("commons-dbcp 데이터소스 " + b.label() + " 는 옮기지 않았다(기본 데이터소스는 JNDI)"));
    }
    for (String o : f.others()) {
      notes.add(note("commons-dbcp 가 아닌 데이터소스 " + o + " 는 옮기지 않았다"));
    }
    LegacyDataSources.Bean res =
        f.container().stream().filter(b -> b.id().equals(c.resource())).findFirst().orElse(null);
    if (res != null && !c.resource().isEmpty()) {
      return new Plan(c, LegacyPool.bean(res, notes));
    }
    Plan was = fromWas(c, f.was(), notes);
    if (was != null) {
      return was;
    }
    notes.add(
        note(
            "원본에 이 자원의 풀 설정(META-INF/context.xml)이 없다 — 풀은 WAS 설정에 있어 아래는 SYS-MRI 기본값이다."
                + " WAS 데이터소스 풀 값과 맞춘다"));
    return new Plan(c, new LegacyPool.Mapping("", Map.of(), notes, List.of()));
  }

  /**
   * 원본에 함께 있는 JEUS·WebLogic 설정에서 이 이름의 데이터소스 풀 값(D-071). 앱 이름이 {@code java:comp/env/X} 면
   * jeus-web-dd.xml·weblogic.xml 대응으로 전역 이름을 찾고(없으면 X 그대로), 전역 이름이면 그대로 찾는다. WAS 설정이 없으면 null.
   */
  private static Plan fromWas(Choice c, LegacyWas.Read was, List<LegacyPool.Note> notes) {
    String global = c.resource().isEmpty() ? c.name() : c.resource();
    List<LegacyWas.Ref> all = c.resource().isEmpty() ? List.of() : was.refs(c.resource());
    LegacyWas.Ref ref = all.isEmpty() ? null : all.get(0);
    String via = "";
    List<String> globals = all.stream().map(LegacyWas.Ref::global).distinct().toList();
    // 모듈 안 대응이 있으면 그것, 모듈 밖에만 있으면 모두 같은 전역 이름일 때만
    if (ref != null && ref.external() && globals.size() > 1) {
      return new Plan(
          c,
          none(
              notes,
              c.resource()
                  + " 의 전역 이름 대응이 모듈 밖 WAS 설정마다 다르다("
                  + all.stream()
                      .map(r -> r.file() + " = " + r.global())
                      .collect(Collectors.joining(", "))
                  + ") — 하나로 고르지 않았다"));
    }
    if (ref != null) {
      global = ref.global();
      via = " → " + ref.file() + " " + ref.refName() + " = " + ref.global();
    } else if (!c.resource().isEmpty() && !was.sources().isEmpty()) {
      via = " (jeus-web-dd.xml·weblogic.xml·context.xml ResourceLink 대응 없음 — 같은 이름으로 찾았다)";
    }
    if (was.sources().isEmpty()) {
      return ref == null
          ? null
          : new Plan(with(c, via), none(notes, "원본에 이 데이터소스(" + global + ")의 WAS 풀 설정 파일이 없다"));
    }
    return pool(with(c, via), global, was, notes);
  }

  /** 전역 이름이 global 인 WAS 데이터소스 하나에서 풀 값. 없거나 여럿이 다르면 기본값 + 검토. */
  private static Plan pool(
      Choice chosen, String global, LegacyWas.Read was, List<LegacyPool.Note> notes) {
    List<LegacyWas.Source> hit = was.named(global);
    if (hit.isEmpty()) {
      return new Plan(
          chosen,
          none(
              notes,
              "원본 WAS 설정("
                  + String.join(", ", was.files())
                  + ")에 "
                  + global
                  + " 데이터소스가 없다 — 풀은 운영 WAS 설정과 맞춘다"));
    }
    long distinct = hit.stream().map(h -> h.bean().props()).distinct().count();
    if (distinct > 1) {
      return new Plan(
          chosen,
          none(
              notes,
              global
                  + " 데이터소스가 여러 WAS 설정에 다른 풀 값으로 있다("
                  + hit.stream().map(s -> s.bean().file()).collect(Collectors.joining(", "))
                  + ") — 하나로 고르지 않았다. 운영 설정 것을 옮긴다"));
    }
    LegacyWas.Source s = hit.get(0);
    if (!s.problem().isEmpty()) {
      return new Plan(chosen, none(notes, s.bean().label() + ": " + s.problem()));
    }
    for (LegacyWas.Source o : hit) {
      if (o != s) {
        notes.add(note("같은 풀 값의 " + o.bean().label() + " 도 있다"));
      }
    }
    return new Plan(chosen, LegacyPool.bean(s.bean(), notes));
  }

  private static Choice with(Choice c, String via) {
    return via.isEmpty() ? c : new Choice(c.name(), c.origin() + via, c.resource());
  }

  private static LegacyPool.Mapping none(List<LegacyPool.Note> notes, String why) {
    notes.add(note(why + " — 아래 풀 값은 SYS-MRI 기본값이다"));
    return new LegacyPool.Mapping("", Map.of(), notes, List.of());
  }

  /** 켤 JNDI 하나를 고른다. 못 고르면 까닭을 notes 에 남기고 null. */
  private static Choice choose(LegacyDataSources.Found f, List<LegacyPool.Note> notes) {
    if (f.jndi().isEmpty()) {
      return fromWebXml(f, notes);
    }
    LegacyDataSources.Jndi j = main(f, notes);
    if (j == null) {
      return null;
    }
    String name = j.lookupName();
    String shown = LegacyPool.shown("jndi-name", j.name());
    if (name == null) {
      String why = unresolved(j);
      notes.add(note(j.label() + " " + shown + why + " jndi-name 을 켜지 않았다"));
      return null;
    }
    List<String> same = others(f, j, name, notes);
    String resource = name.startsWith(COMP_ENV) ? name.substring(COMP_ENV.length()) : "";
    if (!resource.isEmpty()
        && !f.resourceRefs().isEmpty()
        && !f.resourceRefs().contains(resource)) {
      notes.add(
          note(
              "원본 web.xml resource-ref("
                  + String.join(", ", f.resourceRefs())
                  + ")에 "
                  + resource
                  + " 가 없다 — WAS 가 이 이름을 어떻게 주는지 확인한다"));
    }
    String origin =
        j.label()
            + " "
            + shown
            + (j.resourceRef() ? " · resource-ref" : "")
            + (same.isEmpty() ? "" : " · 같은 이름 " + same.size() + "곳 더(" + same.get(0) + " 등)");
    return new Choice(name, origin, resource);
  }

  /** 고른 것 밖의 조회: 같은 이름이면 모아 돌려주고(origin 에 적는다), 다른 이름이면 옮기지 않았다고 남긴다. */
  private static List<String> others(
      LegacyDataSources.Found f,
      LegacyDataSources.Jndi j,
      String name,
      List<LegacyPool.Note> notes) {
    List<String> same = new ArrayList<>();
    for (LegacyDataSources.Jndi other : f.jndi()) {
      if (other != j && name.equals(other.lookupName())) {
        same.add(other.label());
      } else if (other != j) {
        notes.add(note("다른 JNDI 조회 " + other.label() + " 는 옮기지 않았다(Boot 기본 datasource 는 하나)"));
      }
    }
    return same;
  }

  private static String unresolved(LegacyDataSources.Jndi j) {
    if (j.name().value() != null) {
      return " — 이름이 비어";
    }
    return j.code()
        ? " — 상수 " + j.name().unresolved() + " 의 값을 소스에서 하나로 못 찾아"
        : " — 자리표시자 ${" + j.name().unresolved() + "} 를 원본 속성 파일에서 못 풀어";
  }

  /** 기본 데이터소스인 JNDI 조회: id dataSource, 없고 dbcp 빈도 없으면 조회 전부 중 하나. 못 고르면 null. */
  private static LegacyDataSources.Jndi main(
      LegacyDataSources.Found f, List<LegacyPool.Note> notes) {
    List<LegacyDataSources.Jndi> main =
        f.jndi().stream().filter(j -> j.id().equals("dataSource")).toList();
    if (main.isEmpty() && f.dbcp().isEmpty()) {
      main = f.jndi();
    }
    if (main.isEmpty()) {
      for (LegacyDataSources.Jndi j : f.jndi()) {
        notes.add(
            note(
                "원본은 JNDI 데이터소스도 조회한다("
                    + j.label()
                    + " "
                    + LegacyPool.shown("jndi-name", j.name())
                    + ") — 기본 데이터소스로 commons-dbcp 빈을 옮겼다. 운영이 WAS 풀이면 jndi-name 줄을 켠다"));
      }
      return null;
    }
    Map<String, LegacyDataSources.Jndi> byName = new LinkedHashMap<>();
    for (LegacyDataSources.Jndi j : main) {
      byName.putIfAbsent(j.lookupName() == null ? "?" + j.name().raw() : j.lookupName(), j);
    }
    main = List.copyOf(byName.values());
    if (main.size() > 1) {
      notes.add(
          note(
              "JNDI 데이터소스 조회가 여럿이라("
                  + main.stream()
                      .map(LegacyDataSources.Jndi::label)
                      .collect(Collectors.joining(", "))
                  + ") jndi-name 을 켜지 않았다 — 기본으로 쓸 것을 골라 켠다"));
      return null;
    }
    return main.get(0);
  }

  /** Spring XML 에 데이터소스가 하나도 없고 web.xml resource-ref 데이터소스가 하나면 그것(코드가 직접 찾는다). */
  private static Choice fromWebXml(LegacyDataSources.Found f, List<LegacyPool.Note> notes) {
    List<String> refs = f.resourceRefs();
    if (refs.isEmpty()) {
      return null;
    }
    boolean springDs = !f.dbcp().isEmpty() || !f.others().isEmpty();
    if (!springDs && refs.size() == 1) {
      return new Choice(
          COMP_ENV + refs.get(0),
          "WEB-INF/web.xml resource-ref " + refs.get(0) + " (Spring XML 에 데이터소스 빈이 없다)",
          refs.get(0));
    }
    notes.add(
        note(
            "원본 web.xml 에 resource-ref 데이터소스 "
                + String.join(", ", refs)
                + (springDs ? " 가 있지만 Spring 데이터소스 빈은 그것을 조회하지 않는다" : " 가 여럿이다")
                + " — jndi-name 을 켜지 않았다. 코드가 직접 찾아 쓰면 켠다"));
    return null;
  }

  private static LegacyPool.Note note(String why) {
    return new LegacyPool.Note("", why);
  }

  /**
   * 외부 WAS(Tomcat) 용 {@code META-INF/context.xml} 자원 틀. 이름이 {@code java:comp/env/…} 가 아니면(WAS 전역
   * 이름) null. 접속 값은 채널 업그레이드(D-056)와 같은 시스템 속성 {@code -Djndi.<이름>.url}·username·password, 풀 값은 운영
   * 설정과 같다(Hikari JNDI 팩터리).
   */
  static String contextXml(Plan plan) {
    if (plan.jndi() == null || plan.jndi().resource().isEmpty()) {
      return null;
    }
    String res = plan.jndi().resource();
    String k = ChannelBootApp.jndiKey(res);
    LegacyPool.Mapping m = plan.pool();
    StringBuilder sb =
        new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
            .append("<!-- SYS-MRI 현대화 에이전트(D-067): 외부 WAS(Tomcat)에 war 로 올릴 때 원본 JNDI 데이터소스 ")
            .append(comment(res))
            .append(" 를 이 앱의 컨텍스트 자원으로 준다.\n")
            .append("     접속 값은 시스템 속성 -Djndi.")
            .append(k)
            .append(
                ".url·username·password(CATALINA_OPTS). 운영 WAS 가 같은 이름의 자원을 server.xml·conf/Catalina 나\n")
            .append("     JEUS·WebLogic 설정에서 주면 이 파일을 지운다. 풀 값: ")
            .append(
                m.source().isEmpty()
                    ? "원본에서 옮긴 값이 없어 SYS-MRI 기본값"
                    : "원본 " + comment(m.source()) + " 에서 옮김(D-065 규칙)")
            .append('\n');
    Map<String, String> attrs = new LinkedHashMap<>();
    attrs.put("poolName", "modern-pool");
    Map<String, LegacyPool.Line> rest = new LinkedHashMap<>(m.lines());
    for (Map.Entry<String, String> d : LegacyPool.DEFAULTS.entrySet()) {
      LegacyPool.Line l = rest.remove(d.getKey());
      attrs.put(camel(d.getKey()), l == null ? d.getValue() : l.value());
      origin(sb, d.getKey(), l);
    }
    rest.values().stream()
        .sorted(java.util.Comparator.comparing(LegacyPool.Line::key))
        .forEach(
            l -> {
              attrs.put(camel(l.key()), l.value());
              origin(sb, l.key(), l);
            });
    if (!m.review().isEmpty()) {
      sb.append("     검토(운영 설정 파일의 검토와 같다):\n");
      m.review()
          .forEach(
              n ->
                  sb.append("       ")
                      .append(
                          comment(
                              n.property().isEmpty()
                                  ? n.reason()
                                  : n.property() + " — " + n.reason()))
                      .append('\n'));
    }
    sb.append("-->\n<Context>\n    <Resource name=\"")
        .append(attr(res))
        .append("\" auth=\"Container\" type=\"javax.sql.DataSource\"\n")
        .append("              factory=\"com.zaxxer.hikari.HikariJNDIFactory\"\n")
        .append("              jdbcUrl=\"${jndi.")
        .append(k)
        .append(".url}\" username=\"${jndi.")
        .append(k)
        .append(".username:-}\" password=\"${jndi.")
        .append(k)
        .append(".password:-}\"");
    attrs.forEach(
        (a, v) ->
            sb.append("\n              ").append(a).append("=\"").append(attr(v)).append('"'));
    return sb.append("/>\n</Context>\n").toString();
  }

  private static void origin(StringBuilder sb, String key, LegacyPool.Line l) {
    if (l != null) {
      sb.append("       ")
          .append(camel(key))
          .append(" ← 원본 ")
          .append(comment(l.origin()))
          .append('\n');
    }
  }

  /** Hikari 설정 키(kebab) → HikariConfig 속성 이름. */
  static String camel(String key) {
    StringBuilder sb = new StringBuilder();
    boolean up = false;
    for (char ch : key.toCharArray()) {
      if (ch == '-') {
        up = true;
      } else {
        sb.append(up ? Character.toUpperCase(ch) : ch);
        up = false;
      }
    }
    return sb.toString();
  }

  private static String attr(String v) {
    return v.replace("&", "&amp;").replace("<", "&lt;").replace("\"", "&quot;");
  }

  /** XML 주석 안에 둘 수 없는 {@code --} 를 푼다. */
  private static String comment(String v) {
    return v.replace("--", "- -").replace("\n", " ");
  }
}
