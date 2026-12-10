package io.github.drsmin.sysmri.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import javax.xml.parsers.DocumentBuilderFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.w3c.dom.Element;

class LegacyJndiTest {

  private static final String BEANS =
      """
      <?xml version="1.0" encoding="UTF-8"?>
      <beans xmlns="http://www.springframework.org/schema/beans"
             xmlns:context="http://www.springframework.org/schema/context"
             xmlns:jee="http://www.springframework.org/schema/jee">
      %s
      </beans>
      """;

  private static final String WEB_XML =
      """
      <web-app xmlns="http://java.sun.com/xml/ns/javaee" version="2.5">
        <resource-ref>
          <res-ref-name>%s</res-ref-name>
          <res-type>javax.sql.DataSource</res-type>
          <res-auth>Container</res-auth>
        </resource-ref>
      </web-app>
      """;

  private static Path module(Path dir, String beans, String props) throws IOException {
    Path res = dir.resolve("src/main/resources");
    Files.createDirectories(res.resolve("spring"));
    Files.createDirectories(res.resolve("config"));
    Files.writeString(
        res.resolve("spring/context.xml"), BEANS.formatted(beans), StandardCharsets.UTF_8);
    Files.writeString(res.resolve("config/jdbc.properties"), props, StandardCharsets.UTF_8);
    return dir;
  }

  private static void webapp(Path dir, String file, String text) throws IOException {
    Path f = dir.resolve("src/main/webapp").resolve(file);
    Files.createDirectories(f.getParent());
    Files.writeString(f, text, StandardCharsets.UTF_8);
  }

  @Test
  void jee_조회면_jndi_name_을_켜고_원본_context_xml_풀_값을_운영_설정과_자원_틀로_옮긴다(@TempDir Path p)
      throws Exception {
    module(
        p,
        """
        <context:property-placeholder location="classpath:config/jdbc.properties"/>
        <jee:jndi-lookup id="dataSource" jndi-name="${jndi.ds}"/>
        <jee:jndi-lookup id="mailQueue" jndi-name="jms/mail" expected-type="javax.jms.Queue"/>
        """,
        "jndi.ds=jdbc/bankDS\n");
    webapp(p, "WEB-INF/web.xml", WEB_XML.formatted("jdbc/bankDS"));
    webapp(
        p,
        "META-INF/context.xml",
        """
        <Context>
          <Resource name="jdbc/bankDS" auth="Container" type="javax.sql.DataSource"
                    driverClassName="oracle.jdbc.OracleDriver" url="jdbc:oracle:thin:@bank-db:1521/BANK"
                    username="vbank_app" password="s3cret" maxTotal="40" maxIdle="10"
                    maxWaitMillis="3000" validationQuery="SELECT 1 FROM DUAL"/>
        </Context>
        """);

    LegacyJndi.Plan plan = LegacyJndi.read(p);

    assertThat(plan.jndi().name()).isEqualTo("java:comp/env/jdbc/bankDS");
    assertThat(plan.jndi().resource()).isEqualTo("jdbc/bankDS");
    assertThat(plan.jndi().origin())
        .isEqualTo(
            "spring/context.xml jee:jndi-lookup dataSource jndi-name=${jndi.ds} (= jdbc/bankDS)"
                + " · resource-ref");
    assertThat(plan.pool().source()).isEqualTo("META-INF/context.xml 자원 jdbc/bankDS (Tomcat 기본 풀)");
    String prod = ProjectBuild.prodConfig(plan);
    assertThat(prod)
        .contains(
            "spring.datasource.jndi-name=${SYSMRI_DB_JNDI:java:comp/env/jdbc/bankDS}",
            "SYSMRI_DB_JNDI=false 로 끄면",
            "spring.datasource.url=${SYSMRI_DB_URL}",
            "spring.datasource.hikari.maximum-pool-size=${SYSMRI_DB_POOL_MAX:40}",
            "spring.datasource.hikari.connection-timeout=${SYSMRI_DB_CONNECT_TIMEOUT_MS:3000}",
            "maxIdle=10 — HikariCP 에 유휴 상한이 따로 없다")
        // JMS 조회는 데이터소스가 아니다. 접속 값·비밀번호는 옮기지 않는다(D-042)
        .doesNotContain(
            "jms/mail", "bank-db", "vbank_app", "s3cret", "#spring.datasource.jndi-name");
    assertThat(ProjectBuild.writtenBySysmri(prod)).isTrue();

    String ctx = LegacyJndi.contextXml(plan);
    assertThat(ctx).doesNotContain("bank-db", "vbank_app", "s3cret");
    Element r =
        (Element)
            DocumentBuilderFactory.newInstance()
                .newDocumentBuilder()
                .parse(new ByteArrayInputStream(ctx.getBytes(StandardCharsets.UTF_8)))
                .getElementsByTagName("Resource")
                .item(0);
    assertThat(r.getAttribute("name")).isEqualTo("jdbc/bankDS");
    assertThat(r.getAttribute("factory")).isEqualTo("com.zaxxer.hikari.HikariJNDIFactory");
    assertThat(r.getAttribute("jdbcUrl")).isEqualTo("${jndi.bankDS.url}");
    assertThat(r.getAttribute("maximumPoolSize")).isEqualTo("40");
    assertThat(r.getAttribute("connectionTimeout")).isEqualTo("3000");
    assertThat(r.getAttribute("connectionTestQuery")).isEqualTo("SELECT 1 FROM DUAL");
    assertThat(r.getAttribute("minimumIdle")).isEqualTo("2");
  }

