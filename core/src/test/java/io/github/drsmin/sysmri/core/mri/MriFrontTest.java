package io.github.drsmin.sysmri.core.mri;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.NodeKind;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class MriFrontTest {

  @Test
  void 중립_속성만_보고_화면_소견_세_가지를_낸다() {
    CodeGraph g =
        new CodeGraph(
            List.of(
                new CodeNode(
                    "file:src/pay.ts",
                    NodeKind.CONTAINER,
                    "js",
                    "pay.ts",
                    "src/pay.ts:1",
                    Map.of("ui.client", "true", "ui.secrets", "stripeKey=sk_l…(32자)@3")),
                new CodeNode(
                    "js:src/List#List",
                    NodeKind.FUNCTION,
                    "js",
                    "List",
                    "src/List.tsx:5",
                    Map.of(
                        "ui.client", "true",
                        "ui.lines", "420",
                        "http.loop", "GET /api/items/{} @20 map")),
                new CodeNode(
                    "js:src/Small#Small",
                    NodeKind.FUNCTION,
                    "js",
                    "Small",
                    "src/Small.tsx:1",
                    Map.of("ui.client", "true", "ui.lines", "40")),
                new CodeNode(
                    "js:app/page#Page",
                    NodeKind.FUNCTION,
                    "js",
                    "Page",
                    "app/page.tsx:1",
                    Map.of("ui.lines", "900"))),
            List.of());
    List<MriFront.Hit> hits = MriFront.hits(g);
    assertThat(hits)
        .extracting(MriFront.Hit::key)
        .containsExactly("front.secret", "front.fetch.loop", "front.client.large");
    assertThat(hits.get(0).vars()).containsEntry("names", "src/pay.ts:3 stripeKey sk_l…(32자)");
    assertThat(hits.get(1).vars()).containsEntry("names", "List(GET /api/items/{}, map)");
    assertThat(hits.get(2).vars())
        .containsEntry("count", "1")
        .containsEntry("names", "List(420줄)")
        .containsEntry("lines", "300");
  }

  @Test
  void 속성이_없으면_소견도_없고_기본_기준에_문구가_있다() {
    assertThat(MriFront.hits(new CodeGraph(List.of(), List.of()))).isEmpty();
    MriCriteria c = MriCriteria.defaults();
    assertThat(c.finding("front.secret", null, Map.of("count", "1", "names", "a")).level())
        .isEqualTo("높음");
  }
}
