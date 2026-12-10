package io.github.drsmin.sysmri.lang.java;

import com.github.javaparser.ast.body.CallableDeclaration;
import com.github.javaparser.ast.body.Parameter;
import com.github.javaparser.ast.body.TypeDeclaration;
import com.github.javaparser.ast.expr.BinaryExpr;
import com.github.javaparser.ast.expr.ClassExpr;
import com.github.javaparser.ast.expr.Expression;
import com.github.javaparser.ast.expr.MethodCallExpr;
import com.github.javaparser.ast.expr.ObjectCreationExpr;
import com.github.javaparser.ast.expr.UnaryExpr;
import io.github.drsmin.sysmri.lang.java.JavaModel.MethodDecl;
import io.github.drsmin.sysmri.lang.java.JavaModel.TypeDecl;
import io.github.drsmin.sysmri.lang.java.WebModel.Bean;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * 커스텀 인자 리졸버(D-059): {@code HandlerMethodArgumentResolver} 구현이 받는 핸들러 매개변수에 그 리졸버가 읽는 요청 값({@code
 * resolveArgument} 의 {@code getParameter("x")})을 붙이고, 그 매개변수를 폼 객체로 풀지 않는다(리졸버가 기본 바인딩보다 먼저다). 판정
 * 가능한 범위만: {@code supportsParameter} 가 {@code getParameterType()} 과 클래스 리터럴 비교·{@code
 * hasParameterAnnotation(A.class)} 를 {@code ||} 로 이은 것, 등록이 보이는 것(XML 빈 — {@code
 * <mvc:argument-resolvers>}·{@code customArgumentResolvers} — 또는 {@code addArgumentResolvers} 에서
 * {@code new X()}·X 타입 필드). 그 밖은 모른다 — 틀린 연결보다 빈 칸이 낫다.
 */
final class ArgResolvers {

  private static final String RESOLVER = "HandlerMethodArgumentResolver";

  /** 한 리졸버의 판정. */
  record Rule(String resolver, Set<String> types, Set<String> annotations, List<String> params) {}

  /** 핸들러 하나에 리졸버를 댄 결과: 붙일 요청 값·관여한 리졸버·리졸버가 가져가 폼에서 뺄 타입. */
  record Applied(List<String> params, List<String> resolvers, Set<String> taken) {
    static final Applied NONE = new Applied(List.of(), List.of(), Set.of());
  }

  private final TypeIndex index;
  private final List<Rule> rules = new ArrayList<>();

  ArgResolvers(TypeIndex index, List<Bean> xmlBeans) {
    this.index = index;
    Set<String> registered = new LinkedHashSet<>();
    xmlBeans.forEach(b -> registered.add(b.className()));
    for (TypeDecl t : index.types()) {
      for (MethodDecl m : t.members().methods()) {
        for (String f : m.resolverFacts()) {
          if (f.startsWith("reg:")) {
            String fqcn = index.resolve(f.substring(4), t);
            if (fqcn != null) {
              registered.add(fqcn);
            }
          }
        }
      }
    }
    for (String fqcn : registered) {
      TypeDecl t = index.type(fqcn);
      if (t != null && isResolver(t, new LinkedHashSet<>())) {
        rule(t);
      }
    }
  }

  /** 적힌 상위 타입 이름(라이브러리 인터페이스 포함)을 소스 안 상위 타입까지 따라가 리졸버 구현인지. */
  private boolean isResolver(TypeDecl t, Set<String> seen) {
    if (!seen.add(t.fqcn())) {
      return false;
    }
    if (t.supertypes().stream().anyMatch(s -> s.equals(RESOLVER) || s.endsWith("." + RESOLVER))) {
      return true;
    }
    for (String sup : index.supertypes(t.fqcn())) {
      TypeDecl st = index.type(sup);
      if (st != null && isResolver(st, seen)) {
        return true;
      }
    }
    return false;
  }

  private void rule(TypeDecl t) {
    Set<String> types = new LinkedHashSet<>();
    Set<String> annotations = new LinkedHashSet<>();
    List<String> params = new ArrayList<>();
    for (MethodDecl m : t.members().methods()) {
      if (m.name().equals("supportsParameter")) {
        for (String f : m.resolverFacts()) {
          if (f.startsWith("type:")) {
            String fqcn = index.resolve(f.substring(5), t);
            types.add(fqcn == null ? f.substring(5) : fqcn);
          } else if (f.startsWith("ann:")) {
            annotations.add(f.substring(4));
          }
        }
      } else if (m.name().equals("resolveArgument")) {
        params.addAll(m.httpParams());
      }
    }
    if (!types.isEmpty() || !annotations.isEmpty()) {
      rules.add(new Rule(t.fqcn(), types, annotations, List.copyOf(params)));
    }
  }

  /** 핸들러 매개변수마다 맞는 리졸버를 찾는다. */
  Applied apply(MethodDecl m, TypeDecl owner) {
    if (m == null || rules.isEmpty()) {
      return Applied.NONE;
    }
    Set<String> params = new LinkedHashSet<>();
    Set<String> resolvers = new LinkedHashSet<>();
    Set<String> taken = new LinkedHashSet<>();
    for (int i = 0; i < m.paramTypes().size(); i++) {
      String type = index.resolve(m.paramTypes().get(i), owner);
      List<String> marks =
          i < m.paramMarks().size() ? List.of(m.paramMarks().get(i).split(",")) : List.of();
      for (Rule r : rules) {
        if ((type != null && r.types().contains(type))
            || marks.stream().anyMatch(r.annotations()::contains)) {
          params.addAll(r.params());
          resolvers.add(r.resolver());
          if (type != null) {
            taken.add(type);
          }
          break;
        }
      }
    }
    return resolvers.isEmpty()
        ? Applied.NONE
        : new Applied(List.copyOf(params), List.copyOf(resolvers), taken);
  }

