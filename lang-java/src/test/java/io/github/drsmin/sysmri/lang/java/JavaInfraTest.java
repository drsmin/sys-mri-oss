package io.github.drsmin.sysmri.lang.java;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.drsmin.sysmri.core.infra.Infra;
import io.github.drsmin.sysmri.core.infra.InfraConfig;
import io.github.drsmin.sysmri.core.infra.InfraFact;
import io.github.drsmin.sysmri.core.model.CodeGraph;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Java 플러그인 인프라·설정 사실(D-122): 설정 파일 자리 표시자를 풀어 풀·서버·코드 사실을 싣는다. */
class JavaInfraTest {

  @Test
  void placeholdersResolvedAcrossFiles() {
    CodeGraph g =
        JavaSchedTest.graph(
            Map.of(
                "src/main/resources/jdbc.properties",
                "jdbc.maxActive=120\njdbc.maxWait=-1\n",
                "src/main/resources/context-ds.xml",
                """
                <beans>
                  <!-- <bean id="x" class="org.apache.commons.dbcp2.BasicDataSource"/> -->
                  <bean id="ds" class="org.apache.commons.dbcp2.BasicDataSource"
                        p:maxTotal="${jdbc.maxActive}" p:maxWaitMillis="${jdbc.maxWait}"/>
                </beans>
                """,
                "src/main/webapp/WEB-INF/web.xml",
                "<web-app><session-config><session-timeout>600</session-timeout></session-config></web-app>",
                "src/main/resources/application.yml",
                "server:\n  tomcat:\n    connection-timeout: -1\n",
                "src/main/java/a/Remote.java",
                "package a; class Remote { void go() throws Exception { new java.net.URL(u).openConnection(); } }"));
    Infra in = Infra.of(g, InfraConfig.defaults());
    assertThat(in.of(InfraFact.K_POOL)).hasSize(1);
    assertThat(in.of(InfraFact.K_POOL).get(0).get(InfraFact.MAX)).isEqualTo("120");
    assertThat(in.findings())
        .extracting(f -> f.rule().id() + "(" + f.variant() + ")")
        .contains(
            "pool.size(large)",
            "pool.wait(infinite)",
            "timeout.config(session.long)",
            "timeout.config(infinite)",
            "timeout.http(java)")
        .doesNotContain("pool.validation()"); // dbcp2 는 JDBC4 isValid 로 기본 검증
  }
}
