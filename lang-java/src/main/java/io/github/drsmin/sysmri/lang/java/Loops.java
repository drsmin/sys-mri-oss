package io.github.drsmin.sysmri.lang.java;

import com.github.javaparser.ast.Node;
import com.github.javaparser.ast.expr.LambdaExpr;
import com.github.javaparser.ast.expr.MethodCallExpr;
import com.github.javaparser.ast.stmt.DoStmt;
import com.github.javaparser.ast.stmt.ForEachStmt;
import com.github.javaparser.ast.stmt.ForStmt;
import com.github.javaparser.ast.stmt.WhileStmt;
import io.github.drsmin.sysmri.lang.java.JavaModel.LineRange;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

/**
 * 반복 몸체의 줄 범위(D-102, SQL 튜닝 소견의 N+1 의심 재료). {@code for}·향상된 for·{@code while}·{@code do} 의 몸체와,
 * 컬렉션·스트림을 도는 메서드({@code forEach}·{@code map} 등)에 넘긴 람다 몸체. 반복 머리(향상된 for 의 목록 식 등)는 한 번만 실행되므로 넣지
 * 않는다.
 */
final class Loops {

  /** 람다 몸체를 원소마다 실행하는 메서드 이름. */
  static final Set<String> ITERATING =
      Set.of(
          "forEach",
          "forEachOrdered",
          "forEachRemaining",
          "map",
          "flatMap",
          "filter",
          "peek",
          "mapToInt",
          "mapToLong",
          "mapToDouble",
          "mapToObj",
          "anyMatch",
          "allMatch",
          "noneMatch",
          "removeIf",
          "replaceAll");

  private Loops() {}

  static List<LineRange> of(Node body) {
    List<LineRange> out = new ArrayList<>();
    body.findAll(ForStmt.class).forEach(s -> add(out, s.getBody()));
    body.findAll(ForEachStmt.class).forEach(s -> add(out, s.getBody()));
    body.findAll(WhileStmt.class).forEach(s -> add(out, s.getBody()));
    body.findAll(DoStmt.class).forEach(s -> add(out, s.getBody()));
    for (LambdaExpr l : body.findAll(LambdaExpr.class)) {
      if (l.getParentNode().orElse(null) instanceof MethodCallExpr c
          && ITERATING.contains(c.getNameAsString())) {
        add(out, l.getBody());
      }
    }
    out.sort(Comparator.comparingInt(LineRange::from).thenComparingInt(LineRange::to));
    return List.copyOf(out);
  }

  private static void add(List<LineRange> out, Node n) {
    if (n.getBegin().isPresent() && n.getEnd().isPresent()) {
      out.add(new LineRange(n.getBegin().get().line, n.getEnd().get().line));
    }
  }
}
