package io.github.drsmin.sysmri.lang.java;

import com.github.javaparser.ast.expr.AnnotationExpr;
import com.github.javaparser.ast.expr.Expression;
import com.github.javaparser.ast.expr.MemberValuePair;
import com.github.javaparser.ast.nodeTypes.NodeWithAnnotations;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 어노테이션 → 단순 이름과 문자열 값. URL 매핑({@code @RequestMapping})·빈 이름({@code @Service("x")})을 읽는 데 쓴다. */
final class Annotations {

  /**
   * {@code @RequestMapping(method = …)} 의 상수 이름을 담는 키 접미({@code RequestMapping#method} → {@code
   * [POST]}).
   */
  static final String METHOD = "#method";

  private Annotations() {}

  static Map<String, List<String>> of(NodeWithAnnotations<?> node) {
    Map<String, List<String>> out = new LinkedHashMap<>();
    for (AnnotationExpr a : node.getAnnotations()) {
      String name = a.getNameAsString();
      List<String> values = new ArrayList<>();
      List<String> methods = new ArrayList<>();
      if (a.isSingleMemberAnnotationExpr()) {
        strings(a.asSingleMemberAnnotationExpr().getMemberValue(), values);
      } else if (a.isNormalAnnotationExpr()) {
        for (MemberValuePair pair : a.asNormalAnnotationExpr().getPairs()) {
          String key = pair.getNameAsString();
          if (key.equals("value") || key.equals("path") || isResourceName(name, key)) {
            strings(pair.getValue(), values);
          } else if (key.equals("method")) {
            constants(pair.getValue(), methods);
          }
        }
      }
      String simple = name.substring(name.lastIndexOf('.') + 1);
      out.put(simple, List.copyOf(values));
      if (!methods.isEmpty()) {
        out.put(simple + METHOD, List.copyOf(methods)); // @RequestMapping(method = POST) — HTTP 메서드
      }
    }
    return out;
  }

  /**
   * {@code @Resource(name = "x")} 의 빈 이름·{@code @RequestParam(name = "x")} 의 파라미터 이름. 다른 어노테이션의
   * {@code name} 은 URL·빈 이름이 아니라서 뺀다.
   */
  private static boolean isResourceName(String annotation, String key) {
    String simple = annotation.substring(annotation.lastIndexOf('.') + 1);
    return key.equals("name")
        && (simple.equals("Resource")
            || simple.equals("RequestParam")
            || simple.equals("ModelAttribute"));
  }

  /** {@code RequestMethod.POST}·{@code POST}·{@code {GET, POST}} → 상수 이름. */
  private static void constants(Expression e, List<String> out) {
    if (e.isFieldAccessExpr()) {
      out.add(e.asFieldAccessExpr().getNameAsString());
    } else if (e.isNameExpr()) {
      out.add(e.asNameExpr().getNameAsString());
    } else if (e.isArrayInitializerExpr()) {
      e.asArrayInitializerExpr().getValues().forEach(v -> constants(v, out));
    }
  }

  private static void strings(Expression e, List<String> out) {
    if (e.isStringLiteralExpr()) {
      out.add(e.asStringLiteralExpr().asString());
    } else if (e.isArrayInitializerExpr()) {
      e.asArrayInitializerExpr().getValues().forEach(v -> strings(v, out));
    }
  }
}
