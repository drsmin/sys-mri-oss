package io.github.drsmin.sysmri.lang.java;

import com.github.javaparser.ast.Node;
import com.github.javaparser.ast.body.CallableDeclaration;
import com.github.javaparser.ast.body.MethodDeclaration;
import com.github.javaparser.ast.body.TypeDeclaration;
import com.github.javaparser.ast.body.VariableDeclarator;
import com.github.javaparser.ast.expr.AssignExpr;
import com.github.javaparser.ast.expr.BinaryExpr;
import com.github.javaparser.ast.expr.Expression;
import com.github.javaparser.ast.expr.FieldAccessExpr;
import com.github.javaparser.ast.expr.LambdaExpr;
import com.github.javaparser.ast.expr.MethodCallExpr;
import com.github.javaparser.ast.expr.ObjectCreationExpr;
import com.github.javaparser.ast.stmt.ReturnStmt;
import io.github.drsmin.sysmri.lang.java.JavaModel.ValueRef;
import io.github.drsmin.sysmri.lang.java.JavaModel.ViewCall;
import io.github.drsmin.sysmri.lang.java.JavaModel.ViewName;
import io.github.drsmin.sysmri.lang.java.JavaModel.ViewPart;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 핸들러가 고르는 뷰 이름(D-055 → D-058). 리터럴만이 아니라 지역 변수(선언·대입 전부)·상수({@code VIEW}·{@code Views.LIST})·삼항 두
 * 갈래·문자열 덧셈·도우미 메서드의 반환까지 따라가 후보를 모은다(다른 클래스 도우미는 D-059, 연결 때 푼다). 상수 값은 다른 파일에 있을 수 있어 {@link
 * ValueRef} 조각으로 남기고 연결 때 푼다. 매개변수·메서드 결과·필드(상수 아님)처럼 실행해야 아는 값은 버린다 — 틀린 화면보다 빈 칸이 낫다.
 */
final class ViewNames {

  /** 한 식에서 나오는 후보 상한(삼항·덧셈이 겹쳐 폭발하지 않게). */
  private static final int MAX_ALTERNATIVES = 16;

  private static final int MAX_DEPTH = 4;

  private final CallableDeclaration<?> callable;
  private final TypeDeclaration<?> owner;

  private ViewNames(CallableDeclaration<?> callable) {
    this.callable = callable;
    this.owner =
        (TypeDeclaration<?>)
            callable.getParentNode().filter(TypeDeclaration.class::isInstance).orElse(null);
  }

  /**
   * 뷰 후보: 반환 타입이 String 이면 {@code return 식}, 어디서든 {@code new ModelAndView(식, …)}·{@code
   * setViewName(식)}. 원문 순서·중복 없음.
   */
  static List<ViewName> of(CallableDeclaration<?> callable, String returns) {
    ViewNames v = new ViewNames(callable);
    Map<String, ViewName> out = new LinkedHashMap<>();
    if ("String".equals(returns)) {
      v.returns(callable, 0).forEach(n -> out.putIfAbsent(n.key(), n));
    }
    for (ObjectCreationExpr c : callable.findAll(ObjectCreationExpr.class)) {
      if (c.getType().getNameAsString().equals("ModelAndView") && !c.getArguments().isEmpty()) {
        v.values(c.getArgument(0), c, 0).forEach(n -> out.putIfAbsent(n.key(), n));
      }
    }
    for (MethodCallExpr c : callable.findAll(MethodCallExpr.class)) {
      if (c.getNameAsString().equals("setViewName") && c.getArguments().size() == 1) {
        v.values(c.getArgument(0), c, 0).forEach(n -> out.putIfAbsent(n.key(), n));
      }
    }
    return List.copyOf(out.values());
  }

  /** 메서드 몸체의 return 식 후보(람다 안 return 은 다른 메서드다). */
  private List<ViewName> returns(CallableDeclaration<?> m, int depth) {
    List<ViewName> out = new ArrayList<>();
    for (ReturnStmt r : m.findAll(ReturnStmt.class)) {
      if (insideLambda(r, m)) {
        continue;
      }
      r.getExpression().ifPresent(e -> add(out, values(e, r, depth)));
    }
    return out;
  }

