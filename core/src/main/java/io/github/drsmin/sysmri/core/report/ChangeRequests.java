package io.github.drsmin.sysmri.core.report;

import io.github.drsmin.sysmri.core.model.CodeEdge;
import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.EdgeKind;
import io.github.drsmin.sysmri.core.model.NodeKind;
import io.github.drsmin.sysmri.core.query.Change;
import io.github.drsmin.sysmri.core.text.Tr;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

/**
 * 변경요청 목록(FR-100 ②)을 그래프 변경으로 푼다. 형식:
 *
 * <ul>
 *   <li>{@code column:TB_ACCOUNT.BALANCE} — 컬럼
 *   <li>{@code table:TB_ACCOUNT} 또는 {@code TB_ACCOUNT} — 테이블 전체
 *   <li>{@code method:<노드 id>}·{@code AccountServiceImpl#getAccountList}·{@code
 *       AccountServiceImpl.getAccountList} — 메서드
 *   <li>{@code url:/account/list.do} — 그 URL 을 받는 코드(ROUTES_TO 의 {@code route.url}) 또는 그 경로의 화면
 *   <li>{@code tx:AC0101} — 그 거래코드·MCI 인터페이스 ID 를 받는 코드
 *   <li>{@code file:<경로>} — 파일 노드 + 그 파일의 메서드·SQL·화면 전부
 *   <li>그 밖에 노드 id 그대로({@code java:…}·{@code jsp:…})
 * </ul>
 *
 * 못 푼 요청은 예외가 아니라 {@link ChangeRequest#resolved()} = false 로 돌려준다 — 리포트의 추적 불가 경고가 된다.
 */
public final class ChangeRequests {

  private final CodeGraph graph;
  private final FileIndex files;

  public ChangeRequests(CodeGraph graph) {
    this.graph = graph;
    this.files = new FileIndex(graph);
  }

  /** 목록 전체. 빈 줄·{@code #} 주석은 건너뛴다. */
  public List<ChangeRequest> resolveAll(List<String> specs) {
    List<ChangeRequest> out = new ArrayList<>();
    for (String s : specs) {
      String t = s.strip();
      if (!t.isEmpty() && !t.startsWith("#")) {
        out.add(resolve(t));
      }
    }
    return out;
  }

  /** 요청 하나. */
  public ChangeRequest resolve(String spec) {
    String s = spec.strip();
    String lower = s.toLowerCase(Locale.ROOT);
    if (lower.startsWith("column:")) {
      return column(s);
    }
    if (lower.startsWith("url:")) {
      return url(s, s.substring(4).strip());
    }
    if (lower.startsWith("tx:")) {
      return transaction(s, s.substring(3).strip());
    }
    if (lower.startsWith("file:") && !graph.nodes().containsKey(s)) {
      return file(s, s.substring(5).strip());
    }
    String id =
        lower.startsWith("method:") || lower.startsWith("node:") ? Change.parse(s).nodeId() : s;
    CodeNode n = graph.nodes().get(id);
    if (n != null) {
      return node(s, n);
    }
    return guess(s, id);
  }

  private ChangeRequest column(String s) {
    Change c;
    try {
      c = Change.parse(s);
    } catch (IllegalArgumentException e) {
      return unresolved(s, ChangeRequest.Kind.COLUMN, e.getMessage());
    }
    if (!graph.nodes().containsKey(c.nodeId())) {
      return unresolved(s, ChangeRequest.Kind.COLUMN, Tr.f("그래프에 없는 테이블: {0}", c.nodeId()));
    }
    return new ChangeRequest(s, ChangeRequest.Kind.COLUMN, List.of(c), Tr.t("컬럼을 쓰는 SQL 에서 시작"));
  }

  private ChangeRequest node(String s, CodeNode n) {
    ChangeRequest.Kind kind =
        switch (n.kind()) {
          case TABLE -> ChangeRequest.Kind.TABLE;
          case FUNCTION -> ChangeRequest.Kind.METHOD;
          case CONTAINER -> ChangeRequest.Kind.FILE;
          default -> ChangeRequest.Kind.NODE;
        };
    if (n.kind() == NodeKind.CONTAINER && n.id().startsWith("file:")) {
      return file(s, FileIndex.file(n.location()));
    }
    return new ChangeRequest(s, kind, List.of(new Change(n.id(), null)), n.name());
  }

