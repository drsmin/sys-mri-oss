package io.github.drsmin.sysmri.lang.java;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.drsmin.sysmri.core.model.CodeEdge;
import io.github.drsmin.sysmri.core.model.EdgeKind;
import io.github.drsmin.sysmri.core.model.NodeKind;
import io.github.drsmin.sysmri.core.spi.LanguageAnalyzer;
import io.github.drsmin.sysmri.core.spi.SourceFile;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class JavaAnalyzerTest {

  private static LanguageAnalyzer.Result analyze(String... pathAndSource) {
    return run(new JavaAnalyzer().pipeline(), pathAndSource);
  }

  private static <F> LanguageAnalyzer.Result run(
      LanguageAnalyzer.Pipeline<F> pipeline, String... pathAndSource) {
    List<F> parsed = new ArrayList<>();
    for (int i = 0; i < pathAndSource.length; i += 2) {
      parsed.add(pipeline.parse(new SourceFile(pathAndSource[i], pathAndSource[i + 1])));
    }
    return pipeline.link(parsed);
  }

  private static List<String> calls(LanguageAnalyzer.Result result) {
    return result.edges().stream()
        .filter(e -> e.kind() == EdgeKind.CALLS)
        .map(e -> e.from().substring(5) + " -> " + e.to().substring(5))
        .toList();
  }

  @Test
  void 자바_웹앱_파일을_맡고_스크립트는_맡지_않는다() {
    JavaAnalyzer analyzer = new JavaAnalyzer();
    assertThat(analyzer.supports(Path.of("a/B.java"))).isTrue();
    assertThat(analyzer.supports(Path.of("a/list.jsp"))).isTrue();
    assertThat(analyzer.supports(Path.of("a/A_SqlMap.xml"))).isTrue();
    assertThat(analyzer.supports(Path.of("db/schema.sql"))).isTrue();
    assertThat(analyzer.supports(Path.of("a/README.txt"))).isFalse();
  }

  @Test
  void 자바_8로_안_읽히는_새_문법은_21로_읽는다() {
    // D-134: record·switch 식·텍스트 블록·instanceof 패턴. 옛 코드의 낱말 record 는 8 로 그대로 읽힌다.
    var result =
        analyze(
            "src/p/R.java",
            """
            package p;

            public record R(Helper helper) {
                String go(Object o) {
                    String t = \"""
                        hi
                        \""";
                    int n = switch (t) { case "a" -> 1; default -> 2; };
                    if (o instanceof String s) { helper.help(s); }
                    return t + n;
                }
            }
            """,
            "src/p/Helper.java",
            """
            package p;

            public class Helper {
                void help(String s) {}
            }
            """,
            "src/p/Old.java",
            """
            package p;

            public class Old {
                void run() { String record = "x"; }
            }
            """);
    assertThat(result.nodes())
        .extracting(n -> n.id())
        .contains("java:p.R", "java:p.R#go", "java:p.Old#run");
    assertThat(calls(result)).contains("p.R#go -> p.Helper#help");
  }

  @Test
  void 파일_타입_메서드를_CONTAINS_로_잇고_선언_줄을_남긴다() {
    var result =
        analyze(
            "src/p/A.java",
            """
            package p;

            public class A {
                @Deprecated
                public void run() {}
                static class Inner {
                    void go() {}
                }
            }
            """);
    assertThat(result.nodes())
        .extracting(n -> n.id() + " " + n.kind() + " " + n.location())
        .contains(
            "file:src/p/A.java CONTAINER src/p/A.java:1",
            "java:p.A TYPE src/p/A.java:3",
            "java:p.A#run FUNCTION src/p/A.java:5",
            "java:p.A.Inner#go FUNCTION src/p/A.java:7");
    assertThat(result.edges())
        .filteredOn(e -> e.kind() == EdgeKind.CONTAINS)
        .extracting(e -> e.from() + " > " + e.to())
        .contains(
            "file:src/p/A.java > java:p.A",
            "java:p.A > java:p.A.Inner",
            "java:p.A.Inner > java:p.A.Inner#go");
  }

  @Test
  void 상속한_메서드와_필드를_따라_호출_대상을_찾는다() {
    var result =
        analyze(
            "p/Base.java",
            """
            package p;
            public abstract class Base {
                protected Helper helper;
                protected Object select(String id) { return null; }
            }
            """,
            "p/Helper.java",
            "package p; public class Helper { public void help() {} }",
            "q/Dao.java",
            """
            package q;
            import p.Base;
            public class Dao extends Base {
                public Object find() {
                    helper.help();
                    return select("q.find");
                }
            }
            """);
    assertThat(calls(result))
        .containsExactly("q.Dao#find -> p.Helper#help", "q.Dao#find -> p.Base#select");
  }

  @Test
  void 오버로드는_시그니처를_붙이고_인자_수로_고른다() {
    var result =
        analyze(
            "p/A.java",
            """
            package p;
            public class A {
                void log(String m) {}
                void log(String m, Throwable t) {}
                void run() { log("x"); }
            }
            """);
    assertThat(result.nodes())
        .extracting(n -> n.id())
        .contains("java:p.A#log(String)", "java:p.A#log(String,Throwable)");
    assertThat(calls(result)).containsExactly("p.A#run -> p.A#log(String)");
  }

  @Test
  void 정적_호출_정적_import_체인_호출을_푼다() {
    var result =
        analyze(
            "p/Util.java",
            "package p; public class Util { public static Builder start() { return new Builder(); } }",
            "p/Builder.java",
            """
            package p;
            public class Builder {
                public Builder add(String s) { return this; }
                public String build() { return ""; }
            }
            """,
            "q/Client.java",
            """
            package q;
            import static p.Util.start;
            import p.Builder;
            public class Client {
                void a() { p.Util.start(); }
                void b() { start().add("x").build(); }
                void c() { new Builder().add("y"); }
            }
            """);
    assertThat(calls(result))
        .containsExactlyInAnyOrder(
            "q.Client#a -> p.Util#start",
            "q.Client#b -> p.Util#start",
            "q.Client#b -> p.Builder#add",
            "q.Client#b -> p.Builder#build",
            "q.Client#c -> p.Builder#add");
  }

  @Test
  void 라이브러리_호출은_버리고_지역_변수가_필드를_가린다() {
    var result =
        analyze(
            "p/A.java",
            """
            package p;
            import java.util.List;
            import java.util.ArrayList;
            public class A {
                private B b;
                void run() {
                    List list = new ArrayList();
                    list.add("x");
                    String b = "shadow";
                    b.trim();
                    System.currentTimeMillis();
                }
            }
            """,
            "p/B.java",
            "package p; public class B { public void trim() {} }");
    assertThat(calls(result)).isEmpty();
  }

  @Test
  void 인터페이스로_부르면_인터페이스_메서드로_잇는다() {
    var result =
        analyze(
            "p/Service.java",
            "package p; public interface Service { void serve(); }",
            "p/Caller.java",
            "package p; public class Caller { private Service service; void go() { service.serve(); } }");
    assertThat(calls(result)).containsExactly("p.Caller#go -> p.Service#serve");
    assertThat(result.nodes())
        .filteredOn(n -> n.id().equals("java:p.Service#serve"))
        .singleElement()
        .satisfies(n -> assertThat(n.attributes()).containsEntry("java.abstract", "true"));
  }

  @Test
  void 같은_쌍은_첫_호출_지점_하나로_남고_익명_클래스_안_호출은_바깥_메서드_몫이다() {
    var result =
        analyze(
            "p/A.java",
            """
            package p;
            public class A {
                void tick() {}
                void run() {
                    tick();
                    new Thread(new Runnable() {
                        public void run() { tick(); }
                    }).start();
                }
            }
            """);
    List<CodeEdge> edges = result.edges().stream().filter(e -> e.kind() == EdgeKind.CALLS).toList();
    assertThat(edges).hasSize(1);
    assertThat(edges.get(0).attributes()).containsEntry("location", "p/A.java:5");
  }

  @Test
  void 단순_접근자에_표시를_남긴다() {
    var result =
        analyze(
            "p/Vo.java",
            """
            package p;
            public class Vo {
                private String name;
                public String getName() { return name; }
                public void setName(String name) { this.name = name; }
                public String getLabel() { return "[" + name + "]"; }
            }
            """);
    assertThat(result.nodes())
        .filteredOn(
            n -> n.kind() == NodeKind.FUNCTION && n.attributes().containsKey("java.accessor"))
        .extracting(n -> n.name())
        .containsExactlyInAnyOrder("Vo.getName", "Vo.setName");
  }

  @Test
  void 문법_오류는_예외로_알린다() {
    var pipeline = new JavaAnalyzer().pipeline();
    assertThatThrownBy(() -> pipeline.parse(new SourceFile("p/Bad.java", "class { broken")))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
