package io.github.drsmin.sysmri.lang.java;

import io.github.drsmin.sysmri.core.model.CodeEdge;
import io.github.drsmin.sysmri.core.model.EdgeKind;
import io.github.drsmin.sysmri.core.model.EdgeOrigin;
import io.github.drsmin.sysmri.lang.java.JavaLinker.VirtualCall;
import io.github.drsmin.sysmri.lang.java.JavaModel.FieldRef;
import io.github.drsmin.sysmri.lang.java.JavaModel.NameRef;
import io.github.drsmin.sysmri.lang.java.JavaModel.Receiver;
import io.github.drsmin.sysmri.lang.java.JavaModel.This;
import io.github.drsmin.sysmri.lang.java.JavaModel.TypeDecl;
import io.github.drsmin.sysmri.lang.java.TypeIndex.Target;
import io.github.drsmin.sysmri.lang.java.WebModel.Bean;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * 다형성 해석(D-018): 인터페이스·추상 메서드로 간 호출을 구현 메서드로 잇는 CALLS 를 더한다. 인터페이스 메서드로 가는 CALLS(D-016)는 그대로 두고, 부른
 * 메서드 → 구현 메서드 엣지에 고른 근거와 신뢰도를 붙인다.
 *
 * <ol>
 *   <li><b>주입</b>({@code java.dispatch=injected}, {@code confidence=high}): 수신자가 필드이고 그 필드에 들어갈 빈을
 *       안다 — Spring XML {@code <property name=필드 ref=빈>}(호출한 타입·하위 타입의 빈),
 *       {@code @Qualifier}·{@code @Resource(name)}, 이름 없는 {@code @Resource}·{@code @Autowired} 는 같은
 *       이름 빈 → 타입이 맞는 빈이 하나일 때
 *   <li><b>단일 구현</b>({@code single}, {@code medium}): 주입 정보가 없고 소스 안 구현이 하나
 *   <li><b>후보</b>({@code candidate}, {@code low}, {@code java.candidates=N}): 구현이 여럿이고 고를 근거가 없다 —
 *       예: ref 가 {@code ${...}} 설정값. 영향 분석은 재현율이 먼저라 모두 잇고 신뢰도로 구분한다
 * </ol>
 *
 * 공통 속성: {@code location}(호출 지점), {@code java.via}(인터페이스 메서드 id), 주입이면 {@code java.bean}, 풀 수 없는
 * ref 면 {@code java.bean.ref}.
 */
final class Dispatcher {

  static final String INJECTED = "injected";
  static final String SINGLE = "single";
  static final String CANDIDATE = "candidate";

  private static final Set<String> BY_TYPE = Set.of("Autowired", "Inject", "Resource");

  private final JavaLinker java;
  private final TypeIndex index;
  private final Map<String, String> beanClasses;
  private final List<Bean> xmlBeans;

  /** 고른 빈 하나. */
  private record Choice(String bean, String className) {}

  /** 주입 해석 결과: 고른 빈들, 또는 풀지 못한 ref(설정값 자리표시자 등). */
  private record Injection(List<Choice> choices, String unresolvedRef) {}

  /**
   * @param beanClasses 빈 이름 → 클래스(XML 이 먼저, 스테레오타입 어노테이션 다음)
   * @param xmlBeans XML 빈 정의(주입 속성 포함)
   */
  Dispatcher(JavaLinker java, Map<String, String> beanClasses, List<Bean> xmlBeans) {
    this.java = java;
    this.index = java.index();
    this.beanClasses = beanClasses;
    this.xmlBeans = xmlBeans;
  }

  List<CodeEdge> edges() {
    Map<CodeEdge.Key, CodeEdge> out = new LinkedHashMap<>();
    for (VirtualCall v : java.virtualCalls()) {
      for (CodeEdge e : dispatch(v)) {
        out.putIfAbsent(e.key(), e);
      }
    }
    return List.copyOf(out.values());
  }

  private List<CodeEdge> dispatch(VirtualCall v) {
    String iface = v.target().owner().fqcn();
    String via = java.methodId(v.target().method());
    String field = field(v.call().receiver(), v.caller());
    Injection inj = field == null ? null : injection(v.caller(), field, iface);
    if (inj != null && !inj.choices().isEmpty()) {
      return injected(v, via, inj);
    }
    return candidates(v, via, iface, inj == null ? null : inj.unresolvedRef());
  }

  private List<CodeEdge> injected(VirtualCall v, String via, Injection inj) {
    List<CodeEdge> edges = new ArrayList<>();
    for (Choice c : inj.choices()) {
      for (String to : implementations(c.className(), v)) {
        Map<String, String> attrs = attrs(v, via, INJECTED, "high");
        attrs.put("java.bean", c.bean());
        edges.add(edge(v.from(), to, attrs));
      }
    }
    return edges;
  }

