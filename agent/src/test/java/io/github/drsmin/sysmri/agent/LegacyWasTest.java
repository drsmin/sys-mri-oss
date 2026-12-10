package io.github.drsmin.sysmri.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** 자바 코드 JNDI 조회와 JEUS·WebLogic 데이터소스 설정 읽기(D-071). */
class LegacyWasTest {

  private static final String JEUS_DD =
      """
      <jeus-web-dd xmlns="http://www.tmaxsoft.com/xml/ns/jeus">
        <res-ref>
          <jndi-info>
            <ref-name>jdbc/bankDS</ref-name>
            <export-name>BANK_DS</export-name>
          </jndi-info>
        </res-ref>
      </jeus-web-dd>
      """;

  private static final String JEUS_DOMAIN =
      """
      <domain xmlns="http://www.tmaxsoft.com/xml/ns/jeus" version="8.0">
        <resources>
          <data-source>
            <database>
              <data-source-id>BANK_DS</data-source-id>
              <export-name>BANK_DS</export-name>
              <data-source-class-name>oracle.jdbc.pool.OracleConnectionPoolDataSource</data-source-class-name>
              <vendor>oracle</vendor>
              <server-name>bank-db.internal</server-name>
              <port-number>1521</port-number>
              <database-name>BANK</database-name>
              <user>vbank_app</user>
              <password>{DES}c2VjcmV0</password>
              <auto-commit>%s</auto-commit>
              <isolation-level>TRANSACTION_READ_COMMITTED</isolation-level>
              <connection-pool>
                <pooling><min>5</min><max>%s</max><step>2</step><period>600000</period></pooling>
                <wait-free-connection><enable-wait>true</enable-wait><wait-time>8000</wait-time></wait-free-connection>
                <max-use-count>0</max-use-count>
                <stmt-caching-size>20</stmt-caching-size>
                <connection-validation>
                  <check-query>SELECT 1 FROM DUAL</check-query>
                  <check-query-timeout>2000</check-query-timeout>
                  <check-query-period>60000</check-query-period>
                </connection-validation>
              </connection-pool>
            </database>
          </data-source>
          <data-source>
            <database>
              <export-name>BATCH_DS</export-name>
              <connection-pool><pooling><max>3</max></pooling></connection-pool>
            </database>
          </data-source>
        </resources>
      </domain>
      """;

  private static void write(Path dir, String file, String text) throws IOException {
    Path f = dir.resolve(file);
    Files.createDirectories(f.getParent());
    Files.writeString(f, text, StandardCharsets.UTF_8);
  }

  private static void springLookup(Path p, String jndiName) throws IOException {
    write(
        p,
        "src/main/resources/spring/context.xml",
        """
        <beans xmlns="http://www.springframework.org/schema/beans"
               xmlns:jee="http://www.springframework.org/schema/jee">
          <jee:jndi-lookup id="dataSource" jndi-name="%s"/>
        </beans>
        """
            .formatted(jndiName));
  }

  @Test
  void JEUS_웹_모듈_대응으로_전역_이름을_찾아_domain_xml_풀_값을_옮기고_접속_값은_뺀다(@TempDir Path p) throws Exception {
    springLookup(p, "jdbc/bankDS");
    write(p, "src/main/webapp/WEB-INF/jeus-web-dd.xml", JEUS_DD);
    write(p, "was/jeus/config/domain.xml", JEUS_DOMAIN.formatted("false", "30"));

    LegacyJndi.Plan plan = LegacyJndi.read(p);

    assertThat(plan.jndi().name()).isEqualTo("java:comp/env/jdbc/bankDS");
    assertThat(plan.jndi().origin()).endsWith("→ WEB-INF/jeus-web-dd.xml jdbc/bankDS = BANK_DS");
    assertThat(plan.pool().source())
        .isEqualTo("was/jeus/config/domain.xml 데이터소스 BANK_DS (JEUS 데이터소스)");
    String prod = ProjectBuild.prodConfig(plan);
    assertThat(prod)
        .contains(
            "spring.datasource.jndi-name=${SYSMRI_DB_JNDI:java:comp/env/jdbc/bankDS}",
            "hikari.maximum-pool-size=${SYSMRI_DB_POOL_MAX:30}",
            "hikari.minimum-idle=${SYSMRI_DB_POOL_MIN:5}",
            "hikari.connection-timeout=${SYSMRI_DB_CONNECT_TIMEOUT_MS:8000}",
            "hikari.validation-timeout=2000",
            "hikari.connection-test-query=SELECT 1 FROM DUAL",
            "hikari.auto-commit=false",
            "hikari.transaction-isolation=TRANSACTION_READ_COMMITTED",
            "원본 pooling/max=30",
            "pooling/step=2 — HikariCP 는 연결을 하나씩 늘린다",
            "stmt-caching-size=20 — 문장 캐시는");
    // 접속 주소·계정·비밀번호는 읽지도 적지도 않는다. 다른 데이터소스(BATCH_DS)는 이 앱 것이 아니다
    assertThat(prod)
        .doesNotContain("bank-db", "vbank_app", "c2VjcmV0", "BATCH_DS", "enable-wait 없음");
    assertThat(LegacyJndi.contextXml(plan))
        .contains("maximumPoolSize=\"30\"", "원본 was/jeus/config/domain.xml");
  }

