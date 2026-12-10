package io.github.drsmin.sysmri.agent;

import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/** 운영 어댑터 옮기기(D-044)의 브리프와, 통과한 어댑터에 붙이는 JUnit 특성 테스트 원문. */
final class AdapterBrief {

  private AdapterBrief() {}

  /**
   * 브리프에 실을 것.
   *
   * @param type 원본 포트 FQCN
   * @param iface 새 포트 인터페이스 FQCN
   * @param ifaceSource 새 포트 원문
   * @param pkg 어댑터 패키지
   * @param boot Spring Boot 버전
   * @param legacy 원본 쪽(포트·구현·구현이 쓰는 원본 모듈 타입 원문, 원본 패키지)
   */
  record Input(
      String type,
      String iface,
      String ifaceSource,
      String pkg,
      String boot,
      PortAdapters.LegacySide legacy) {}

  static String text(
      Input in, List<AdapterCases.Case> cases, Map<String, AdapterCases.Outcome> golden) {
    PortAdapters.LegacySide l = in.legacy();
    StringBuilder sb = new StringBuilder();
    sb.append("# 운영 어댑터 옮기기 — ")
        .append(simple(in.type()))
        .append("\n\n원본 어댑터 `")
        .append(l.impl().getName())
        .append("` 를 현대화한 프로젝트의 포트 `")
        .append(in.iface())
        .append(
            "` 구현으로 옮긴다. 거래 코드는 이미 차등 검증을 통과했고 이 포트만 바라본다 — 어댑터는 원본과 같은 인자에 같은 결과(받은 값, 오류 여부)를 내야 한다.\n\n");
    sb.append("## 생성 규칙\n\n")
        .append("- Java 21 · Spring Boot ")
        .append(in.boot())
        .append(". 패키지 `")
        .append(in.pkg())
        .append("`, 파일은 `src/main/java/")
        .append(in.pkg().replace('.', '/'))
        .append("/` 아래에만 쓴다.\n")
        .append("- 클래스 하나가 `")
        .append(in.iface())
        .append("` 를 구현하고 `@Component` 를 단다(실행 클래스가 스캔한다, 거래 특성 테스트는 스캔하지 않는다).\n")
        .append("- 원본 패키지(")
        .append(String.join(", ", l.packages().stream().map(p -> "`" + p + "`").toList()))
        .append(")를 참조하지 않는다 — 원본 유틸이 하던 일은 어댑터 안에 옮기거나 JDK 로.\n")
        .append("- 운영 설정(게이트웨이 주소 등)은 `@Value(\"${키:기본값}\")` 로 받는다. 검증은 기본값으로 빈을 만든다.\n")
        .append(
            "- 바깥 시스템 호출 자리는 원본처럼 남긴다(원본이 가상이면 새 코드도 가상). 원본에 없는 동작(재시도·로그 외 부작용)을 더하지 않는다.\n\n");
    code(sb, "새 포트 " + in.iface(), in.ifaceSource());
    code(sb, "원본 포트 " + in.type(), l.portSource());
    code(sb, "원본 구현 " + l.impl().getName(), l.implSource());
    l.helpers().forEach((n, src) -> code(sb, "원본 구현이 쓰는 원본 모듈 타입 " + n, src));
    sb.append(
        "## 특성 케이스\n\n원본 구현을 실제로 불러 얻은 결과다. 기록 = 모은 거래들이 원본에서 실제로 부른 인자, 경계 = 문자열 인자의 null·빈 값·공백.\n\n"
            + "| id | 출처 | 호출 | 원본 결과 |\n| --- | --- | --- | --- |\n");
    for (AdapterCases.Case c : cases) {
      sb.append("| ")
          .append(c.id())
          .append(" | ")
          .append(c.label())
          .append(" | `")
          .append(c.call().replace("|", "\\|"))
          .append("` | ")
          .append(golden.get(c.id()).text().replace("|", "\\|"))
          .append(" |\n");
    }
    return sb.toString();
  }

  private static void code(StringBuilder sb, String title, String src) {
    sb.append("## ").append(title).append("\n\n```java\n").append(src.strip()).append("\n```\n\n");
  }