  /** 주입 근거 없음: 소스 안 구현 전부. 하나면 single·medium, 여럿이면 candidate·low. */
  private List<CodeEdge> candidates(VirtualCall v, String via, String iface, String unresolvedRef) {
    List<CodeEdge> edges = new ArrayList<>();
    Set<String> impls = new LinkedHashSet<>();
    for (TypeDecl t : index.types()) {
      if (!t.kind().equals("interface")
          && !t.fqcn().equals(iface)
          && index.isSubtype(t.fqcn(), iface)) {
        impls.addAll(implementations(t.fqcn(), v));
      }
    }
    String kind = impls.size() == 1 ? SINGLE : CANDIDATE;
    for (String to : impls) {
      Map<String, String> attrs = attrs(v, via, kind, impls.size() == 1 ? "medium" : "low");
      if (impls.size() > 1) {
        attrs.put("java.candidates", Integer.toString(impls.size()));
      }
      if (unresolvedRef != null) {
        attrs.put("java.bean.ref", unresolvedRef);
      }
      edges.add(edge(v.from(), to, attrs));
    }
    return edges;
  }

  /** 수신자가 필드면 그 이름: {@code x.foo()}(지역 변수가 아닌 이름)·{@code this.x.foo()}. */
  private String field(Receiver r, TypeDecl caller) {
    if (r instanceof NameRef n) {
      for (TypeDecl t = caller; t != null; t = index.type(t.outer())) {
        if (index.hasField(t.fqcn(), n.name())) {
          return n.name();
        }
      }
    }
    if (r instanceof FieldRef f && f.owner() instanceof This) {
      return index.hasField(caller.fqcn(), f.field()) ? f.field() : null;
    }
    return null;
  }

  /** 필드에 들어갈 빈: XML setter 주입 → 필드 어노테이션. 근거가 없으면 null. */
  private Injection injection(TypeDecl caller, String field, String iface) {
    Injection xml = xmlInjection(caller, field, iface);
    return xml != null ? xml : annotationInjection(caller, field, iface);
  }

  /** 호출한 타입(또는 하위 타입) 빈의 {@code <property name=field ref>}. 없으면 null. */
  private Injection xmlInjection(TypeDecl caller, String field, String iface) {
    List<Choice> xml = new ArrayList<>();
    String unresolved = null;
    for (Bean b : xmlBeans) {
      String ref = b.refs().get(field);
      if (ref == null || index.type(b.className()) == null) {
        continue;
      }
      if (!index.isSubtype(b.className(), caller.fqcn())) {
        continue;
      }
      Choice c = choice(ref, iface);
      if (c != null) {
        xml.add(c);
      } else {
        unresolved = ref;
      }
    }
    return xml.isEmpty() && unresolved == null ? null : new Injection(xml, unresolved);
  }

  /** {@code @Qualifier}·{@code @Named}·{@code @Resource(name)} → 이름 없는 주입 어노테이션은 필드 이름 → 타입. */
  private Injection annotationInjection(TypeDecl caller, String field, String iface) {
    TypeDecl owner = index.fieldOwner(caller.fqcn(), field);
    Map<String, List<String>> ann =
        owner == null ? Map.of() : owner.members().fieldAnnotations().getOrDefault(field, Map.of());
    for (String named : List.of("Qualifier", "Named", "Resource")) {
      List<String> values = ann.get(named);
      if (values != null && !values.isEmpty() && !values.get(0).isBlank()) {
        Choice c = choice(values.get(0), iface);
        return c == null
            ? new Injection(List.of(), values.get(0))
            : new Injection(List.of(c), null);
      }
    }
    if (ann.keySet().stream().noneMatch(BY_TYPE::contains)) {
      return null;
    }
    Choice byName = choice(field, iface);
    if (byName != null) {
      return new Injection(List.of(byName), null);
    }
    List<Choice> byType = byType(iface);
    return byType.size() == 1 ? new Injection(byType, null) : null;
  }

  /** 인터페이스의 하위 타입인 빈(클래스별 하나). */
  private List<Choice> byType(String iface) {
    List<Choice> byType = new ArrayList<>();
    beanClasses.forEach(
        (name, cls) -> {
          if (index.type(cls) != null
              && index.isSubtype(cls, iface)
              && byType.stream().noneMatch(c -> c.className().equals(cls))) {
            byType.add(new Choice(name, cls));
          }
        });
    return byType;
  }

  /** 빈 이름이 소스 안 클래스이고 인터페이스의 하위 타입이면 고른다. */
  private Choice choice(String bean, String iface) {
    String cls = beanClasses.get(bean);
    if (cls == null || index.type(cls) == null || !index.isSubtype(cls, iface)) {
      return null;
    }
    return new Choice(bean, cls);
  }

  /** 클래스에서 호출을 받는 구체 메서드(자기 → 상위 순). 추상이면 없음. */
  private List<String> implementations(String cls, VirtualCall v) {
    List<String> out = new ArrayList<>();
    for (Target t : index.methods(cls, v.call().name(), v.call().argCount())) {
      if (JavaLinker.isVirtual(t)) {
        continue;
      }
      String id = java.methodId(t.method());
      if (id != null && !out.contains(id)) {
        out.add(id);
      }
    }
    return out;
  }

  private static Map<String, String> attrs(
      VirtualCall v, String via, String kind, String confidence) {
    Map<String, String> attrs = new TreeMap<>();
    attrs.put("location", v.location());
    attrs.put("java.dispatch", kind);
    attrs.put("confidence", confidence);
    if (via != null) {
      attrs.put("java.via", via);
    }
    return attrs;
  }

  private static CodeEdge edge(String from, String to, Map<String, String> attrs) {
    return new CodeEdge(from, to, EdgeKind.CALLS, EdgeOrigin.STATIC, attrs);
  }
}
