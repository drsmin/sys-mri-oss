package io.github.drsmin.sysmri.lang.java;

import io.github.drsmin.sysmri.core.model.CodeEdge;
import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.EdgeKind;
import io.github.drsmin.sysmri.core.model.NodeKind;
import io.github.drsmin.sysmri.lang.java.JavaModel.MethodDecl;
import io.github.drsmin.sysmri.lang.java.JavaModel.ParsedFile;
import io.github.drsmin.sysmri.lang.java.JavaModel.TypeDecl;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * 화면이 아닌 진입점(D-093). ① 화면이 없는 REST·JSON 백엔드의 핸들러 → {@code api:<경로>} ② Quartz 잡·Spring Batch 태스클릿 →
 * {@code batch:<클래스>}. 노드·엣지는 {@link Sink} 로 {@link WebLinker} 에 넣는다.
 */
final class EntryPoints {

  /** 배치 잡 진입 타입(단순 이름). Quartz {@code Job}·{@code QuartzJobBean}, Spring Batch {@code Tasklet}. */
  private static final Set<String> JOB_TYPES =
      Set.of("Job", "InterruptableJob", "StatefulJob", "QuartzJobBean", "Tasklet");

  private static final Set<String> JOB_METHODS = Set.of("execute", "executeInternal");

  record Handler(String module, String pattern, String methodId, List<String> verbs) {}

  interface Sink {
    boolean entry(
        String id,
        String name,
        String where,
        String type,
        String webPath,
        Map<String, String> attrs);

    void routes(String from, String to, String where, Map<String, String> attrs);
  }

  private EntryPoints() {}

  /**
   * 화면이 부르지 않는 핸들러 = 바깥(따로 배포한 SPA·모바일 앱·다른 시스템)이 부르는 API 진입점. 노드 {@code api:<경로>}(같은 경로 핸들러가 여럿이면
   * {@code api:<경로>#<메서드>}), {@code entry.type=api}, ROUTES_TO 핸들러. 화면이 핸들러를 하나라도 부르는 시스템(화면 주도)에서는
   * 클래스 단위로 본다(D-105): {@code @RestController}(또는 클래스에 {@code @ResponseBody})이고 화면이 그 클래스의 핸들러를 하나도
   * 안 부르는 클래스만 API 다 — 화면 컨트롤러({@code @Controller})의 안 불린 핸들러는 거래 게이트웨이({@code /tx.do})·리다이렉트 대상이
   * 대부분이라 거래로 세면 틀린다.
   */
  static void api(
      List<CodeNode> nodes,
      Collection<CodeEdge> edges,
      List<Handler> handlers,
      Map<String, MethodDecl> methods,
      Map<String, ParsedFile> files,
      Sink sink) {
    Set<String> allowed = apiClasses(handlers, reached(nodes, edges), methods, files);
    if (allowed != null && allowed.isEmpty()) {
      return;
    }
    Map<String, Long> perPattern = new HashMap<>();
    handlers.forEach(h -> perPattern.merge(h.module() + " " + h.pattern(), 1L, Long::sum));
    Set<String> done = new HashSet<>();
    for (Handler h : handlers) {
      ParsedFile f = files.get(h.methodId());
      MethodDecl m = methods.get(h.methodId());
      if (f == null
          || m == null
          || (allowed != null && !allowed.contains(owner(h.methodId())))
          || !done.add(h.pattern() + " " + h.methodId())) {
        continue;
      }
      String path = h.pattern().isEmpty() ? "/" : h.pattern();
      boolean shared = perPattern.get(h.module() + " " + h.pattern()) > 1;
      String id = "api:" + path + (shared ? "#" + m.name() : "");
      String where = f.path() + ":" + m.line();
      Map<String, String> attrs = new TreeMap<>();
      attrs.put("http.verbs", String.join(",", h.verbs()));
      if (sink.entry(id, String.join(",", h.verbs()) + " " + path, where, "api", path, attrs)) {
        sink.routes(id, h.methodId(), where, Map.of("route.url", path));
      }
    }
  }

  /** 화면 주도 시스템이면 API 로 셀 클래스(화면이 하나도 안 부르는 {@code @RestController}), 아니면 null(= 모든 핸들러, D-105). */
  private static Set<String> apiClasses(
      List<Handler> handlers,
      Set<String> reached,
      Map<String, MethodDecl> methods,
      Map<String, ParsedFile> files) {
    Set<String> touched = new HashSet<>();
    for (Handler h : handlers) {
      if (reached.contains(h.methodId())) {
        touched.add(owner(h.methodId()));
      }
    }
    if (touched.isEmpty()) {
      return null;
    }
    Set<String> out = new HashSet<>();
    for (Handler h : handlers) {
      String cls = owner(h.methodId());
      TypeDecl t = typeOf(files.get(h.methodId()), methods.get(h.methodId()));
      if (!touched.contains(cls) && t != null && restType(t)) {
        out.add(cls);
      }
    }
    return out;
  }

  private static Set<String> reached(List<CodeNode> nodes, Collection<CodeEdge> edges) {
    Set<String> screens = new HashSet<>();
    for (CodeNode n : nodes) {
      if (n.kind() == NodeKind.ENTRYPOINT) {
        screens.add(n.id());
      }
    }
    Set<String> reached = new HashSet<>();
    for (CodeEdge e : edges) {
      if (e.kind() == EdgeKind.ROUTES_TO && screens.contains(e.from())) {
        reached.add(e.to());
      }
    }
    return reached;
  }

  /** 메서드 id({@code java:a.B#m(...)}) 의 클래스 부분. */
  private static String owner(String methodId) {
    int hash = methodId.indexOf('#');
    return hash < 0 ? methodId : methodId.substring(0, hash);
  }

  private static TypeDecl typeOf(ParsedFile f, MethodDecl m) {
    if (f == null || m == null) {
      return null;
    }
    for (TypeDecl t : f.types()) {
      for (MethodDecl x : t.members().methods()) {
        if (x == m) {
          return t;
        }
      }
    }
    return null;
  }

  /** 응답 본문을 바로 돌려주는 컨트롤러 클래스({@code @RestController}·클래스 {@code @ResponseBody}). */
  private static boolean restType(TypeDecl t) {
    return t.annotations().containsKey("RestController")
        || t.annotations().containsKey("ResponseBody");
  }

  /** Quartz 잡·Spring Batch 태스클릿의 실행 메서드 → 배치 진입점 {@code batch:<클래스>}(P06 의 BATCH_JOB). */
  static void batch(ParsedFile file, TypeIndex index, JavaLinker java, Sink sink) {
    for (TypeDecl type : file.types()) {
      if (!index.owns(file, type)
          || type.supertypes().stream()
              .map(EntryPoints::simpleName)
              .noneMatch(JOB_TYPES::contains)) {
        continue;
      }
      for (MethodDecl m : type.members().methods()) {
        String mid = java.methodId(m);
        if (mid != null && JOB_METHODS.contains(m.name())) {
          String id = "batch:" + type.fqcn();
          String where = file.path() + ":" + m.line();
          if (sink.entry(id, simpleName(type.fqcn()), where, "batch", type.fqcn(), Map.of())) {
            sink.routes(id, mid, where, Map.of());
          }
          break;
        }
      }
    }
  }

  private static String simpleName(String name) {
    String raw = name.replaceFirst("<.*$", "");
    return raw.substring(raw.lastIndexOf('.') + 1);
  }
}
