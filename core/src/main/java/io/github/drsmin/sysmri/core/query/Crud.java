package io.github.drsmin.sysmri.core.query;

import io.github.drsmin.sysmri.core.model.CodeEdge;
import io.github.drsmin.sysmri.core.model.EdgeKind;
import java.util.Map;

/** CRUD 문자열(C·R·U·D 순, 중복 없음). 엣지 속성 {@code crud} 를 읽고, 없으면 READS 는 R·WRITES 는 U 로 본다. */
final class Crud {

  private static final String ORDER = "CRUD";

  private Crud() {}

  static String of(CodeEdge e) {
    return of(e.kind(), e.attributes());
  }

  /** READS·WRITES 가 아니면 빈 문자열. */
  static String of(EdgeKind kind, Map<String, String> attributes) {
    if (kind != EdgeKind.READS && kind != EdgeKind.WRITES) {
      return "";
    }
    String c = attributes.get("crud");
    if (c != null && !c.isBlank()) {
      return normalize(c);
    }
    return kind == EdgeKind.READS ? "R" : "U";
  }

  static String merge(String a, String b) {
    return normalize((a == null ? "" : a) + (b == null ? "" : b));
  }

  static String normalize(String s) {
    StringBuilder out = new StringBuilder();
    for (char ch : ORDER.toCharArray()) {
      if (s.indexOf(ch) >= 0) {
        out.append(ch);
      }
    }
    return out.toString();
  }
}