  /** 식 → 뷰 이름 후보(각 후보는 조각의 이어 붙임). 모르면 빈 목록. */
  private List<ViewName> values(Expression e, Node at, int depth) {
    if (depth > MAX_DEPTH) {
      return List.of();
    }
    int line = JavaFileParser.line(e);
    if (e.isStringLiteralExpr()) {
      return List.of(one(new ValueRef(e.asStringLiteralExpr().asString(), null, null, line)));
    }
    if (e.isEnclosedExpr()) {
      return values(e.asEnclosedExpr().getInner(), at, depth);
    }
    if (e.isCastExpr()) {
      return values(e.asCastExpr().getExpression(), at, depth);
    }
    if (e.isConditionalExpr()) {
      List<ViewName> out = new ArrayList<>();
      add(out, values(e.asConditionalExpr().getThenExpr(), at, depth));
      add(out, values(e.asConditionalExpr().getElseExpr(), at, depth));
      return out;
    }
    if (e.isBinaryExpr() && e.asBinaryExpr().getOperator() == BinaryExpr.Operator.PLUS) {
      return concat(
          values(e.asBinaryExpr().getLeft(), at, depth),
          values(e.asBinaryExpr().getRight(), at, depth));
    }
    if (e.isNameExpr()) {
      return name(e.asNameExpr().getNameAsString(), line, depth);
    }
    if (e.isFieldAccessExpr()) {
      return field(e.asFieldAccessExpr(), line);
    }
    if (e.isMethodCallExpr()) {
      return helper(e.asMethodCallExpr(), depth);
    }
    return List.of();
  }

  /** {@code this.X}·{@code Views.X}·{@code a.b.Views.X} → 상수 참조. 다른 식의 필드는 모른다. */
  private static List<ViewName> field(FieldAccessExpr f, int line) {
    Expression scope = f.getScope();
    if (scope.isThisExpr()) {
      return List.of(one(new ValueRef(null, null, f.getNameAsString(), line)));
    }
    if (scope.isNameExpr() || scope.isFieldAccessExpr()) {
      return List.of(one(new ValueRef(null, scope.toString(), f.getNameAsString(), line)));
    }
    return List.of();
  }

  /**
   * 이름 하나: 이 메서드의 지역 변수면 선언 초기식·대입 전부의 합, 매개변수면 모름, 아니면 상수 참조(자기·바깥·상위 타입·정적 import 순으로 연결 때 푼다).
   */
  private List<ViewName> name(String name, int line, int depth) {
    if (callable.getParameters().stream().anyMatch(p -> p.getNameAsString().equals(name))) {
      return List.of();
    }
    List<Expression> assigned = new ArrayList<>();
    boolean local = false;
    for (VariableDeclarator d : callable.findAll(VariableDeclarator.class)) {
      if (d.getNameAsString().equals(name) && !insideLambda(d, callable)) {
        local = true;
        d.getInitializer().ifPresent(assigned::add);
      }
    }
    for (AssignExpr a : callable.findAll(AssignExpr.class)) {
      if (a.getOperator() == AssignExpr.Operator.ASSIGN
          && a.getTarget().isNameExpr()
          && a.getTarget().asNameExpr().getNameAsString().equals(name)) {
        assigned.add(a.getValue());
      }
    }
    if (!local) {
      return List.of(one(new ValueRef(null, null, name, line)));
    }
    List<ViewName> out = new ArrayList<>();
    for (Expression a : assigned) {
      add(out, values(a, a, depth + 1));
    }
    return out;
  }

