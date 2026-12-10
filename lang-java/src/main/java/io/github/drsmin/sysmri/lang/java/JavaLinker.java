package io.github.drsmin.sysmri.lang.java;

import io.github.drsmin.sysmri.core.model.CodeEdge;
import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.EdgeKind;
import io.github.drsmin.sysmri.core.model.EdgeOrigin;
import io.github.drsmin.sysmri.core.model.NodeKind;
import io.github.drsmin.sysmri.core.spi.LanguageAnalyzer.Result;
import io.github.drsmin.sysmri.lang.java.JavaModel.CallSite;
import io.github.drsmin.sysmri.lang.java.JavaModel.MethodDecl;
import io.github.drsmin.sysmri.lang.java.JavaModel.ParsedFile;
import io.github.drsmin.sysmri.lang.java.JavaModel.TypeDecl;
import io.github.drsmin.sysmri.lang.java.TypeIndex.Target;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * 마지막 단계: 해석된 파일 전부를 이어 노드·엣지를 만든다(D-016).
 *
 * <ul>
 *   <li>노드: 파일 {@code file:<경로>}(CONTAINER), 타입 {@code java:<FQCN>}(TYPE), 메서드 {@code
 *       java:<FQCN>#<이름>} (FUNCTION). 한 타입 안에 같은 이름이 둘 이상이면(오버로드) 모두 {@code #<이름>(<매개변수 단순
 *       타입>,...)}
 *   <li>엣지: CONTAINS(파일→타입, 바깥→중첩 타입, 타입→메서드), CALLS(소스 안 메서드끼리만, 같은 쌍은 첫 호출 지점 하나)
 * </ul>
 */
final class JavaLinker {

  static final String LANGUAGE = "java";

  /** CALLS·EXECUTES 속성: 반복 몸체 안 호출 지점(파일:줄, D-102). SQL 튜닝 소견의 N+1 의심 재료. */
  static final String LOOP = "java.loop";

  private final TypeIndex index;
  private final CallResolver resolver;
  // 레코드 equals 는 값 비교라, 다른 타입의 똑같은 선언(같은 줄·같은 몸체)이 겹친다 → 객체 동일성으로 찾는다.
  private final Map<MethodDecl, String> methodIds = new IdentityHashMap<>();
  private final Set<String> usedIds = new HashSet<>();
  private final List<CodeNode> nodes = new ArrayList<>();
  private final Map<CodeEdge.Key, CodeEdge> edges = new LinkedHashMap<>();
  private final List<VirtualCall> virtualCalls = new ArrayList<>();

  /**
   * 인터페이스·추상 메서드로 간 호출(D-018). 구현체 연결은 {@link Dispatcher} 가 빈 정의를 보고 한다.
   *
   * @param from 부른 메서드 id
   * @param caller 부른 메서드가 있는 타입
   * @param target 정적 타입으로 풀린 대상(인터페이스·추상 메서드)
   * @param location 호출 지점
   */
  record VirtualCall(String from, TypeDecl caller, CallSite call, Target target, String location) {}

  private JavaLinker(List<ParsedFile> files) {
    this.index = new TypeIndex(files);
    this.resolver = new CallResolver(index);
  }

  static Result link(List<ParsedFile> files) {
    return linked(files).result();
  }

  /** 노드·CALLS 까지 이은 상태. {@link WebLinker} 가 타입 표와 메서드 id 를 이어 쓴다. */
  static JavaLinker linked(List<ParsedFile> files) {
    JavaLinker linker = new JavaLinker(files);
    for (ParsedFile file : files) {
      linker.declare(file);
    }
    for (ParsedFile file : files) {
      linker.connectCalls(file);
    }
    return linker;
  }

  Result result() {
    return new Result(nodes, List.copyOf(edges.values()));
  }

  TypeIndex index() {
    return index;
  }

  /** 인터페이스·추상 메서드로 간 호출(원문 순). */
  List<VirtualCall> virtualCalls() {
    return virtualCalls;
  }

  /** 호출 지점의 대상(정적 타입 풀이). */
  List<Target> targets(CallSite call, TypeDecl from) {
    return resolver.resolve(call, from);
  }

  static boolean isVirtual(Target t) {
    if (t.method().has(JavaFileParser.Flags.STATIC)) {
      return false;
    }
    return t.owner().kind().equals("interface") || t.method().has(JavaFileParser.Flags.ABSTRACT);
  }

  /** 메서드 노드 id. 노드를 만들지 않은 메서드(중복 오버로드·중복 타입)는 null. */
  String methodId(MethodDecl method) {
    return methodIds.get(method);
  }

