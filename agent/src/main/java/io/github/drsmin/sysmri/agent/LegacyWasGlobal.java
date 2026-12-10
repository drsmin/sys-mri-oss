package io.github.drsmin.sysmri.agent;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.w3c.dom.Element;

/**
 * 다른 자원을 이름으로 가리키는 WAS 설정(D-072): Tomcat {@code server.xml} {@code GlobalNamingResources} 전역 자원과
 * {@code ResourceLink}(name → global), JEUS {@code cluster-ds}(자기 풀 없이 구성 데이터소스를 묶는다). {@link
 * LegacyWas} 가 부른다.
 */
final class LegacyWasGlobal {

  private LegacyWasGlobal() {}

  /** Tomcat {@code ResourceLink}(name → global). 데이터소스가 아닌 타입이면 넘어간다(타입이 없으면 받는다). */
  static void links(String file, Element doc, List<LegacyWas.Ref> into, boolean external) {
    for (Element e : LegacyDataSources.elements(doc)) {
      String type = e.getAttribute("type").trim();
      if (LegacyDataSources.local(e).equals("ResourceLink")
          && (type.isEmpty() || type.endsWith("sql.DataSource"))) {
        LegacyWas.add(into, file, e.getAttribute("name"), e.getAttribute("global"), external);
      }
    }
  }

  /**
   * Tomcat server.xml {@code GlobalNamingResources} 의 데이터소스 자원(전역 이름)과 그 안 {@code Context} 의
   * ResourceLink. 모듈 밖 context.xml(예 conf/context.xml)이면 그 Resource 도 전역처럼 이름으로 찾게 담는다.
   */
  static void tomcat(
      String file,
      Element doc,
      List<LegacyWas.Source> sources,
      List<LegacyWas.Ref> refs,
      boolean external) {
    boolean server = LegacyDataSources.local(doc).equals("Server");
    for (Element r : LegacyDataSources.elements(doc)) {
      if (!LegacyDataSources.local(r).equals("Resource")) {
        continue;
      }
      if (server && !LegacyDataSources.local(r.getParentNode()).equals("GlobalNamingResources")) {
        continue;
      }
      LegacyDataSources.Bean b = LegacyDataSources.resource(file, r);
      if (b != null) {
        sources.add(new LegacyWas.Source(b, List.of(b.id()), ""));
      }
    }
    links(file, doc, refs, external);
  }

  /**
   * JEUS 클러스터 데이터소스(D-072). 자기 풀이 없고 구성 데이터소스({@code component-data-sources/data-source})마다 풀이 있다 —
   * 구성이 모두 보이고 풀 값이 같으면 그 값을, 아니면 검토.
   */
  static void cluster(
      String file, Element c, Map<String, LegacyWas.Source> byId, List<LegacyWas.Source> into) {
    String export = LegacyDataSources.text(c, "export-name");
    String id = export.isEmpty() ? LegacyDataSources.text(c, "data-source-id") : export;
    if (id.isEmpty()) {
      return;
    }
    List<String> parts = new ArrayList<>();
    for (Element e : LegacyDataSources.elements(c)) {
      if (LegacyDataSources.local(e).equals("data-source")
          && LegacyDataSources.local(e.getParentNode()).startsWith("component-data-source")) {
        parts.add(e.getTextContent().trim());
      } else if (LegacyDataSources.local(e).equals("component-data-source")
          && LegacyDataSources.children(e, null).isEmpty()) {
        parts.add(e.getTextContent().trim()); // JEUS 6 표기
      }
    }
    List<String> missing = parts.stream().filter(p -> !byId.containsKey(p)).toList();
    List<Map<String, LegacyDataSources.Prop>> pools =
        parts.stream()
            .filter(byId::containsKey)
            .map(p -> byId.get(p).bean().props())
            .distinct()
            .toList();
    String what = "JEUS 클러스터 데이터소스(구성 " + String.join(", ", parts) + ")";
    String problem =
        parts.isEmpty()
            ? what + " 에 구성 데이터소스가 없다"
            : !missing.isEmpty()
                ? what + " 의 구성 " + String.join(", ", missing) + " 를 이 파일에서 못 찾았다"
                : pools.size() > 1 ? what + " 의 구성마다 풀 값이 다르다 — 운영에서 쓰던 것을 골라 맞춘다" : "";
    Map<String, LegacyDataSources.Prop> props = problem.isEmpty() ? pools.get(0) : Map.of();
    into.add(
        new LegacyWas.Source(
            new LegacyDataSources.Bean(
                file, id, "JEUS 클러스터 데이터소스, 구성 " + String.join("·", parts) + " 의 풀", props),
            List.of(id),
            problem));
  }
}
