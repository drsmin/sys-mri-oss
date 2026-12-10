package io.github.drsmin.sysmri.lang.java;

import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.spi.LanguageAnalyzer;
import io.github.drsmin.sysmri.core.spi.SourceFile;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Java 언어 플러그인(D-016, D-017). {@code .java}(타입·메서드·CALLS)에 더해 Java 웹앱을 이루는 파일을 함께 읽는다: JSP·화면
 * XML(ENTRYPOINT), iBATIS·MyBatis 매퍼(QUERY), DDL(TABLE), Spring XML(빈·URL 매핑), 거래코드·MCI 표. 파일마다
 * {@link SourceUnit} 하나로 읽고, {@link WebLinker} 가 한꺼번에 잇는다. 같은 parse 에서 {@link StackScanner} 가 기술 스택
 * 근거를 찾아(설정·빌드·jar 포함, D-022) link 에서 스택 노드로 낸다.
 */
public final class JavaAnalyzer implements LanguageAnalyzer {

  @Override
  public String id() {
    return JavaLinker.LANGUAGE;
  }

  @Override
  public boolean supports(Path file) {
    return JavaSourceKind.of(file.getFileName().toString()) != JavaSourceKind.OTHER;
  }

  @Override
  public Pipeline<Parsed> pipeline() {
    return new Pipeline<>() {
      @Override
      public Parsed parse(SourceFile file) {
        String name = file.path().substring(file.path().lastIndexOf('/') + 1);
        JavaSourceKind kind = JavaSourceKind.of(name);
        SourceUnit unit =
            switch (kind) {
              case JAVA -> JavaFileParser.parse(file);
              case JSP -> JspParser.parse(file);
              case XML -> XmlFileParser.parse(file);
              case SQL -> DdlParser.parse(file);
              case STACK ->
                  JspParser.isThymeleaf(file)
                      ? JspParser.parseTemplate(file)
                      : BootViews.isAppConfig(name)
                          ? BootViews.parse(file)
                          : new WebModel.Ignored(file.path());
              case SCHED, OTHER -> new WebModel.Ignored(file.path());
            };
        JavaSyntax syntax = kind == JavaSourceKind.JAVA ? JavaSyntax.of(file.content()) : null;
        return new Parsed(
            unit,
            StackScanner.scan(file),
            syntax,
            JavaSast.scan(file, kind),
            JavaPrivacy.scan(file, kind),
            JavaSched.scan(file, kind),
            JavaInfra.scan(file, kind));
      }

      @Override
      public Result link(List<Parsed> files) {
        Result web = WebLinker.link(files.stream().map(Parsed::unit).toList());
        List<CodeNode> nodes = new ArrayList<>(web.nodes());
        nodes.addAll(stackNodes(files));
        nodes.addAll(JavaSast.nodes(files)); // 코드 보안 점검(D-119)
        files.forEach(p -> nodes.addAll(p.pii())); // 개인정보 흐름 사실(D-120)
        nodes.addAll(JavaSched.link(files.stream().map(Parsed::sched).toList())); // 스케줄(D-121)
        Map<String, String> props = new LinkedHashMap<>();
        files.forEach(p -> p.sched().props().forEach(props::putIfAbsent));
        nodes.addAll(JavaInfra.link(files.stream().map(Parsed::infra).toList(), props)); // D-122
        return new Result(nodes, web.edges());
      }
    };
  }

  /**
   * 파일 하나의 해석 결과: 그래프 구조, 기술 스택 근거, (Java 면) 문법 수준.
   *
   * @param unit 구조
   * @param stack 스택 근거
   * @param syntax 문법 수준(없으면 null)
   * @param sast 코드 보안 점검 후보(D-119, 점검하지 않는 파일이면 null)
   * @param pii 개인정보 흐름 사실 노드(D-120)
   * @param sched 스케줄 사실 몫(D-121)
   * @param infra 인프라·설정 사실 몫(D-122)
   */
  record Parsed(
      SourceUnit unit,
      List<StackFact> stack,
      JavaSyntax syntax,
      List<io.github.drsmin.sysmri.core.security.SastScan.Hit> sast,
      List<CodeNode> pii,
      JavaSched.Part sched,
      JavaInfra.Part infra) {
    Parsed {
      stack = List.copyOf(stack);
      sast = sast == null ? null : List.copyOf(sast);
      pii = List.copyOf(pii);
    }
  }

  /** 스택 근거 → 노드. 문법 수준은 모든 Java 파일 중 가장 높은 것 하나(같으면 경로 순 첫 파일). */
  static List<CodeNode> stackNodes(List<Parsed> files) {
    Map<String, CodeNode> out = new LinkedHashMap<>();
    Parsed highest = null;
    for (Parsed p : files) {
      p.stack().forEach(f -> out.putIfAbsent(f.nodeId(), f.toNode()));
      if (p.syntax() != null
          && (highest == null || p.syntax().level() > highest.syntax().level())) {
        highest = p;
      }
    }
    if (highest != null) {
      JavaSyntax s = highest.syntax();
      StackFact f =
          new StackFact(
              "LANGUAGE",
              "Java 문법 수준",
              s.version(),
              highest.unit().path(),
              s.line(),
              s.snippet(),
              "syntax",
              "",
              "",
              "");
      out.putIfAbsent(f.nodeId(), f.toNode());
    }
    return List.copyOf(out.values());
  }
}
