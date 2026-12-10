package io.github.drsmin.sysmri.lang.java;

import io.github.drsmin.sysmri.core.infra.InfraCode;
import io.github.drsmin.sysmri.core.infra.InfraSpring;
import io.github.drsmin.sysmri.core.infra.InfraXml;
import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.spi.SourceFile;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Java 쪽 인프라·설정 사실(D-122): Spring Boot 설정·Spring XML 데이터소스·Tomcat·web.xml·JEUS·WebLogic·MyBatis 설정과
 * 코드의 시간 제한 없는 HTTP 클라이언트. 읽기·판정 규칙은 core {@code infra} 에 있고, 여기서는 파일을 고르고 자리 표시자({@code ${…}})를
 * 스케줄 분석(D-121)이 모은 설정 값으로 푼다.
 */
final class JavaInfra {

  private static final Pattern XML_COMMENT = Pattern.compile("(?s)<!--.*?-->");

  /**
   * 파일 하나의 몫.
   *
   * @param ready 바로 실을 노드(코드 사실)
   * @param config 링크 때 자리 표시자를 풀어 읽을 설정(경로 → 원문)
   */
  record Part(List<CodeNode> ready, Map<String, String> config) {
    static Part empty() {
      return new Part(List.of(), Map.of());
    }
  }

  private JavaInfra() {}

  static Part scan(SourceFile file, JavaSourceKind kind) {
    String path = file.path();
    String text = file.content().replace("\r\n", "\n").replace('\r', '\n');
    try {
      if (kind == JavaSourceKind.JAVA) {
        List<CodeNode> n = InfraCode.java(JavaSched.LANG, path, JavaSched.stripComments(text));
        return n.isEmpty() ? Part.empty() : new Part(n, Map.of());
      }
      if (kind == JavaSourceKind.XML && InfraXml.relevant(text)) {
        String clean =
            XML_COMMENT
                .matcher(text)
                .replaceAll(m -> Matcher.quoteReplacement(m.group().replaceAll("[^\\n]", " ")));
        return new Part(List.of(), Map.of(path, clean));
      }
      if (InfraSpring.bootConfig(path)) {
        return new Part(List.of(), Map.of(path, text));
      }
    } catch (RuntimeException e) {
      return Part.empty(); // 인프라 사실은 덤
    }
    return Part.empty();
  }

  /** 모든 파일의 설정 값으로 자리 표시자를 풀고 노드를 짓는다. */
  static List<CodeNode> link(List<Part> parts, Map<String, String> props) {
    UnaryOperator<String> resolve = v -> v == null ? null : JavaSchedLink.placeholders(v, props);
    List<CodeNode> out = new ArrayList<>();
    Map<String, String> configs = new LinkedHashMap<>();
    for (Part p : parts) {
      out.addAll(p.ready());
      configs.putAll(p.config());
    }
    configs.forEach(
        (path, text) -> {
          try {
            out.addAll(
                path.endsWith(".xml")
                    ? InfraXml.scan(JavaSched.LANG, path, text, resolve)
                    : InfraSpring.scan(JavaSched.LANG, path, text, resolve));
          } catch (RuntimeException e) {
            // 인프라 사실은 덤 — 한 파일이 이상해도 분석은 이어 간다
          }
        });
    return out;
  }
}