  @Test
  void JEUS_enable_wait_가_없으면_대기_시간을_옮기지_않고_JEUS_기본_동작_차이를_검토로(@TempDir Path p) throws Exception {
    springLookup(p, "java:/BANK_DS");
    write(
        p,
        "deploy/JEUSMain.xml",
        """
        <jeus-system xmlns="http://www.tmaxsoft.com/xml/ns/jeus">
          <resource><data-source><database>
            <export-name>java:/BANK_DS</export-name>
            <connection-pool>
              <pooling><max>0</max></pooling>
              <wait-free-connection><wait-time>5000</wait-time></wait-free-connection>
              <check-query>select 1 from dual</check-query>
              <max-use-count>500</max-use-count>
            </connection-pool>
          </database></data-source></resource>
        </jeus-system>
        """);

    LegacyPool.Mapping m = LegacyJndi.read(p).pool();

    assertThat(m.source()).isEqualTo("deploy/JEUSMain.xml 데이터소스 java:/BANK_DS (JEUS 6 데이터소스)");
    assertThat(m.lines()).containsOnlyKeys("connection-test-query");
    assertThat(m.review())
        .extracting(LegacyPool.Note::property)
        .contains(
            "pooling/max=0",
            "wait-free-connection/wait-time=5000",
            "max-use-count=500",
            "wait-free-connection/enable-wait 없음");
  }

  @Test
  void WebLogic_config_xml_이_가리키는_JDBC_모듈에서_초를_ms_로_바꾸고_검사_테이블을_문장으로(@TempDir Path p)
      throws Exception {
    springLookup(p, "jdbc/bankDS");
    write(
        p,
        "src/main/webapp/WEB-INF/weblogic.xml",
        """
        <weblogic-web-app xmlns="http://xmlns.oracle.com/weblogic/weblogic-web-app">
          <resource-description>
            <res-ref-name>jdbc/bankDS</res-ref-name>
            <jndi-name>jdbc.bank.ds</jndi-name>
          </resource-description>
        </weblogic-web-app>
        """);
    write(
        p,
        "wls/config/config.xml",
        """
        <domain xmlns="http://xmlns.oracle.com/weblogic/domain">
          <jdbc-system-resource>
            <name>bankDS</name>
            <target>bankServer</target>
            <descriptor-file-name>jdbc/bank-ds.xml</descriptor-file-name>
          </jdbc-system-resource>
        </domain>
        """);
    write(
        p,
        "wls/config/jdbc/bank-ds.xml",
        """
        <jdbc-data-source xmlns="http://xmlns.oracle.com/weblogic/jdbc-data-source">
          <name>bankDS</name>
          <jdbc-driver-params>
            <url>jdbc:oracle:thin:@bank-db.internal:1521/BANK</url>
            <driver-name>oracle.jdbc.OracleDriver</driver-name>
            <properties><property><name>user</name><value>vbank_app</value></property></properties>
            <password-encrypted>{AES}c2VjcmV0</password-encrypted>
          </jdbc-driver-params>
          <jdbc-connection-pool-params>
            <initial-capacity>5</initial-capacity>
            <max-capacity>40</max-capacity>
            <min-capacity>5</min-capacity>
            <connection-reserve-timeout-seconds>6</connection-reserve-timeout-seconds>
            <test-connections-on-reserve>true</test-connections-on-reserve>
            <test-table-name>DUAL</test-table-name>
            <init-sql>SQL ALTER SESSION SET NLS_DATE_FORMAT='YYYYMMDD'</init-sql>
            <inactive-connection-timeout-seconds>0</inactive-connection-timeout-seconds>
            <statement-cache-size>10</statement-cache-size>
          </jdbc-connection-pool-params>
          <jdbc-data-source-params><jndi-name>jdbc/bank/ds</jndi-name></jdbc-data-source-params>
        </jdbc-data-source>
        """);

    LegacyJndi.Plan plan = LegacyJndi.read(p);

    assertThat(plan.pool().source())
        .isEqualTo("wls/config/jdbc/bank-ds.xml 데이터소스 jdbc/bank/ds (WebLogic JDBC 모듈)");
    assertThat(plan.pool().lines())
        .containsOnlyKeys(
            "maximum-pool-size",
            "minimum-idle",
            "connection-timeout",
            "connection-test-query",
            "connection-init-sql");
    assertThat(plan.pool().lines().get("connection-timeout").value()).isEqualTo("6000");
    assertThat(plan.pool().lines().get("connection-test-query").value())
        .isEqualTo("select count(*) from DUAL");
    assertThat(plan.pool().lines().get("connection-init-sql").value())
        .isEqualTo("ALTER SESSION SET NLS_DATE_FORMAT='YYYYMMDD'");
    assertThat(plan.pool().review())
        .extracting(LegacyPool.Note::property)
        .containsExactly("initial-capacity=5", "statement-cache-size=10");
    assertThat(ProjectBuild.prodConfig(plan) + LegacyJndi.contextXml(plan))
        .doesNotContain("bank-db", "vbank_app", "c2VjcmV0");
  }

