package io.github.drsmin.sysmri.lang.java;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.drsmin.sysmri.core.spi.LanguageAnalyzer;
import java.util.ServiceLoader;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class JavaSourceKindTest {

  @ParameterizedTest
  @CsvSource({
    "AccountController.java, JAVA",
    "list.jsp, JSP",
    "inc.jspf, JSP",
    "Account_SqlMap.xml, XML",
    "applicationContext.xml, XML",
    "schema.sql, SQL",
    "common.js, STACK",
    "jdbc.properties, STACK",
    "ojdbc6.jar, STACK",
    "package.json, STACK",
    "README.txt, OTHER"
  })
  void 파일_이름으로_종류를_고른다(String fileName, JavaSourceKind expected) {
    assertThat(JavaSourceKind.of(fileName)).isEqualTo(expected);
  }

  @Test
  void ServiceLoader로_플러그인을_찾는다() {
    assertThat(ServiceLoader.load(LanguageAnalyzer.class))
        .extracting(LanguageAnalyzer::id)
        .contains("java");
  }
}
