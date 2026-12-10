package io.github.drsmin.sysmri.lang.java;

import com.github.javaparser.ast.Node;
import com.github.javaparser.ast.body.Parameter;
import com.github.javaparser.ast.body.VariableDeclarator;
import com.github.javaparser.ast.expr.BinaryExpr;
import com.github.javaparser.ast.expr.Expression;
import com.github.javaparser.ast.expr.MethodCallExpr;
import com.github.javaparser.ast.expr.ObjectCreationExpr;
import com.github.javaparser.ast.expr.ThisExpr;
import io.github.drsmin.sysmri.lang.java.JavaModel.CallSite;
import io.github.drsmin.sysmri.lang.java.JavaModel.FieldRef;
import io.github.drsmin.sysmri.lang.java.JavaModel.Implicit;
import io.github.drsmin.sysmri.lang.java.JavaModel.IntSum;
import io.github.drsmin.sysmri.lang.java.JavaModel.NameRef;
import io.github.drsmin.sysmri.lang.java.JavaModel.Receiver;
import io.github.drsmin.sysmri.lang.java.JavaModel.ResultOf;
import io.github.drsmin.sysmri.lang.java.JavaModel.Super;
import io.github.drsmin.sysmri.lang.java.JavaModel.This;
import io.github.drsmin.sysmri.lang.java.JavaModel.TypeRef;
import io.github.drsmin.sysmri.lang.java.JavaModel.Unknown;
import io.github.drsmin.sysmri.lang.java.JavaModel.ValueRef;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 몸체 하나의 메서드 호출을 모은다. 지역 변수·매개변수·catch 변수의 선언 타입은 여기서 바로 붙이고, 필드·타입 이름은 {@link JavaLinker} 가 푼다. 익명
 * 클래스·지역 클래스 안의 호출도 바깥 메서드가 부른 것으로 센다.
 */
final class CallCollector {

  private CallCollector() {}

  static List<CallSite> collect(Node body, List<Parameter> params) {
    Map<String, String> locals = locals(body, params);
    List<CallSite> calls = new ArrayList<>();
    for (MethodCallExpr call : body.findAll(MethodCallExpr.class)) {
      calls.add(site(call, locals));
    }
    calls.sort(Comparator.comparingInt(CallSite::line).thenComparingInt(CallSite::column));
    return calls;
  }

  /**
   * 호출·생성자 인자로 넘긴 문자열 리터럴과 상수 참조({@code NAME}, {@code Type.NAME}). 지역 변수 이름은 상수가 아니므로 뺀다. SQL
   * id·거래코드·MCI ID 를 찾는 재료다(D-017).
   */
  static List<ValueRef> values(Node body, List<Parameter> params) {
    Map<String, String> locals = locals(body, params);
    List<ValueRef> out = new ArrayList<>();
    List<Expression> args = new ArrayList<>();
    body.findAll(MethodCallExpr.class).forEach(c -> args.addAll(c.getArguments()));
    body.findAll(ObjectCreationExpr.class).forEach(c -> args.addAll(c.getArguments()));
    for (Expression arg : args) {
      ValueRef ref = value(arg, locals);
      if (ref != null) {
        out.add(ref);
      }
    }
    out.sort(Comparator.comparingInt(ValueRef::line));
    return out;
  }

  private static ValueRef value(Expression arg, Map<String, String> locals) {
    int line = JavaFileParser.line(arg);
    if (arg.isStringLiteralExpr()) {
      return new ValueRef(arg.asStringLiteralExpr().asString(), null, null, line);
    }
    if (arg.isNameExpr() && !locals.containsKey(arg.asNameExpr().getNameAsString())) {
      return new ValueRef(null, null, arg.asNameExpr().getNameAsString(), line);
    }
    if (arg.isFieldAccessExpr() && arg.asFieldAccessExpr().getScope().isNameExpr()) {
      String owner = arg.asFieldAccessExpr().getScope().asNameExpr().getNameAsString();
      if (!locals.containsKey(owner)) {
        return new ValueRef(null, owner, arg.asFieldAccessExpr().getNameAsString(), line);
      }
    }
    if (arg.isBinaryExpr() && arg.asBinaryExpr().getOperator() == BinaryExpr.Operator.PLUS) {
      // API_DIV.AR + ".GAR0120" 같은 이어 붙인 SQL id·거래코드(D-105): 조각이 모두 리터럴·상수면 연결 때 잇는다
      List<ValueRef> parts = new ArrayList<>();
      if (sumParts(arg, locals, parts)) {
        return new ValueRef(null, null, null, line, List.copyOf(parts));
      }
    }
    return null;
  }

  private static boolean sumParts(Expression e, Map<String, String> locals, List<ValueRef> out) {
    if (e.isEnclosedExpr()) {
      return sumParts(e.asEnclosedExpr().getInner(), locals, out);
    }
    if (e.isBinaryExpr() && e.asBinaryExpr().getOperator() == BinaryExpr.Operator.PLUS) {
      return sumParts(e.asBinaryExpr().getLeft(), locals, out)
          && sumParts(e.asBinaryExpr().getRight(), locals, out);
    }
    if (e.isFieldAccessExpr()
        && e.asFieldAccessExpr().getScope().isFieldAccessExpr()
        && !locals.containsKey(rootName(e.asFieldAccessExpr().getScope()))) {
      // GEConstant.API_DIV.AR — 바깥 타입으로 적은 중첩 타입 상수
      out.add(
          new ValueRef(
              null,
              e.asFieldAccessExpr().getScope().toString(),
              e.asFieldAccessExpr().getNameAsString(),
              JavaFileParser.line(e)));
      return true;
    }
    ValueRef one = value(e, locals);
    if (one == null) {
      return false;
    }
    out.add(one);
    return true;
  }