  @Test
  void 같은_이름이_여러_WAS_설정에_다른_값으로_있으면_고르지_않고_검토(@TempDir Path p) throws Exception {
    springLookup(p, "BANK_DS");
    write(p, "was/dev/domain.xml", JEUS_DOMAIN.formatted("true", "10"));
    write(p, "was/prod/domain.xml", JEUS_DOMAIN.formatted("true", "50"));

    LegacyJndi.Plan plan = LegacyJndi.read(p);

    assertThat(plan.jndi().name()).isEqualTo("java:comp/env/BANK_DS");
    assertThat(plan.pool().lines()).isEmpty();
    assertThat(plan.pool().review())
        .extracting(LegacyPool.Note::reason)
        .anyMatch(r -> r.contains("여러 WAS 설정에 다른 풀 값") && r.contains("was/prod/domain.xml"));
  }

  @Test
  void 자바_코드의_InitialContext_lookup_을_문자열_상수_env_컨텍스트로_찾고_JMS_는_뺀다(@TempDir Path p)
      throws Exception {
    write(
        p,
        "src/main/java/com/bank/common/DbUtil.java",
        """
        package com.bank.common;
        import javax.naming.Context;
        import javax.naming.InitialContext;
        import javax.sql.DataSource;
        public class DbUtil {
          private static final String DS_NAME = "jdbc/bankDS";
          // DataSource old = (DataSource) ctx.lookup("jdbc/oldDS");
          static DataSource ds() throws Exception {
            Context env = (Context) new InitialContext().lookup("java:comp/env");
            Object q = new InitialContext().lookup("jms/noticeQueue");
            return (DataSource) env.lookup(DS_NAME);
          }
          static DataSource again() throws Exception {
            Context env = (Context) new InitialContext().lookup("java:comp/env");
            return (DataSource) env.lookup(DS_NAME);
          }
        }
        """);

    List<LegacyDataSources.Jndi> found = LegacyCodeJndi.read(p);

    assertThat(found).hasSize(1);
    assertThat(found.get(0).file()).isEqualTo("src/main/java/com/bank/common/DbUtil.java:11");
    assertThat(found.get(0).lookupName()).isEqualTo("java:comp/env/jdbc/bankDS");

    LegacyJndi.Plan plan = LegacyJndi.read(p);
    assertThat(plan.jndi().name()).isEqualTo("java:comp/env/jdbc/bankDS");
    assertThat(plan.jndi().origin())
        .isEqualTo(
            "src/main/java/com/bank/common/DbUtil.java:11 InitialContext.lookup"
                + " jndi-name=DS_NAME (= jdbc/bankDS) · resource-ref");
    assertThat(LegacyJndi.contextXml(plan)).contains("name=\"jdbc/bankDS\"");
  }

  @Test
  void 코드_조회_이름이_상수를_이은_식이면_접어서_찾는다(@TempDir Path p) throws Exception {
    write(
        p,
        "src/main/java/com/bank/common/Jndi.java",
        """
        package com.bank.common;
        public final class Jndi {
          public static final String ENV = "java:comp/env/";
          public static final String JDBC = ENV + "jdbc/";
          public static final String LOOP_A = LOOP_B + "a";
          public static final String LOOP_B = LOOP_A + "b";
        }
        """);
    write(
        p,
        "src/main/java/com/bank/Dao.java",
        """
        import javax.naming.InitialContext;
        import javax.sql.DataSource;
        class Dao {
          DataSource ds() throws Exception {
            return (DataSource) new InitialContext().lookup(Jndi.JDBC + "bankDS");
          }
          DataSource loop() throws Exception {
            return (DataSource) new InitialContext().lookup(Jndi.LOOP_A + "DS");
          }
        }
        """);

    List<LegacyDataSources.Jndi> found = LegacyCodeJndi.read(p);

    assertThat(found)
        .extracting(LegacyDataSources.Jndi::lookupName)
        .contains("java:comp/env/jdbc/bankDS");
    // 서로 부르는 상수는 못 푼 채로 남는다(멈춘다)
    assertThat(found)
        .filteredOn(j -> j.name().raw().startsWith("Jndi.LOOP_A"))
        .allSatisfy(j -> assertThat(j.name().value()).isNull());
  }

  @Test
  void 코드_조회_이름_상수를_못_풀면_켜지_않는다(@TempDir Path p) throws Exception {
    write(
        p,
        "src/main/java/com/bank/Dao.java",
        """
        import javax.naming.InitialContext;
        import javax.sql.DataSource;
        class Dao {
          DataSource ds(String n) throws Exception {
            return (DataSource) new InitialContext().lookup(Names.DS);
          }
        }
        """);

    LegacyJndi.Plan plan = LegacyJndi.read(p);

    assertThat(plan.jndi()).isNull();
    assertThat(plan.pool().review())
        .extracting(LegacyPool.Note::reason)
        .anyMatch(r -> r.contains("상수 Names.DS 의 값을 소스에서 하나로 못 찾아"));
  }
}
