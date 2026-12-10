package io.github.drsmin.sysmri.core.mri;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.drsmin.sysmri.core.mri.MriColumns.ColBox;
import io.github.drsmin.sysmri.core.mri.MriColumns.ColLink;
import io.github.drsmin.sysmri.core.mri.MriFigure.Box;
import io.github.drsmin.sysmri.core.mri.MriFigure.Link;
import io.github.drsmin.sysmri.core.mri.MriFigure.Pt;
import io.github.drsmin.sysmri.core.mri.MriLayers.Edge;
import io.github.drsmin.sysmri.core.mri.MriLayers.Node;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import javax.xml.parsers.DocumentBuilderFactory;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

/** 결과서 그림(D-073): 접기 규칙·층/열 배치·선이 상자를 가로지르지 않음·SVG 어휘. */
class MriDiagramsTest {

  @Test
  void 상한_이하면_모듈_그대로_넘으면_가장_깊은_폴더로_접는다() {
    Map<String, int[]> few = sizes("a", "b", "c");
    assertThat(MriFold.of(few, 12).groups()).containsExactly("a", "b", "c");
    assertThat(MriFold.of(few, 12).note()).isEmpty();

    // 5 시스템 × 하위 폴더 2 × 모듈 3 = 30개 → 2단계로는 10묶음(상한 12 안)
    Map<String, int[]> many = new TreeMap<>();
    for (String s : List.of("ch", "gw", "acct", "loan", "card")) {
      for (String sub : List.of("api", "impl")) {
        for (int i = 0; i < 3; i++) {
          many.put(s + "/" + sub + "/m" + i, new int[] {10, 0, 0, 0});
        }
      }
    }
    MriFold f = MriFold.of(many, 12);
    assertThat(f.groups()).hasSize(10).contains("ch/api", "loan/impl");
    assertThat(f.members("ch/api")).containsExactly("ch/api/m0", "ch/api/m1", "ch/api/m2");
    assertThat(f.note()).contains("모듈 30개").contains("2단계").contains("10묶음");
  }

  @Test
  void 첫_폴더로도_넘치면_큰_묶음만_두고_나머지는_기타() {
    Map<String, int[]> flat = new TreeMap<>();
    for (int i = 0; i < 20; i++) {
      flat.put(String.format("mod%02d", i), new int[] {100 - i, 0, 0, 0});
    }
    MriFold f = MriFold.of(flat, 12);
    assertThat(f.groups())
        .hasSize(12)
        .contains("mod00", "mod10", MriModuleMap.OTHER)
        .doesNotContain("mod11");
    assertThat(f.members(MriModuleMap.OTHER)).hasSize(9);
    assertThat(f.note()).contains("모듈 20개").contains("'기타 모듈'");
    // 같은 입력 → 같은 묶음
    assertThat(MriFold.of(flat, 12).groups()).isEqualTo(f.groups());
  }

  @Test
  void 층_배치는_부르는_쪽이_위_DB_는_오른쪽_막대_선은_상자를_가로지르지_않는다() {
    List<Node> nodes = new ArrayList<>();
    for (String id : List.of("ch", "gw", "a", "b", "c", "d", "e", "common", "batch")) {
      nodes.add(new Node(id, id, "클래스 1", "base"));
    }
    nodes.add(new Node("DB", "DB", "테이블 9개", "db"));
    List<Edge> edges = new ArrayList<>();
    for (String[] p :
        new String[][] {
          {"ch", "gw"},
          {"gw", "a"},
          {"gw", "b"},
          {"gw", "c"},
          {"gw", "d"},
          {"gw", "e"},
          {"a", "common"},
          {"b", "common"},
          {"common", "a"},
          {"batch", "common"},
          {"ch", "common"},
          {"a", "DB"},
          {"common", "DB"},
          {"batch", "DB"}
        }) {
      edges.add(new Edge(p[0], p[1], "3", 1, false));
    }
    MriFigure fig = MriLayers.layout(nodes, edges, "DB");
    Map<String, Box> byTitle = new TreeMap<>();
    fig.boxes().forEach(b -> byTitle.put(b.title(), b));
    assertThat(byTitle.get("ch").y()).isLessThan(byTitle.get("gw").y());
    assertThat(byTitle.get("gw").y()).isLessThan(byTitle.get("a").y());
    assertThat(byTitle.get("a").y()).isLessThan(byTitle.get("common").y());
    // 다섯 개 층은 4개씩 줄을 나눈다
    assertThat(fig.boxes().stream().filter(b -> b.y() == byTitle.get("a").y()))
        .hasSizeLessThanOrEqualTo(4);
    // 부르기만 하는 batch 는 common 바로 위 줄로 내려온다
    assertThat(byTitle.get("batch").y()).isGreaterThan(byTitle.get("gw").y());
    // DB 는 오른쪽 세로 막대
    Box db = byTitle.get("DB");
    assertThat(db.x() + db.w()).isEqualTo(MriLayers.W - MriLayers.M);
    assertThat(db.h()).isGreaterThan(MriLayers.BH * 2);
    assertThat(fig.links()).hasSize(edges.size());
    noCrossing(fig);
    // 같은 입력 → 같은 좌표
    assertThat(MriLayers.layout(nodes, edges, "DB")).isEqualTo(fig);
  }

