package io.github.drsmin.sysmri.core.stack;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class SyntaxCheckTest {

  private static StackEvidence ev(String v, String at) {
    return new StackEvidence(v, at, "", "pom", "n", List.of(), "");
  }

  private static StackItem item(String name, StackEvidence... e) {
    List<StackEvidence> es = List.of(e);
    return new StackItem(
        "LANGUAGE",
        name,
        es.stream().map(StackEvidence::version).toList(),
        es,
        List.of(),
        List.of());
  }

  @Test
  void 문법이_그_파일을_품은_모듈의_빌드_대상보다_높으면_경고한다() {
    StackItem target =
        item(
            SyntaxCheck.TARGET,
            ev("1.8", "bank-batch/pom.xml:9"),
            ev("1.6", "bank-core/pom.xml:11"));
    StackItem syntax = item(SyntaxCheck.SYNTAX, ev("7", "bank-core/src/main/java/A.java:5"));
    SyntaxCheck c = SyntaxCheck.of(List.of(target, syntax)).orElseThrow();
    assertThat(c.target()).isEqualTo("1.6");
    assertThat(c.targetAt()).isEqualTo("bank-core/pom.xml:11");
    assertThat(c.message())
        .contains("Java 7(bank-core/src/main/java/A.java:5)")
        .contains("Java 1.6");
    // 같은 문법이 1.8 모듈에 있으면 괜찮다
    StackItem ok = item(SyntaxCheck.SYNTAX, ev("7", "bank-batch/src/main/java/B.java:5"));
    assertThat(SyntaxCheck.of(List.of(target, ok))).isEmpty();
  }

  @Test
  void 대상을_모르거나_숫자가_아니면_견주지_않는다() {
    StackItem syntax = item(SyntaxCheck.SYNTAX, ev("8", "A.java:1"));
    assertThat(SyntaxCheck.of(List.of(syntax))).isEmpty();
    StackItem unresolved = item(SyntaxCheck.TARGET, ev("${java.version}", "pom.xml:3"));
    assertThat(SyntaxCheck.of(List.of(unresolved, syntax))).isEmpty();
    // 품는 빌드 파일이 없으면 가장 낮은 대상
    StackItem two = item(SyntaxCheck.TARGET, ev("11", "x/pom.xml:1"), ev("1.5", "y/pom.xml:1"));
    assertThat(SyntaxCheck.of(List.of(two, syntax)).orElseThrow().target()).isEqualTo("1.5");
    assertThat(SyntaxCheck.level("1.6")).isEqualTo(6);
    assertThat(SyntaxCheck.level("17.0.2")).isEqualTo(17);
  }
}