  /**
   * 도우미 메서드의 return 후보. 같은 클래스({@code viewOf(x)}·{@code this.viewOf(x)})면 여기서 바로 펼치고, 다른 클래스(정적
   * {@code Views.of(x)}·필드·지역 변수·매개변수로 받은 객체·상위 타입에서 물려받은 것)면 {@link ViewCall} 로 남겨 연결 때 푼다(D-059).
   * 수신자가 다른 호출의 결과면 모른다.
   */
  private List<ViewName> helper(MethodCallExpr c, int depth) {
    if (owner == null) {
      return List.of();
    }
    Optional<Expression> scope = c.getScope();
    int args = c.getArguments().size();
    if (scope.isEmpty() || scope.get().isThisExpr()) {
      List<ViewName> out = new ArrayList<>();
      boolean found = false;
      for (MethodDeclaration m : owner.getMethodsByName(c.getNameAsString())) {
        if (m.getParameters().size() == args && m != callable) {
          found = true;
          if (m.getType().asString().equals("String")) {
            add(out, new ViewNames(m).returns(m, depth + 1));
          }
        }
      }
      return found ? out : List.of(call(null, c));
    }
    String type = receiverType(scope.get());
    return type == null ? List.of() : List.of(call(type, c));
  }

  /** 수신자 식의 타입 이름: 지역 변수·매개변수·필드면 선언 타입, 그 밖의 이름·{@code a.b.Views} 는 타입 이름 그대로. 모르면 null. */
  private String receiverType(Expression scope) {
    if (scope.isSuperExpr()) {
      return owner instanceof com.github.javaparser.ast.body.ClassOrInterfaceDeclaration k
              && !k.getExtendedTypes().isEmpty()
          ? JavaFileParser.typeName(k.getExtendedTypes(0))
          : null;
    }
    if (scope.isFieldAccessExpr() && scope.asFieldAccessExpr().getScope().isThisExpr()) {
      return fieldType(scope.asFieldAccessExpr().getNameAsString());
    }
    if (scope.isFieldAccessExpr()) {
      return scope.toString();
    }
    if (!scope.isNameExpr()) {
      return null;
    }
    return nameType(scope.asNameExpr().getNameAsString());
  }

  private String nameType(String name) {
    for (com.github.javaparser.ast.body.Parameter p : callable.getParameters()) {
      if (p.getNameAsString().equals(name)) {
        return JavaFileParser.typeName(p.getType());
      }
    }
    for (VariableDeclarator d : callable.findAll(VariableDeclarator.class)) {
      if (d.getNameAsString().equals(name)) {
        return d.getType().isVarType() ? null : JavaFileParser.typeName(d.getType());
      }
    }
    String field = fieldType(name);
    return field != null ? field : name;
  }

  private String fieldType(String name) {
    return owner
        .getFieldByName(name)
        .map(f -> JavaFileParser.typeName(f.getVariable(0).getType()))
        .orElse(null);
  }

  private static ViewName call(String type, MethodCallExpr c) {
    return new ViewName(
        List.of(
            new ViewCall(
                type, c.getNameAsString(), c.getArguments().size(), JavaFileParser.line(c))));
  }

  private static ViewName one(ViewPart part) {
    return new ViewName(List.of(part));
  }

  private static List<ViewName> concat(List<ViewName> left, List<ViewName> right) {
    List<ViewName> out = new ArrayList<>();
    for (ViewName l : left) {
      for (ViewName r : right) {
        List<ViewPart> parts = new ArrayList<>(l.parts());
        parts.addAll(r.parts());
        add(out, List.of(new ViewName(List.copyOf(parts))));
      }
    }
    return out;
  }

  private static void add(List<ViewName> out, List<ViewName> more) {
    for (ViewName n : more) {
      if (out.size() < MAX_ALTERNATIVES && out.stream().noneMatch(o -> o.key().equals(n.key()))) {
        out.add(n);
      }
    }
  }

  private static boolean insideLambda(Node n, Node stop) {
    for (Optional<Node> p = n.getParentNode();
        p.isPresent() && p.get() != stop;
        p = p.get().getParentNode()) {
      if (p.get() instanceof LambdaExpr) {
        return true;
      }
    }
    return false;
  }
}
