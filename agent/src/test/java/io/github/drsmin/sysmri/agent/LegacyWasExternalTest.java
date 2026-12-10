package io.github.drsmin.sysmri.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** 모듈 밖 WAS 설정 경로·Tomcat 전역 자원·JEUS 클러스터 데이터소스(D-072). */
class LegacyWasExternalTest {

  private static final String JEUS_DD =
      """
      <jeus-web-dd xmlns="http://www.tmaxsoft.com/xml/ns/jeus">
        <res-ref><jndi-info><ref-name>jdbc/bankDS</ref-name><export-name>BANK_DS</export-name></jndi-info></res-ref>
      </jeus-web-dd>
      """;

  private static String db(String id, int max) {
    return """
        <database>
          <data-source-id>%s</data-source-id><export-name>%s</export-name>
          <server-name>bank-db.internal</server-name><user>vbank_app</user><password>{DES}c2VjcmV0</password>
          <connection-pool>
            <pooling><min>6</min><max>%d</max></pooling>
            <wait-free-connection><enable-wait>true</enable-wait><wait-time>5000</wait-time></wait-free-connection>
          </connection-pool>
        </database>
        """
        .formatted(id, id, max);
  }

  private static String cluster(int max1, int max2) {
    return """
        <domain xmlns="http://www.tmaxsoft.com/xml/ns/jeus" version="8.0">
          <resources><data-source>
            %s%s
            <cluster-ds>
              <data-source-id>BANK_DS</data-source-id><export-name>BANK_DS</export-name>
              <component-data-sources><data-source>BANK_DS1</data-source><data-source>BANK_DS2</data-source></component-data-sources>
            </cluster-ds>
          </data-source></resources>
        </domain>
        """
        .formatted(db("BANK_DS1", max1), db("BANK_DS2", max2));
  }

  private static final String SERVER_XML =
      """
      <Server port="8005" shutdown="SHUTDOWN">
        <GlobalNamingResources>
          <Resource name="jdbc/BankGlobal" auth="Container" type="javax.sql.DataSource"
                    url="jdbc:oracle:thin:@bank-db.internal:1521/BANK" username="vbank_app" password="changeit"
                    maxTotal="40" minIdle="5" maxWaitMillis="8000" validationQuery="SELECT 1 FROM DUAL"/>
          <Resource name="mail/Session" type="javax.mail.Session"/>
        </GlobalNamingResources>
        <Service name="Catalina">
          <Engine name="Catalina"><Host name="localhost">
            <Context path="/x"><Resource name="jdbc/notGlobal" type="javax.sql.DataSource" maxTotal="3"/></Context>
          </Host></Engine>
        </Service>
      </Server>
      """;

  private static void write(Path dir, String file, String text) throws IOException {
    Path f = dir.resolve(file);
    Files.createDirectories(f.getParent());
    Files.writeString(f, text, StandardCharsets.UTF_8);
  }

  private static void springLookup(Path p) throws IOException {
    write(
        p,
        "src/main/resources/spring/context.xml",
        """
        <beans xmlns="http://www.springframework.org/schema/beans"
               xmlns:jee="http://www.springframework.org/schema/jee">
          <jee:jndi-lookup id="dataSource" jndi-name="jdbc/bankDS"/>
        </beans>
        """);
  }

  @Test
  void 모듈_밖_JEUS_domain_xml_파일의_클러스터_데이터소스는_구성_풀_값이_같으면_그_값을_옮긴다(@TempDir Path t) throws Exception {
    Path app = t.resolve("app");
    springLookup(app);
    write(app, "src/main/webapp/WEB-INF/jeus-web-dd.xml", JEUS_DD);
    write(t, "ops/jeus/domain.xml", cluster(30, 30));

    // 모듈만 보면 풀 설정이 없다
    assertThat(LegacyJndi.read(app).pool().review())
        .extracting(LegacyPool.Note::reason)
        .anyMatch(r -> r.contains("WAS 풀 설정 파일이 없다"));

    LegacyJndi.Plan plan = LegacyJndi.read(app, List.of(t.resolve("ops/jeus/domain.xml")));

    assertThat(plan.pool().source())
        .isEqualTo(
            "모듈 밖 jeus/domain.xml 데이터소스 BANK_DS (JEUS 클러스터 데이터소스, 구성 BANK_DS1·BANK_DS2 의 풀)");
    String prod = ProjectBuild.prodConfig(plan);
    assertThat(prod)
        .contains(
            "hikari.maximum-pool-size=${SYSMRI_DB_POOL_MAX:30}",
            "hikari.connection-timeout=${SYSMRI_DB_CONNECT_TIMEOUT_MS:5000}")
        .doesNotContain("bank-db", "vbank_app", "c2VjcmV0", t.toString());
  }

