package io.github.drsmin.sysmri.core.analysis;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.drsmin.sysmri.core.model.CodeEdge;
import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.NodeKind;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class HttpLinksTest {

  private static CodeNode api(String id, String path, String verbs) {
    return new CodeNode(
        id,
        NodeKind.ENTRYPOINT,
        "java",
        id,
        "A.java:1",
        Map.of("entry.type", "api", "web.path", path, "http.verbs", verbs));
  }

  private static CodeNode client(String id, String calls) {
    return new CodeNode(
        id, NodeKind.FUNCTION, "js", id, "src/api.ts:3", Map.of("http.calls", calls));
  }

  private static List<String> link(CodeNode... ns) {
    Map<String, CodeNode> m = new LinkedHashMap<>();
    for (CodeNode n : ns) {
      m.put(n.id(), n);
    }
    return HttpLinks.link(m).stream()
        .map(
            e ->
                e.from()
                    + " -> "
                    + e.to()
                    + " "
                    + e.attributes().getOrDefault("confidence", "high")
                    + " "
                    + e.attributes().get("location"))
        .toList();
  }

  @Test
  void 경로_마디와_자리_변수_메서드로_잇는다() {
    assertThat(
            link(
                api("api:/api/owners/{ownerId}", "/api/owners/{ownerId}", "GET"),
                api("api:/api/owners#add", "/api/owners", "POST"),
                api("api:/api/owners#list", "/api/owners", "GET"),
                client("js:a#load", "GET /api/owners/{} @7;POST /api/owners/ @9")))
        .containsExactly(
            "js:a#load -> api:/api/owners/{ownerId} high src/api.ts:7",
            "js:a#load -> api:/api/owners#add high src/api.ts:9");
  }

  @Test
  void 기본_URL_접두가_달라도_하나뿐이면_중간_신뢰도() {
    assertThat(
            link(
                api("api:/api/v1/items/{id}", "/api/v1/items/<int:id>", ""),
                client("js:a#get", "GET /items/{} @2;GET /x @3")))
        .containsExactly("js:a#get -> api:/api/v1/items/{id} medium src/api.ts:2");
  }

  @Test
  void API_진입점이_없으면_엣지도_없다() {
    List<CodeEdge> none = HttpLinks.link(Map.of("js:a#f", client("js:a#f", "GET /api/x @1")));
    assertThat(none).isEmpty();
  }
}