  @Test
  void 열_배치는_네_열_띠와_건너뛰는_선은_상자_아래로() {
    List<ColBox> boxes =
        List.of(
            new ColBox(0, "0:web", "web", "화면 3", "base"),
            new ColBox(1, "1:tx", "거래코드", "코드 2개", "ext"),
            new ColBox(2, "2:core", "core", "서비스 2", "base"),
            new ColBox(2, "2:batch", "batch", "배치 1", "base"),
            new ColBox(3, "3:TB_A", "TB_A", "R · 거래 2", "db"));
    List<ColLink> links =
        List.of(
            new ColLink("0:web", "1:tx", "2건", 2, false),
            new ColLink("1:tx", "2:core", "2건", 2, false),
            new ColLink("2:core", "3:TB_A", "2건", 2, false),
            new ColLink("0:web", "2:batch", "1건", 1, true));
    MriFigure fig =
        MriColumns.layout(java.util.List.of("채널", "연계(게이트웨이)", "백엔드", "DB"), boxes, links);
    assertThat(fig.lanes())
        .extracting(MriFigure.Lane::title)
        .containsExactlyElementsOf(java.util.List.of("채널", "연계(게이트웨이)", "백엔드", "DB"));
    int lowest = fig.boxes().stream().mapToInt(b -> b.y() + b.h()).max().orElseThrow();
    Link skip = fig.links().get(3);
    assertThat(skip.points().stream().mapToInt(Pt::y).max().orElseThrow()).isGreaterThan(lowest);
    assertThat(skip.dashed()).isTrue();
    noCrossing(fig);
  }

  @Test
  void SVG_는_좁은_어휘만_쓰고_XML_로_읽힌다() throws Exception {
    MriFigure fig =
        new MriFigure(
            200,
            100,
            List.of(new MriFigure.Lane(0, 0, 100, 100, "채널")),
            List.of(
                new Link(
                    List.of(new Pt(10, 50), new Pt(90, 50)), "3건 <&>", new Pt(50, 50), 2, true)),
            List.of(
                new Box(100, 30, 90, 40, "아주아주아주아주 긴 모듈 이름입니다", "클래스 1 · SQL 2 · 화면 3", "high")));
    String svg = MriSvg.render(fig);
    Document doc =
        DocumentBuilderFactory.newInstance()
            .newDocumentBuilder()
            .parse(new ByteArrayInputStream(svg.getBytes(StandardCharsets.UTF_8)));
    Set<String> tags = new HashSet<>();
    NodeList all = doc.getElementsByTagName("*");
    for (int i = 0; i < all.getLength(); i++) {
      Element e = (Element) all.item(i);
      tags.add(e.getTagName());
      assertThat(e.hasAttribute("style")).isFalse();
      assertThat(e.hasAttribute("class")).isFalse();
    }
    assertThat(tags).containsExactlyInAnyOrder("svg", "rect", "text", "polyline", "polygon");
    assertThat(svg).contains("stroke-dasharray").contains("3건 &lt;&amp;&gt;").contains("…");
    // 둘째 줄은 뒤 조각부터 빼서 맞춘다
    assertThat(svg).doesNotContain("화면 3");
  }

  /** 선의 가로·세로 토막이 (끝점 상자가 아닌) 다른 상자 안을 지나지 않는다. */
  private static void noCrossing(MriFigure fig) {
    for (Link l : fig.links()) {
      for (int i = 1; i < l.points().size(); i++) {
        Pt a = l.points().get(i - 1);
        Pt b = l.points().get(i);
        for (Box box : fig.boxes()) {
          if (inside(a, box) || inside(b, box)) {
            continue;
          }
          assertThat(crosses(a, b, box)).as("%s 가 %s 를 가로지른다", l.points(), box.title()).isFalse();
        }
      }
    }
  }

  private static boolean inside(Pt p, Box b) {
    return p.x() >= b.x() && p.x() <= b.x() + b.w() && p.y() >= b.y() && p.y() <= b.y() + b.h();
  }

  private static boolean crosses(Pt a, Pt b, Box box) {
    int x0 = Math.min(a.x(), b.x());
    int x1 = Math.max(a.x(), b.x());
    int y0 = Math.min(a.y(), b.y());
    int y1 = Math.max(a.y(), b.y());
    return x0 < box.x() + box.w() && x1 > box.x() && y0 < box.y() + box.h() && y1 > box.y();
  }

  private static Map<String, int[]> sizes(String... ms) {
    Map<String, int[]> out = new TreeMap<>();
    for (String m : ms) {
      out.put(m, new int[] {1, 0, 0, 0});
    }
    return out;
  }
}