  private void declare(ParsedFile file) {
    String fileId = "file:" + file.path();
    String fileName = file.path().substring(file.path().lastIndexOf('/') + 1);
    nodes.add(
        new CodeNode(
            fileId,
            NodeKind.CONTAINER,
            LANGUAGE,
            fileName,
            file.path() + ":1",
            Map.of("java.package", file.packageName())));
    for (TypeDecl type : file.types()) {
      if (!index.owns(file, type)) {
        continue; // 같은 FQCN 이 앞 파일에 있다. 먼저 나온 것이 이긴다(TypeIndex#duplicates).
      }
      String typeId = typeId(type.fqcn());
      nodes.add(typeNode(file, type));
      contains(type.outer() == null ? fileId : typeId(type.outer()), typeId);
      Map<String, Integer> sameName = new HashMap<>();
      type.members().methods().forEach(m -> sameName.merge(m.name(), 1, Integer::sum));
      for (MethodDecl method : type.members().methods()) {
        String id = methodId(type, method, sameName.get(method.name()) > 1);
        if (!usedIds.add(id)) {
          continue; // 단순 타입 이름까지 같은 오버로드(드묾): 첫 것만 남긴다.
        }
        methodIds.put(method, id);
        nodes.add(methodNode(file, type, method, id));
        contains(typeId, id);
      }
    }
  }

  private void connectCalls(ParsedFile file) {
    for (TypeDecl type : file.types()) {
      if (!index.owns(file, type)) {
        continue;
      }
      for (MethodDecl method : type.members().methods()) {
        String from = methodIds.get(method);
        if (from == null) {
          continue;
        }
        for (CallSite call : method.calls()) {
          List<Target> targets = resolver.resolve(call, type);
          for (Target target : targets) {
            String to = methodIds.get(target.method());
            if (to != null) {
              String location = file.path() + ":" + call.line();
              addCall(
                  from,
                  to,
                  location,
                  targets.size() > 1,
                  method.inLoop(call.line()) ? file.path() + ":" + call.line() : null);
              if (isVirtual(target)) {
                virtualCalls.add(new VirtualCall(from, type, call, target, location));
              }
            }
          }
        }
      }
    }
  }

  /**
   * @param loop 반복 몸체 안 호출 지점(파일:줄, D-102). 아니면 null. 같은 대상을 반복 밖·안에서 모두 부르면 첫 호출 위치에 이 값만 더한다
   */
  private void addCall(String from, String to, String location, boolean ambiguous, String loop) {
    Map<String, String> attrs = new TreeMap<>();
    attrs.put("location", location);
    if (ambiguous) {
      attrs.put("java.resolution", "ambiguous");
    }
    if (loop != null) {
      attrs.put(LOOP, loop);
    }
    putEdge(edges, new CodeEdge(from, to, EdgeKind.CALLS, EdgeOrigin.STATIC, attrs));
  }

  /**
   * 첫 근거 위치를 남기고 넣는다(호출 지점은 원문 순서로 들어온다). 뒤 것이 반복 몸체 안({@value #LOOP})이고 앞 것은 아니면 그 값만 더한다(D-102).
   */
  static void putEdge(Map<CodeEdge.Key, CodeEdge> edges, CodeEdge e) {
    CodeEdge had = edges.putIfAbsent(e.key(), e);
    String loop = e.attributes().get(LOOP);
    if (had != null && loop != null && !had.attributes().containsKey(LOOP)) {
      Map<String, String> merged = new TreeMap<>(had.attributes());
      merged.put(LOOP, loop);
      edges.put(e.key(), new CodeEdge(e.from(), e.to(), e.kind(), e.origin(), merged));
    }
  }

  private void contains(String from, String to) {
    CodeEdge edge = new CodeEdge(from, to, EdgeKind.CONTAINS);
    edges.putIfAbsent(edge.key(), edge);
  }

  private CodeNode typeNode(ParsedFile file, TypeDecl type) {
    Map<String, String> attrs = new TreeMap<>();
    attrs.put("java.kind", type.kind());
    List<String> sup = new ArrayList<>();
    for (String raw : type.supertypes()) {
      String resolved = index.resolve(raw, type);
      sup.add(resolved == null ? raw : resolved);
    }
    if (!sup.isEmpty()) {
      attrs.put("java.supertypes", String.join(",", sup));
    }
    String simple = type.fqcn().substring(type.fqcn().lastIndexOf('.') + 1);
    return new CodeNode(
        typeId(type.fqcn()),
        NodeKind.TYPE,
        LANGUAGE,
        simple,
        file.path() + ":" + type.line(),
        attrs);
  }

  private static CodeNode methodNode(ParsedFile file, TypeDecl type, MethodDecl method, String id) {
    Map<String, String> attrs = new TreeMap<>();
    attrs.put("java.signature", method.name() + "(" + String.join(", ", method.paramTypes()) + ")");
    if (method.returnType() != null) {
      attrs.put("java.returns", method.returnType());
    }
    for (String flag : method.flags()) {
      attrs.put("java." + flag, "true");
    }
    String simple = type.fqcn().substring(type.fqcn().lastIndexOf('.') + 1);
    return new CodeNode(
        id,
        NodeKind.FUNCTION,
        LANGUAGE,
        simple + "." + method.name(),
        file.path() + ":" + method.line(),
        attrs);
  }

  static String typeId(String fqcn) {
    return LANGUAGE + ":" + fqcn;
  }

  private static String methodId(TypeDecl type, MethodDecl method, boolean overloaded) {
    String base = typeId(type.fqcn()) + "#" + method.name();
    if (!overloaded) {
      return base;
    }
    List<String> simple = new ArrayList<>();
    for (String p : method.paramTypes()) {
      simple.add(p.substring(p.lastIndexOf('.') + 1));
    }
    return base + "(" + String.join(",", simple) + ")";
  }
}