  private static String rootName(Expression e) {
    Expression x = e;
    while (x.isFieldAccessExpr()) {
      x = x.asFieldAccessExpr().getScope();
    }
    return x.isNameExpr() ? x.asNameExpr().getNameAsString() : "";
  }

  private static Map<String, String> locals(Node body, List<Parameter> params) {
    Map<String, String> locals = new HashMap<>();
    for (Parameter p : params) {
      locals.put(p.getNameAsString(), JavaFileParser.typeName(p.getType()));
    }
    for (Parameter p : body.findAll(Parameter.class)) {
      locals.putIfAbsent(p.getNameAsString(), JavaFileParser.typeName(p.getType()));
    }
    for (VariableDeclarator v : body.findAll(VariableDeclarator.class)) {
      // 필드 초기식을 몸체로 넘기면 그 필드 자신은 지역 변수가 아니다.
      if (v.getParentNode().orElse(null) != body) {
        locals.putIfAbsent(v.getNameAsString(), JavaFileParser.typeName(v.getType()));
      }
    }
    return locals;
  }

  private static CallSite site(MethodCallExpr call, Map<String, String> locals) {
    int line = JavaFileParser.line(call.getName());
    int column = call.getName().getBegin().map(p -> p.column).orElse(0);
    List<Integer> ints = new ArrayList<>();
    List<IntSum> sums = new ArrayList<>();
    for (Expression arg : call.getArguments()) {
      ints.add(intLiteral(arg));
      sums.add(intSum(arg, locals));
    }
    return new CallSite(
        call.getNameAsString(),
        call.getArguments().size(),
        receiver(call.getScope().orElse(null), locals),
        line,
        column,
        Collections.unmodifiableList(ints),
        Collections.unmodifiableList(sums));
  }

  /** 리터럴·상수 참조를 더하고(리터럴은 빼기도) 묶은 식. 지역 변수·메서드 호출이 섞이면 null. */
  private static IntSum intSum(Expression e, Map<String, String> locals) {
    if (e.isEnclosedExpr()) {
      return intSum(e.asEnclosedExpr().getInner(), locals);
    }
    Integer lit = intLiteral(e);
    if (lit != null) {
      return new IntSum(lit, List.of());
    }
    if (e.isBinaryExpr()) {
      BinaryExpr b = e.asBinaryExpr();
      IntSum l = intSum(b.getLeft(), locals);
      IntSum r = intSum(b.getRight(), locals);
      if (l == null || r == null) {
        return null;
      }
      if (b.getOperator() == BinaryExpr.Operator.PLUS) {
        List<ValueRef> refs = new ArrayList<>(l.refs());
        refs.addAll(r.refs());
        return new IntSum(l.literal() + r.literal(), List.copyOf(refs));
      }
      if (b.getOperator() == BinaryExpr.Operator.MINUS && r.refs().isEmpty()) {
        return new IntSum(l.literal() - r.literal(), l.refs());
      }
      return null;
    }
    if (e.isNameExpr() || e.isFieldAccessExpr()) {
      ValueRef ref = value(e, locals);
      return ref == null ? null : new IntSum(0, List.of(ref));
    }
    return null;
  }

  private static Integer intLiteral(Expression arg) {
    if (arg.isIntegerLiteralExpr()) {
      return arg.asIntegerLiteralExpr().asNumber().intValue();
    }
    return null;
  }

  static Receiver receiver(Expression scope, Map<String, String> locals) {
    if (scope == null) {
      return new Implicit();
    }
    if (scope.isEnclosedExpr()) {
      return receiver(scope.asEnclosedExpr().getInner(), locals);
    }
    if (scope instanceof ThisExpr t) {
      return t.getTypeName().isPresent()
          ? new TypeRef(t.getTypeName().get().asString())
          : new This();
    }
    if (scope.isSuperExpr()) {
      return new Super();
    }
    if (scope.isNameExpr()) {
      String name = scope.asNameExpr().getNameAsString();
      return locals.containsKey(name) ? new TypeRef(locals.get(name)) : new NameRef(name);
    }
    if (scope.isFieldAccessExpr()) {
      return new FieldRef(
          receiver(scope.asFieldAccessExpr().getScope(), locals),
          scope.asFieldAccessExpr().getNameAsString());
    }
    if (scope.isMethodCallExpr()) {
      return new ResultOf(site(scope.asMethodCallExpr(), locals));
    }
    return typed(scope);
  }

  /** 식 자체가 타입을 말해 주는 경우: 캐스트·{@code new X()}·문자열 리터럴. 나머지는 모른다. */
  private static Receiver typed(Expression scope) {
    if (scope.isCastExpr()) {
      return new TypeRef(JavaFileParser.typeName(scope.asCastExpr().getType()));
    }
    if (scope.isObjectCreationExpr()) {
      return new TypeRef(JavaFileParser.typeName(scope.asObjectCreationExpr().getType()));
    }
    if (scope.isStringLiteralExpr()) {
      return new TypeRef("String");
    }
    return new Unknown();
  }
}