  private ChangeRequest url(String s, String url) {
    String u = url.replaceFirst("[?#].*$", "");
    Set<String> ids = new TreeSet<>();
    for (CodeEdge e : graph.edges()) {
      if (e.kind() == EdgeKind.ROUTES_TO && u.equals(e.attributes().get("route.url"))) {
        ids.add(e.to());
      }
    }
    for (CodeNode n : graph.nodes().values()) {
      if (n.kind() == NodeKind.ENTRYPOINT && u.equals(n.attributes().get("web.path"))) {
        ids.add(n.id());
      }
    }
    if (ids.isEmpty()) {
      return unresolved(s, ChangeRequest.Kind.URL, Tr.t("그 URL 을 받는 코드·화면을 그래프에서 못 찾았다"));
    }
    return of(s, ChangeRequest.Kind.URL, ids, Tr.f("URL 을 받는 코드 {0}개", ids.size()));
  }

  private ChangeRequest transaction(String s, String code) {
    Set<String> ids = new TreeSet<>();
    for (CodeEdge e : graph.edges()) {
      if (e.kind() == EdgeKind.ROUTES_TO
          && (code.equals(e.attributes().get("tx.code"))
              || code.equals(e.attributes().get("mci.id")))) {
        ids.add(e.to());
      }
    }
    if (ids.isEmpty()) {
      return unresolved(s, ChangeRequest.Kind.TRANSACTION, Tr.t("그 거래코드로 이어진 코드가 그래프에 없다"));
    }
    return of(s, ChangeRequest.Kind.TRANSACTION, ids, Tr.f("거래를 받는 코드 {0}개", ids.size()));
  }

  /** 파일 노드 + 그 파일의 변경 가능한 노드 전부. */
  ChangeRequest file(String s, String path) {
    Optional<String> f = files.resolve(path);
    if (f.isEmpty()) {
      return unresolved(s, ChangeRequest.Kind.FILE, Tr.f("분석 대상에 없는 파일: {0}", path));
    }
    Set<String> ids = new LinkedHashSet<>();
    files.container(f.get()).ifPresent(n -> ids.add(n.id()));
    files.nodesIn(f.get()).forEach(l -> ids.add(l.node().id()));
    if (ids.isEmpty()) {
      return unresolved(s, ChangeRequest.Kind.FILE, Tr.f("그 파일에 노드가 없다: {0}", f.get()));
    }
    int inner = files.nodesIn(f.get()).size();
    return of(s, ChangeRequest.Kind.FILE, ids, Tr.f("{0} (안의 노드 {1}개)", f.get(), inner));
  }

  /** {@code Class#method}·{@code Class.method}·테이블 이름. */
  private ChangeRequest guess(String s, String id) {
    String dotted = id.replace('#', '.');
    Set<String> ids = new TreeSet<>();
    for (CodeNode n : graph.nodes().values()) {
      if (n.kind() == NodeKind.FUNCTION
          && (n.name().equals(dotted)
              || n.id().endsWith("." + id)
              || n.id().endsWith("." + id.replace('.', '#')))) {
        ids.add(n.id());
      }
    }
    if (!ids.isEmpty()) {
      return of(s, ChangeRequest.Kind.METHOD, ids, Tr.f("이름이 맞는 메서드 {0}개", ids.size()));
    }
    CodeNode t = graph.nodes().get("table:" + id.toUpperCase(Locale.ROOT));
    if (t != null) {
      return new ChangeRequest(
          s, ChangeRequest.Kind.TABLE, List.of(new Change(t.id(), null)), Tr.t("테이블 전체"));
    }
    return unresolved(s, ChangeRequest.Kind.NODE, Tr.f("그래프에 없는 노드: {0}", id));
  }

  private static ChangeRequest of(String s, ChangeRequest.Kind kind, Set<String> ids, String note) {
    return new ChangeRequest(s, kind, ids.stream().map(i -> new Change(i, null)).toList(), note);
  }

  private static ChangeRequest unresolved(String s, ChangeRequest.Kind kind, String why) {
    return new ChangeRequest(s, kind, List.of(), why);
  }

  FileIndex files() {
    return files;
  }
}
