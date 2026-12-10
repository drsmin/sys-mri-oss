package io.github.drsmin.sysmri.lang.java;

import io.github.drsmin.sysmri.lang.java.JavaFileParser.Flags;
import io.github.drsmin.sysmri.lang.java.JavaModel.MethodDecl;
import io.github.drsmin.sysmri.lang.java.JavaModel.TypeDecl;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 핸들러가 폼 객체(커맨드 객체·{@code @ModelAttribute})로 받는 요청 파라미터(D-057). 매개변수 타입이 소스 안 클래스면 Spring 데이터 바인더처럼
 * setter 속성 이름이 파라미터다. 단순 값 타입(문자열·숫자·날짜·enum·그 배열)만 잇고, 소스 안 클래스 속성은 한 단계 더 들어가 {@code addr.zip}
 * 처럼 점으로 잇는다. 컬렉션·배열·Map 속성은 원소 타입을 보고 {@code items[0].x}·{@code tags}·{@code opts[key]} 로
 * 잇는다(D-058). 같은 컨트롤러·{@code @ControllerAdvice} 의 {@code @InitBinder} 가 정한 허용·금지 필드로 거른다(D-058).
 */
final class FormParams {

  private static final Pattern SETTER = Pattern.compile("set[A-Z0-9_].*");
  private static final int MAX_DEPTH = 2;
  private static final Set<String> COLLECTIONS =
      Set.of(
          "List",
          "Set",
          "Collection",
          "Iterable",
          "ArrayList",
          "LinkedList",
          "HashSet",
          "LinkedHashSet",
          "TreeSet",
          "SortedSet",
          "Vector");
  private static final Set<String> MAPS =
      Set.of("Map", "HashMap", "LinkedHashMap", "TreeMap", "SortedMap", "Hashtable");
  private static final Set<String> SIMPLE =
      Set.of(
          "String",
          "CharSequence",
          "int",
          "long",
          "short",
          "byte",
          "double",
          "float",
          "boolean",
          "char",
          "Integer",
          "Long",
          "Short",
          "Byte",
          "Double",
          "Float",
          "Boolean",
          "Character",
          "BigDecimal",
          "BigInteger",
          "Number",
          "Date",
          "LocalDate",
          "LocalDateTime",
          "LocalTime",
          "MultipartFile");

  private final TypeIndex index;

  /** 지금 모으는 폼 객체의 파라미터. */
  private Set<String> found;

  FormParams(TypeIndex index) {
    this.index = index;
  }

  /**
   * 핸들러의 폼 객체 타입(FQCN) → 바인딩 파라미터 이름(선언 순, 상위 클래스 뒤). 소스에 없는 타입(서블릿·Model·Map 등)이나 setter 가 없는 타입은
   * 뺀다.
   */
  Map<String, List<String>> of(MethodDecl m, TypeDecl owner) {
    Map<String, List<String>> out = new LinkedHashMap<>();
    for (String form : m.formTypes()) {
      int at = form.indexOf('@');
      String name = at < 0 ? form : form.substring(0, at);
      String fqcn = index.resolve(name, owner);
      if (fqcn == null || out.containsKey(fqcn)) {
        continue;
      }
      TypeDecl t = index.type(fqcn);
      if (t == null || !t.kind().equals("class")) {
        continue;
      }
      found = new LinkedHashSet<>();
      properties(fqcn, "", 1, new HashSet<>());
      Set<String> props = found;
      String attr =
          at < 0 ? decapitalize(fqcn.substring(fqcn.lastIndexOf('.') + 1)) : form.substring(at + 1);
      List<String> rules = binderRules(owner, attr);
      props.removeIf(p -> !allowed(rules, p));
      if (!props.isEmpty()) {
        out.put(fqcn, List.copyOf(props));
      }
    }
    return out;
  }

  /**
   * 이 폼 객체(모델 속성 이름 {@code attr})에 걸리는 {@code @InitBinder} 규칙: 컨트롤러와 그 상위 클래스, 그리고 모든
   * {@code @ControllerAdvice}. {@code @InitBinder("x")} 는 이름이 같은 속성에만.
   */
  private List<String> binderRules(TypeDecl owner, String attr) {
    List<TypeDecl> scopes = new ArrayList<>();
    for (TypeDecl t : index.types()) {
      if (t.annotations().containsKey("ControllerAdvice")
          || t.annotations().containsKey("RestControllerAdvice")) {
        scopes.add(t);
      }
    }
    if (owner != null) {
      scopes.add(owner);
      for (String sup : index.supertypes(owner.fqcn())) {
        if (index.type(sup) != null) {
          scopes.add(index.type(sup));
        }
      }
    }
    List<String> rules = new ArrayList<>();
    for (TypeDecl t : scopes) {
      for (MethodDecl b : t.members().methods()) {
        List<String> only = b.annotations().getOrDefault("InitBinder", List.of());
        if (!b.binder().isEmpty() && (only.isEmpty() || only.contains(attr))) {
          rules.addAll(b.binder());
        }
      }
    }
    return rules;
  }