  @Test
  void 팩터리_빈의_WAS_전역_이름이면_켜되_자원_틀은_두지_않고_풀은_WAS_몫이라고_적는다(@TempDir Path p) throws IOException {
    module(
        p,
        """
        <bean id="dataSource" class="org.springframework.jndi.JndiObjectFactoryBean">
          <property name="jndiName" value="bankDS"/>
        </bean>
        """,
        "");

    LegacyJndi.Plan plan = LegacyJndi.read(p);

    assertThat(plan.jndi().name()).isEqualTo("bankDS");
    assertThat(LegacyJndi.contextXml(plan)).isNull();
    assertThat(ProjectBuild.prodConfig(plan))
        .contains(
            "spring.datasource.jndi-name=${SYSMRI_DB_JNDI:bankDS}",
            "WAS 의 데이터소스 설정(전역 이름이다)",
            "풀은 WAS 설정에 있어",
            "hikari.maximum-pool-size=${SYSMRI_DB_POOL_MAX:10}");
  }

  @Test
  void resource_ref_를_켠_팩터리_빈은_java_comp_env_를_붙인다(@TempDir Path p) throws IOException {
    module(
        p,
        """
        <bean id="ds" class="org.springframework.jndi.JndiObjectFactoryBean">
          <property name="jndiName" value="jdbc/coreDS"/>
          <property name="resourceRef" value="true"/>
        </bean>
        """,
        "");

    LegacyJndi.Plan plan = LegacyJndi.read(p);

    assertThat(plan.jndi().name()).isEqualTo("java:comp/env/jdbc/coreDS");
    assertThat(LegacyJndi.contextXml(plan)).contains("name=\"jdbc/coreDS\"", "${jndi.coreDS.url}");
  }

  @Test
  void 이름을_못_풀거나_여럿이거나_기본이_dbcp_면_켜지_않고_까닭을_남긴다(@TempDir Path p) throws IOException {
    module(p.resolve("a"), "<jee:jndi-lookup id=\"dataSource\" jndi-name=\"${ds.name}\"/>", "");
    module(
        p.resolve("b"),
        """
        <jee:jndi-lookup id="coreDS" jndi-name="jdbc/core"/>
        <jee:jndi-lookup id="batchDS" jndi-name="jdbc/batch"/>
        """,
        "");
    module(
        p.resolve("c"),
        """
        <bean id="dataSource" class="org.apache.commons.dbcp.BasicDataSource">
          <property name="maxActive" value="12"/>
        </bean>
        <jee:jndi-lookup id="legacyDS" jndi-name="jdbc/legacy"/>
        """,
        "");

    LegacyJndi.Plan a = LegacyJndi.read(p.resolve("a"));
    LegacyJndi.Plan b = LegacyJndi.read(p.resolve("b"));
    LegacyJndi.Plan c = LegacyJndi.read(p.resolve("c"));

    assertThat(a.jndi()).isNull();
    assertThat(ProjectBuild.prodConfig(a))
        .contains(
            "#spring.datasource.jndi-name=", "${ds.name} 를 원본 속성 파일에서 못 풀어 jndi-name 을 켜지 않았다");
    assertThat(b.jndi()).isNull();
    assertThat(b.pool().review())
        .extracting(LegacyPool.Note::reason)
        .anySatisfy(r -> assertThat(r).contains("여럿", "coreDS", "batchDS"));
    assertThat(c.jndi()).isNull();
    assertThat(c.pool().lines().get("maximum-pool-size").value()).isEqualTo("12");
    assertThat(c.pool().review())
        .extracting(LegacyPool.Note::reason)
        .anySatisfy(r -> assertThat(r).contains("jdbc/legacy", "commons-dbcp 빈을 옮겼다"));
  }

  @Test
  void Spring_데이터소스가_없고_web_xml_resource_ref_하나면_그것을_켠다(@TempDir Path p) throws IOException {
    webapp(p, "WEB-INF/web.xml", WEB_XML.formatted("jdbc/channelDS"));

    LegacyJndi.Plan plan = LegacyJndi.read(p);

    assertThat(plan.jndi().name()).isEqualTo("java:comp/env/jdbc/channelDS");
    assertThat(plan.jndi().origin()).startsWith("WEB-INF/web.xml resource-ref jdbc/channelDS");
    assertThat(LegacyJndi.contextXml(plan)).contains("name=\"jdbc/channelDS\"");
  }

  @Test
  void 벤치마크_bank_core_는_dbcp_라_JNDI_를_켜지_않는다() throws IOException {
    LegacyJndi.Plan plan = LegacyJndi.read(Path.of("../benchmark/bank-core").toAbsolutePath());

    assertThat(plan.jndi()).isNull();
    assertThat(plan.pool().review()).isEmpty();
    assertThat(ProjectBuild.prodConfig(plan))
        .isEqualTo(ProjectBuild.prodConfig(LegacyPool.read(Path.of("../benchmark/bank-core"))));
  }

  @Test
  void 벤치마크_bank_channel_은_web_xml_resource_ref_를_켠다() throws IOException {
    LegacyJndi.Plan plan = LegacyJndi.read(Path.of("../benchmark/bank-channel").toAbsolutePath());

    assertThat(plan.jndi()).isNotNull();
    assertThat(plan.jndi().name()).isEqualTo("java:comp/env/jdbc/channelDS");
  }
}
