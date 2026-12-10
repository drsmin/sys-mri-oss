package io.github.drsmin.sysmri.lang.java;

import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 매퍼 문장의 타입 핸들러(D-120) — 개인정보 점검이 암호화·마스킹 핸들러를 본다. */
final class MapperHandlers {

  private MapperHandlers() {}

  private static final Pattern PARAM_HANDLER =
      Pattern.compile("#\\{\\s*([\\w.]+)\\s*,[^}]*?typeHandler\\s*=\\s*([\\w.$]+)");

  /**
   * 타입 핸들러(D-120): 매개변수 {@code #{p, typeHandler=X}} → {@code p=X}, 문장의 resultMap 결과 {@code <result
   * column="C" typeHandler="X">} → {@code C=X}. 원문 순서·중복 없음.
   */
  static List<String> of(String raw, XmlLite.Element statement, XmlLite.Element root) {
    java.util.LinkedHashSet<String> out = new java.util.LinkedHashSet<>();
    Matcher m = PARAM_HANDLER.matcher(raw);
    while (m.find()) {
      out.add(m.group(1).substring(m.group(1).lastIndexOf('.') + 1) + "=" + m.group(2));
    }
    String map = statement.attr("resultMap");
    if (map != null) {
      for (XmlLite.Element rm : root.children("resultMap")) {
        String id = rm.attr("id");
        if (id != null && (map.trim().equals(id) || map.trim().endsWith("." + id))) {
          for (XmlLite.Element r : rm.children) {
            if (r.attr("typeHandler") != null && r.attr("column") != null) {
              out.add(
                  r.attr("column").trim().toUpperCase(Locale.ROOT)
                      + "="
                      + r.attr("typeHandler").trim());
            }
          }
        }
      }
    }
    return List.copyOf(out);
  }
}