  /** 리졸버가 가져간 타입을 폼 객체에서 뺀다. */
  static Map<String, List<String>> withoutTaken(Map<String, List<String>> forms, Applied a) {
    if (a.taken().isEmpty()) {
      return forms;
    }
    Map<String, List<String>> out = new LinkedHashMap<>(forms);
    a.taken().forEach(out::remove);
    return out;
  }

  // ---- 파싱 때 ----

  /** 매개변수 자리별 애노테이션 단순 이름(쉼표). */
  static List<String> paramMarks(CallableDeclaration<?> callable) {
    List<String> out = new ArrayList<>();
    for (Parameter p : callable.getParameters()) {
      out.add(String.join(",", Annotations.of(p).keySet()));
    }
    return List.copyOf(out);
  }

  /**
   * {@code supportsParameter(MethodParameter)} 의 판정·{@code addArgumentResolvers(…)} 의 등록. 그 밖 메서드는
   * 빈 목록.
   */
  static List<String> facts(CallableDeclaration<?> callable) {
    String name = callable.getNameAsString();
    if (name.equals("supportsParameter") && callable.getParameters().size() == 1) {
      return supports(callable);
    }
    if (name.equals("addArgumentResolvers") && callable.getParameters().size() == 1) {
      return registers(callable);
    }
    return List.of();
  }

  private static List<String> supports(CallableDeclaration<?> callable) {
    List<com.github.javaparser.ast.stmt.ReturnStmt> returns =
        callable.findAll(com.github.javaparser.ast.stmt.ReturnStmt.class);
    if (returns.size() != 1 || returns.get(0).getExpression().isEmpty()) {
      return List.of();
    }
    List<String> out = new ArrayList<>();
    return condition(returns.get(0).getExpression().get(), out) ? List.copyOf(out) : List.of();
  }

  /** {@code a || b} 의 각 갈래가 타입 비교·애노테이션 확인이면 true. {@code &&}·{@code !} 는 모른다. */
  private static boolean condition(Expression e, List<String> out) {
    if (e.isEnclosedExpr()) {
      return condition(e.asEnclosedExpr().getInner(), out);
    }
    if (e.isBinaryExpr() && e.asBinaryExpr().getOperator() == BinaryExpr.Operator.OR) {
      return condition(e.asBinaryExpr().getLeft(), out)
          && condition(e.asBinaryExpr().getRight(), out);
    }
    if (e.isUnaryExpr() && e.asUnaryExpr().getOperator() == UnaryExpr.Operator.LOGICAL_COMPLEMENT) {
      return false;
    }
    List<ClassExpr> classes = e.findAll(ClassExpr.class);
    if (classes.size() != 1) {
      return false;
    }
    String cls = JavaFileParser.typeName(classes.get(0).getType());
    if (typeCheck(e)) {
      out.add("type:" + cls);
      return true;
    }
    if (annotationCheck(e)) {
      out.add("ann:" + cls.substring(cls.lastIndexOf('.') + 1));
      return true;
    }
    return false;
  }

  /**
   * {@code p.getParameterType() == X.class}·{@code X.class.equals(…)}·{@code isAssignableFrom(…)}.
   */
  private static boolean typeCheck(Expression e) {
    if (!e.toString().contains("getParameterType()")) {
      return false;
    }
    return e.isBinaryExpr() && e.asBinaryExpr().getOperator() == BinaryExpr.Operator.EQUALS
        || call(e, "equals")
        || call(e, "isAssignableFrom");
  }

  /**
   * {@code p.hasParameterAnnotation(A.class)}·{@code p.getParameterAnnotation(A.class) != null}.
   */
  private static boolean annotationCheck(Expression e) {
    return call(e, "hasParameterAnnotation")
        || e.isBinaryExpr()
            && e.asBinaryExpr().getOperator() == BinaryExpr.Operator.NOT_EQUALS
            && e.toString().contains("getParameterAnnotation(");
  }

  private static boolean call(Expression e, String name) {
    return e.isMethodCallExpr() && e.asMethodCallExpr().getNameAsString().equals(name);
  }

  /** {@code resolvers.add(new X())}·{@code resolvers.add(x)}(X 타입 필드) → {@code reg:X}. */
  private static List<String> registers(CallableDeclaration<?> callable) {
    Set<String> out = new LinkedHashSet<>();
    for (ObjectCreationExpr c : callable.findAll(ObjectCreationExpr.class)) {
      out.add("reg:" + JavaFileParser.typeName(c.getType()));
    }
    Optional<TypeDeclaration<?>> owner =
        callable
            .getParentNode()
            .filter(TypeDeclaration.class::isInstance)
            .map(n -> (TypeDeclaration<?>) n);
    for (MethodCallExpr c : callable.findAll(MethodCallExpr.class)) {
      for (Expression a : c.getArguments()) {
        String field =
            a.isNameExpr()
                ? a.asNameExpr().getNameAsString()
                : a.isFieldAccessExpr() && a.asFieldAccessExpr().getScope().isThisExpr()
                    ? a.asFieldAccessExpr().getNameAsString()
                    : null;
        if (field != null && owner.isPresent()) {
          owner
              .get()
              .getFieldByName(field)
              .ifPresent(
                  f -> out.add("reg:" + JavaFileParser.typeName(f.getVariable(0).getType())));
        }
      }
    }
    return List.copyOf(out);
  }
}
