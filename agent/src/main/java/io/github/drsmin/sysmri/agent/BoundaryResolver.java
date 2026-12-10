package io.github.drsmin.sysmri.agent;

import io.github.drsmin.sysmri.core.model.CodeEdge;
import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.EdgeKind;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 경계 엣지 속성 → {@link Boundary}(D-029·031): 종류, MCI TCP 요청·응답 전문 레이아웃, 경계를 부른 채널 모듈. */
final class BoundaryResolver {

  private final CodeGraph graph;
  private final Path root;

  BoundaryResolver(CodeGraph graph, Path root) {
    this.graph = graph;
    this.root = root;
  }

  /** 경계 엣지를 부른 곳(채널 쪽 파일:줄) — 엣지 속성과 섞이지 않게 하네스만 쓰는 키. */
  static final String CALL_SITE = "sysmri.callSite";

  /** 경계 엣지 속성으로 경계 종류를 가르고, MCI TCP 면 그 전문 레이아웃(요청·응답) 노드를 찾는다. 경계를 부른 채널 파일의 모듈도 싣는다(D-031). */
  Boundary resolve(String entry, String code, Map<String, String> edge) {
    Boundary.Kind kind = Boundary.kindOf(edge);
    if (kind == null) {
      throw new UnsupportedTransactionException(
          entry + ": 이번 판이 모르는 경계다(" + edge + ") — 거래코드·MCI HTTP·MCI TCP 만 다룬다");
    }
    Path channel = channelModule(edge.get(CALL_SITE));
    if (kind != Boundary.Kind.MCI_TCP) {
      return new Boundary(kind, code, null, null, channel);
    }
    Telegram request = layout(edge.get("mci.layout"));
    if (request == null) {
      throw new UnsupportedTransactionException(
          entry
              + ": MCI TCP 전문 레이아웃 "
              + edge.get("mci.layout")
              + " 을 그래프에서 못 찾았다(mci/layout/*.xml)");
    }
    String rsp = edge.get("mci.layout.response");
    Telegram response = layout(rsp);
    if (rsp != null && response == null) {
      throw new UnsupportedTransactionException(
          entry + ": MCI TCP 응답 레이아웃 " + rsp + " 을 그래프에서 못 찾았다(mci/layout/*.xml)");
    }
    return new Boundary(
        kind, code, request, response == null ? null : channelReads(rsp, response), channel);
  }

  /** 전문 레이아웃 id({@code telegram.id}) → 레이아웃(D-055 게이트웨이 사례도 쓴다). 없으면 거절. */
  Telegram telegram(String id) {
    return layout(id);
  }

  private Telegram layout(String id) {
    CodeNode n = layoutNode(id);
    return n == null ? null : Telegram.of(n);
  }

  private CodeNode layoutNode(String id) {
    if (id == null) {
      return null;
    }
    for (CodeNode n : graph.nodes().values()) {
      if ("telegram.layout".equals(n.attributes().get("container.type"))
          && id.equals(n.attributes().get("telegram.id"))) {
        return n;
      }
    }
    return null;
  }

  /**
   * 채널이 응답을 자르는 모양(D-033): 응답 레이아웃에 기댄 채널 메서드(DEPENDS_ON {@code telegram.read.open})가 마지막 필드를 끝까지
   * 읽으면 레이아웃을 넘는 바이트도 그 필드 값이다. 그런 엣지가 없으면 레이아웃 길이대로 자른다고 본다(D-031).
   */
  private Telegram channelReads(String id, Telegram response) {
    String to = layoutNode(id).id();
    for (CodeEdge e : graph.edges()) {
      String open = e.attributes().get("telegram.read.open");
      if (e.kind() == EdgeKind.DEPENDS_ON
          && e.to().equals(to)
          && open != null
          && !response.fields().isEmpty()
          && response.fields().get(response.fields().size() - 1).name().equals(open)) {
        return response.readingRest(open);
      }
    }
    return response;
  }

  /** 경계를 부른 파일의 모듈. 소스 밖이거나 모듈 표지가 없으면 null(채널 판정은 근사로 돌아간다). */
  private Path channelModule(String location) {
    if (location == null) {
      return null;
    }
    Path f = root.resolve(SliceBuilder.file(location)).normalize();
    if (!f.startsWith(root) || !Files.isRegularFile(f)) {
      return null;
    }
    try {
      return SliceBuilder.module(root, f);
    } catch (UnsupportedTransactionException e) {
      return null;
    }
  }

  /**
   * MCI TCP 거래의 입력 키 = 전문 레이아웃 필드(순서대로) — 수신부는 레이아웃에 있는 필드만, 늘 모두 넘긴다. 컬럼·숫자 여부는 백엔드 원문에서 찾은 같은 이름
   * 키를 따르고, 숫자 필드(형식 N)는 숫자 키다.
   */
  static List<InputKey> telegramInputs(Telegram t, List<InputKey> fromSource) {
    Map<String, InputKey> by = new LinkedHashMap<>();
    fromSource.forEach(k -> by.put(k.name(), k));
    List<InputKey> out = new ArrayList<>();
    for (Telegram.Field f : t.fields()) {
      InputKey k = by.get(f.name());
      out.add(
          new InputKey(
              f.name(), k == null ? null : k.column(), f.numeric() || (k != null && k.numeric())));
    }
    return out;
  }
}