  /**
   * 어댑터 JUnit 특성 테스트(케이스마다 테스트 하나). 어댑터를 검증 때와 같이 만든다(자리표시자 기본값으로 Spring 컨텍스트).
   *
   * @param methods 케이스 id → 새 포트 메서드
   */
  static String test(
      String pkg,
      String adapter,
      String iface,
      List<AdapterCases.Case> cases,
      Map<String, AdapterCases.Outcome> golden,
      Map<String, Method> methods) {
    String cls = adapter + "Test";
    String port = simple(iface);
    StringBuilder sb = new StringBuilder();
    sb.append("package ")
        .append(pkg)
        .append(";\n\n")
        .append("import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;\n")
        .append("import static org.junit.jupiter.api.Assertions.assertEquals;\n")
        .append("import static org.junit.jupiter.api.Assertions.assertNotNull;\n")
        .append("import static org.junit.jupiter.api.Assertions.assertNull;\n")
        .append("import static org.junit.jupiter.api.Assertions.assertThrows;\n\n")
        .append("import ")
        .append(iface)
        .append(";\n")
        .append("import org.junit.jupiter.api.AfterAll;\n")
        .append("import org.junit.jupiter.api.BeforeAll;\n")
        .append("import org.junit.jupiter.api.DisplayName;\n")
        .append("import org.junit.jupiter.api.Test;\n")
        .append(
            "import org.springframework.context.annotation.AnnotationConfigApplicationContext;\n")
        .append(
            "import org.springframework.context.support.PropertySourcesPlaceholderConfigurer;\n\n")
        .append(
            "/**\n * 운영 어댑터 특성 테스트 — SYS-MRI 현대화 에이전트가 원본 구현을 실제로 불러 얻은 결과로 썼다(D-044). 기대값을 고치지 말고 에이전트를\n")
        .append(" * 다시 돌린다. 오류 케이스는 오류가 나는지만 본다(오류 종류는 새 코드 몫).\n */\n")
        .append("class ")
        .append(cls)
        .append(" {\n\n  private static AnnotationConfigApplicationContext ctx;\n  private static ")
        .append(port)
        .append(
            " port;\n\n  @BeforeAll\n  static void open() {\n    ctx = new AnnotationConfigApplicationContext(PropertySourcesPlaceholderConfigurer.class, ")
        .append(adapter)
        .append(".class);\n    port = ctx.getBean(")
        .append(port)
        .append(".class);\n  }\n\n  @AfterAll\n  static void close() {\n    ctx.close();\n  }\n");
    for (AdapterCases.Case c : cases) {
      Method m = methods.get(c.id());
      String call = "port." + m.getName() + "(" + args(m, c.args()) + ")";
      sb.append("\n  @Test\n  @DisplayName(")
          .append(AgentJson.write(c.id() + " " + c.label() + " — " + c.call()))
          .append(")\n  void ")
          .append(c.id())
          .append("() {\n    ")
          .append(assertion(golden.get(c.id()), m, call))
          .append("\n  }\n");
    }
    return sb.append("}\n").toString();
  }

  private static String assertion(AdapterCases.Outcome o, Method m, String call) {
    if (o.error() != null) {
      return "assertThrows(Exception.class, () -> " + call + ");";
    }
    if (m.getReturnType() == void.class) {
      return "assertDoesNotThrow(() -> " + call + ");";
    }
    Object r = o.ret();
    if (r == null) {
      return "assertNull(" + call + ");";
    }
    if (r instanceof String || r instanceof BigDecimal || r instanceof Boolean) {
      String text = r instanceof BigDecimal b ? b.toPlainString() : String.valueOf(r);
      return "assertEquals(" + AgentJson.write(text) + ", String.valueOf(" + call + "));";
    }
    return "assertNotNull(" + call + "); // 구조 값은 차등 검증이 비교했다";
  }

  private static String args(Method m, List<Object> raw) {
    Class<?>[] types = m.getParameterTypes();
    StringBuilder sb = new StringBuilder();
    for (int i = 0; i < raw.size(); i++) {
      sb.append(i == 0 ? "" : ", ").append(literal(raw.get(i), types[i]));
    }
    return sb.toString();
  }

  private static String literal(Object raw, Class<?> t) {
    Object v = AdapterCases.arg(raw, t);
    if (v == null) {
      return "(" + t.getSimpleName() + ") null";
    }
    if (t == String.class) {
      return AgentJson.write(v);
    }
    if (t == long.class || t == Long.class) {
      return v + "L";
    }
    if (t == BigDecimal.class) {
      return "new java.math.BigDecimal(\"" + ((BigDecimal) v).toPlainString() + "\")";
    }
    return String.valueOf(v);
  }

  private static String simple(String fqcn) {
    return fqcn.substring(fqcn.lastIndexOf('.') + 1);
  }
}
