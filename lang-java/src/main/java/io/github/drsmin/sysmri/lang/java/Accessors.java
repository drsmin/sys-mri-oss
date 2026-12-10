package io.github.drsmin.sysmri.lang.java;

import com.github.javaparser.ast.body.MethodDeclaration;
import com.github.javaparser.ast.expr.AssignExpr;
import com.github.javaparser.ast.expr.Expression;
import com.github.javaparser.ast.stmt.BlockStmt;
import com.github.javaparser.ast.stmt.ExpressionStmt;
import com.github.javaparser.ast.stmt.ReturnStmt;
import com.github.javaparser.ast.stmt.Statement;
import java.util.regex.Pattern;

/**
 * 단순 접근자 판정. 몸체가 필드를 돌려주기만({@code return x;}) 하거나 매개변수를 필드에 넣기만({@code this.x = x;}) 하는 get/is/set
 * 메서드. 노드에 {@code java.accessor=true} 로 남기고, 채점은 이 메서드로 가는 CALLS 를 세지
 * 않는다(benchmark/expected/README.md).
 */
final class Accessors {

  private static final Pattern GETTER = Pattern.compile("(get|is)[A-Z0-9_].*");
  private static final Pattern SETTER = Pattern.compile("set[A-Z0-9_].*");

  private Accessors() {}

  static boolean isAccessor(MethodDeclaration m) {
    BlockStmt body = m.getBody().orElse(null);
    if (body == null || body.getStatements().size() != 1) {
      return false;
    }
    Statement only = body.getStatement(0);
    String name = m.getNameAsString();
    if (GETTER.matcher(name).matches() && m.getParameters().isEmpty()) {
      return only instanceof ReturnStmt r
          && r.getExpression().map(Accessors::isField).orElse(false);
    }
    if (SETTER.matcher(name).matches() && m.getParameters().size() == 1) {
      return only instanceof ExpressionStmt e
          && e.getExpression() instanceof AssignExpr a
          && a.getOperator() == AssignExpr.Operator.ASSIGN
          && isField(a.getTarget())
          && a.getValue().isNameExpr();
    }
    return false;
  }

  private static boolean isField(Expression e) {
    return e.isNameExpr()
        || (e.isFieldAccessExpr() && e.asFieldAccessExpr().getScope().isThisExpr());
  }
}