  @Test
  void 클러스터_구성마다_풀_값이_다르면_고르지_않고_검토(@TempDir Path t) throws Exception {
    Path app = t.resolve("app");
    springLookup(app);
    write(app, "src/main/webapp/WEB-INF/jeus-web-dd.xml", JEUS_DD);
    write(t, "ops/jeus/domain.xml", cluster(30, 20));

    LegacyJndi.Plan plan = LegacyJndi.read(app, List.of(t.resolve("ops")));

    assertThat(plan.pool().lines()).isEmpty();
    assertThat(plan.pool().review())
        .extracting(LegacyPool.Note::reason)
        .anyMatch(r -> r.contains("구성마다 풀 값이 다르다"));
  }

  @Test
  void Tomcat_ResourceLink_는_모듈_밖_server_xml_전역_자원에서_풀_값을_찾고_Context_안_자원은_전역이_아니다(@TempDir Path t)
      throws Exception {
    Path app = t.resolve("app");
    springLookup(app);
    write(
        app,
        "src/main/webapp/META-INF/context.xml",
        """
        <Context>
          <ResourceLink name="jdbc/bankDS" global="jdbc/BankGlobal" type="javax.sql.DataSource"/>
        </Context>
        """);
    write(t, "tomcat/conf/server.xml", SERVER_XML);

    LegacyJndi.Plan plan = LegacyJndi.read(app, List.of(t.resolve("tomcat/conf")));

    assertThat(plan.jndi().origin())
        .endsWith("→ META-INF/context.xml jdbc/bankDS = jdbc/BankGlobal");
    assertThat(plan.pool().source())
        .isEqualTo("모듈 밖 tomcat/conf/server.xml 자원 jdbc/BankGlobal (Tomcat 기본 풀)");
    assertThat(ProjectBuild.prodConfig(plan))
        .contains(
            "hikari.maximum-pool-size=${SYSMRI_DB_POOL_MAX:40}",
            "hikari.connection-timeout=${SYSMRI_DB_CONNECT_TIMEOUT_MS:8000}")
        .doesNotContain("changeit", "vbank_app", "bank-db");

    LegacyWas.Read read =
        LegacyWas.read(app, app.resolve("src/main/webapp"), List.of(t.resolve("tomcat/conf")));
    assertThat(read.sources()).extracting(s -> s.bean().id()).containsExactly("jdbc/BankGlobal");
  }

  @Test
  void 모듈_밖_이름_대응이_서로_다르면_고르지_않고_모듈_안_대응이_있으면_그것이_먼저(@TempDir Path t) throws Exception {
    Path app = t.resolve("app");
    springLookup(app);
    write(t, "ops/a/jeus-web-dd.xml", JEUS_DD);
    write(t, "ops/b/jeus-web-dd.xml", JEUS_DD.replace("BANK_DS<", "OTHER_DS<"));
    write(t, "ops/domain.xml", cluster(30, 30));

    LegacyJndi.Plan plan = LegacyJndi.read(app, List.of(t.resolve("ops")));
    assertThat(plan.pool().review())
        .extracting(LegacyPool.Note::reason)
        .anyMatch(r -> r.contains("전역 이름 대응이 모듈 밖 WAS 설정마다 다르다"));

    write(app, "src/main/webapp/WEB-INF/jeus-web-dd.xml", JEUS_DD);
    LegacyJndi.Plan inner = LegacyJndi.read(app, List.of(t.resolve("ops")));
    assertThat(inner.jndi().origin()).endsWith("→ WEB-INF/jeus-web-dd.xml jdbc/bankDS = BANK_DS");
    assertThat(inner.pool().lines()).isNotEmpty();
  }

  @Test
  void agent_properties_의_was_config_는_파일_폴더_기준_상대_경로이고_명령행이_대신한다(@TempDir Path t)
      throws Exception {
    write(t, "ops/jeus/domain.xml", cluster(30, 30));
    write(t, "ops/tomcat/conf/server.xml", SERVER_XML);
    write(
        t,
        "sys/db/agent.properties",
        "was.config = ../../ops/jeus/domain.xml, ../../ops/tomcat/conf\n");

    AgentSettings s = AgentSettings.load(t.resolve("sys/db/agent.properties"));
    assertThat(s.was())
        .containsExactly(
            t.resolve("ops/jeus/domain.xml").toAbsolutePath(),
            t.resolve("ops/tomcat/conf").toAbsolutePath());
    assertThat(ReportWriter.settings(s)).contains("모듈 밖 WAS 설정");

    // 명령행만 주면 스키마 옆 파일 위에 겹친다(포트·자리표시자는 파일 것 그대로)
    AgentSettings cli = AgentSettings.wasOnly(List.of(t.resolve("ops/tomcat/conf")));
    AgentSettings resolved = AgentSettings.resolve(cli, t.resolve("sys/db/schema.sql"));
    assertThat(resolved.file()).isEqualTo(t.resolve("sys/db/agent.properties"));
    assertThat(resolved.was()).containsExactly(t.resolve("ops/tomcat/conf"));

    write(t, "bad/agent.properties", "was.config = ../none\n");
    assertThatThrownBy(() -> AgentSettings.load(t.resolve("bad/agent.properties")))
        .hasMessageContaining("WAS 설정 경로가 없다");
    assertThatThrownBy(() -> AgentSettings.wasOnly(List.of(t.resolve("none"))))
        .hasMessageContaining("--was-config");
  }
}