  /**
   * Spring {@code DataBinder.isAllowed}: 허용 패턴이 있으면 그중 하나에 맞아야 하고, 금지 패턴(대소문자 무시)에 맞으면 안 된다. 패턴은
   * {@code PatternMatchUtils.simpleMatch}({@code *} 아무 글자).
   */
  static boolean allowed(List<String> rules, String field) {
    boolean anyAllow = false;
    boolean allow = false;
    for (String r : rules) {
      String pattern = r.substring(1);
      if (r.startsWith("+")) {
        anyAllow = true;
        allow |= simpleMatch(pattern, field);
      } else if (simpleMatch(lower(pattern), lower(field))) {
        return false;
      }
    }
    return !anyAllow || allow;
  }

  private static boolean simpleMatch(String pattern, String text) {
    StringBuilder re = new StringBuilder();
    String[] parts = pattern.split("\\*", -1);
    for (int i = 0; i < parts.length; i++) {
      re.append(i == 0 ? "" : ".*").append(Pattern.quote(parts[i]));
    }
    return Pattern.matches(re.toString(), text);
  }

  private void properties(String fqcn, String prefix, int depth, Set<String> seen) {
    if (!seen.add(fqcn)) {
      return;
    }
    TypeDecl t = index.type(fqcn);
    for (MethodDecl s : t.members().methods()) {
      if (SETTER.matcher(s.name()).matches()
          && s.paramTypes().size() == 1
          && !s.has(Flags.STATIC)) {
        property(t, prefix + decapitalize(s.name().substring(3)), s, depth, seen);
      }
    }
    for (String sup : index.supertypes(fqcn)) {
      if (index.type(sup) != null && index.type(sup).kind().equals("class")) {
        properties(sup, prefix, depth, seen);
      }
    }
  }

  /**
   * setter 하나: 단순 값·enum 이면 이름, 소스 안 클래스면 한 단계 더 들어간다. 컬렉션·배열은 원소가 단순 값이면 이름 그대로(여러 값), 소스 안 클래스면
   * {@code [0]} 을 붙여 들어가고, Map 은 {@code [key]} 를 붙인다.
   */
  private void property(
      TypeDecl owner, String prop, MethodDecl setter, int depth, Set<String> seen) {
    String type = setter.paramTypes().get(0);
    String typeArgs = setter.paramArgs().isEmpty() ? "" : setter.paramArgs().get(0);
    String simple = type.substring(type.lastIndexOf('.') + 1);
    List<String> args = typeArgs.isEmpty() ? List.of() : List.of(typeArgs.split(","));
    if (COLLECTIONS.contains(simple) && args.size() == 1) {
      element(owner, prop, "[0]", args.get(0), depth, seen);
    } else if (MAPS.contains(simple) && args.size() == 2) {
      element(owner, prop, "[key]", args.get(1), depth, seen);
    } else if (type.endsWith("[]")) {
      element(owner, prop, "[0]", type.substring(0, type.length() - 2), depth, seen);
    } else {
      element(owner, prop, "", type, depth, seen);
    }
  }

  /**
   * 값 하나(첨자 {@code subscript} 는 빈 문자열·{@code [0]}·{@code [key]}): 단순 값·enum 이면 이름(Map 은 {@code
   * [key]} 를 붙여서, 리스트·배열은 여러 값이라 이름 그대로), 소스 안 클래스면 첨자를 붙여 한 단계 더 들어간다.
   */
  private void element(
      TypeDecl owner, String prop, String subscript, String type, int depth, Set<String> seen) {
    String leaf = subscript.equals("[key]") ? prop + subscript : prop;
    if (isSimple(type)) {
      found.add(leaf);
      return;
    }
    String nested = index.resolve(type, owner);
    TypeDecl n = nested == null ? null : index.type(nested);
    if (n == null) {
      return;
    }
    if (n.kind().equals("enum")) {
      found.add(leaf);
    } else if (n.kind().equals("class") && depth < MAX_DEPTH) {
      properties(nested, prop + subscript + ".", depth + 1, new HashSet<>(seen));
    }
  }

  private static String lower(String s) {
    return s.toLowerCase(java.util.Locale.ROOT);
  }

  private static boolean isSimple(String type) {
    return SIMPLE.contains(type.substring(type.lastIndexOf('.') + 1));
  }

  /** {@code java.beans.Introspector.decapitalize} 규칙: 앞 두 글자가 대문자면 그대로. */
  static String decapitalize(String name) {
    if (name.isEmpty()) {
      return name;
    }
    if (name.length() > 1
        && Character.isUpperCase(name.charAt(0))
        && Character.isUpperCase(name.charAt(1))) {
      return name;
    }
    return Character.toLowerCase(name.charAt(0)) + name.substring(1);
  }

  /** 노드 속성 {@code http.forms} 한 줄("FQCN: a,b"). */
  static List<String> lines(Map<String, List<String>> forms) {
    List<String> out = new ArrayList<>();
    forms.forEach((k, v) -> out.add(k + ": " + String.join(",", v)));
    return out;
  }
}
