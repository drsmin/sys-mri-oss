package io.github.drsmin.sysmri.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LegacyPoolTest {

  private static final String BEANS =
      """
      <?xml version="1.0" encoding="UTF-8"?>
      <beans xmlns="http://www.springframework.org/schema/beans"
             xmlns:context="http://www.springframework.org/schema/context"
             xmlns:p="http://www.springframework.org/schema/p">
      %s
      </beans>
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

  @Test
  void 벤치마크_원본_dbcp_의_자리표시자를_풀어_최대_풀_크기와_검사_문장을_옮긴다() throws IOException {
    LegacyPool.Mapping m = LegacyPool.read(Path.of("../benchmark/bank-core").toAbsolutePath());

    assertThat(m.source())
        .isEqualTo(
            "spring/context-common.xml 빈 dataSource (org.apache.commons.dbcp.BasicDataSource)");
    assertThat(m.lines().get("maximum-pool-size").value()).isEqualTo("20");
    assertThat(m.lines().get("maximum-pool-size").origin())
        .isEqualTo("maxActive=${jdbc.maxActive} (= 20)");
    assertThat(m.lines().get("connection-test-query").value()).isEqualTo("SELECT 1 FROM DUAL");
    assertThat(m.review()).isEmpty();

    String prod = ProjectBuild.prodConfig(m);
    assertThat(prod)
        .contains(
            "#   원본 maxActive=${jdbc.maxActive} (= 20)\n"
                + "spring.datasource.hikari.maximum-pool-size=${SYSMRI_DB_POOL_MAX:20}",
            "spring.datasource.hikari.minimum-idle=${SYSMRI_DB_POOL_MIN:2}",
            "spring.datasource.hikari.connection-test-query=SELECT 1 FROM DUAL",
            "spring.datasource.url=${SYSMRI_DB_URL}")
        // 접속 주소·계정·비밀번호 값은 옮기지 않는다(D-042)
        .doesNotContain("bank-db.internal", "vbank_app", "changeit", "검토");
    assertThat(ProjectBuild.writtenBySysmri(prod)).isTrue();
  }

  @Test
  void 뜻이_같은_속성은_단위를_맞춰_옮기고_같은_설정이_없거나_범위_밖이면_검토로_남긴다(@TempDir Path p) throws IOException {
    module(
        p,
        """
        <context:property-placeholder location="classpath:config/jdbc.properties"/>
        <bean id="dataSource" class="org.apache.commons.dbcp2.BasicDataSource"
              p:minIdle="${pool.min}" p:password="${jdbc.password}">
          <property name="maxTotal" value="${pool.max:30}"/>
          <property name="maxWaitMillis"><value>${pool.wait}</value></property>
          <property name="maxIdle" value="8"/>
          <property name="initialSize" value="4"/>
          <property name="validationQueryTimeout" value="2"/>
          <property name="testOnBorrow" value="true"/>
          <property name="maxConnLifetimeMillis" value="-1"/>
          <property name="minEvictableIdleTimeMillis" value="60000"/>
          <property name="defaultTransactionIsolation" value="2"/>
          <property name="defaultAutoCommit" value="false"/>
          <property name="removeAbandoned" value="true"/>
          <property name="numTestsPerEvictionRun" value="${pool.tests}"/>
          <property name="connectionInitSqls">
            <list><value>ALTER SESSION SET NLS_DATE_FORMAT='YYYYMMDD'</value></list>
          </property>
          <property name="connectionProperties" value="password=secret1"/>
        </bean>
        """,
        "pool.min=5\npool.wait=3000\njdbc.password=secret2\n");

    LegacyPool.Mapping m = LegacyPool.read(p);

    assertThat(m.lines())
        .hasEntrySatisfying("maximum-pool-size", l -> assertThat(l.value()).isEqualTo("30"))
        .hasEntrySatisfying("minimum-idle", l -> assertThat(l.value()).isEqualTo("5"))
        .hasEntrySatisfying("connection-timeout", l -> assertThat(l.value()).isEqualTo("3000"))
        .hasEntrySatisfying("validation-timeout", l -> assertThat(l.value()).isEqualTo("2000"))
        .hasEntrySatisfying("max-lifetime", l -> assertThat(l.value()).isEqualTo("0"))
        .hasEntrySatisfying(
            "transaction-isolation",
            l -> assertThat(l.value()).isEqualTo("TRANSACTION_READ_COMMITTED"))
        .hasEntrySatisfying("auto-commit", l -> assertThat(l.value()).isEqualTo("false"))
        .hasEntrySatisfying(
            "connection-init-sql",
            l -> assertThat(l.value()).isEqualTo("ALTER SESSION SET NLS_DATE_FORMAT='YYYYMMDD'"))
        // 원본은 유휴 정리 스레드가 꺼져 있어 쓰이지 않던 값 — 옮기면 동작이 바뀐다
        .doesNotContainKey("idle-timeout");
    assertThat(m.review())
        .extracting(LegacyPool.Note::property)
        .containsExactly(
            "maxIdle=8",
            "initialSize=4",
            "minEvictableIdleTimeMillis=60000",
            "removeAbandoned=true",
            "numTestsPerEvictionRun=${pool.tests}",
            "connectionProperties=(값 생략)");
    assertThat(m.review().get(4).reason()).contains("${pool.tests}");
    assertThat(m.same()).extracting(LegacyPool.Note::property).containsExactly("testOnBorrow=true");

    String prod = ProjectBuild.prodConfig(m);
    assertThat(prod)
        .contains(
            "spring.datasource.hikari.maximum-pool-size=${SYSMRI_DB_POOL_MAX:30}",
            "#   원본 maxWaitMillis=${pool.wait} (= 3000)\n"
                + "spring.datasource.hikari.connection-timeout=${SYSMRI_DB_CONNECT_TIMEOUT_MS:3000}",
            "spring.datasource.hikari.validation-timeout=2000",
            "# 검토 — 옮기지 못했다",
            "#   maxIdle=8 — HikariCP 에 유휴 상한이 따로 없다")
        .doesNotContain("secret1", "secret2");
  }

  @Test
  void 무한_대기와_무제한_풀은_옮기지_않고_기본값을_둔다(@TempDir Path p) throws IOException {
    module(
        p,
        """
        <bean id="ds" class="org.apache.commons.dbcp.BasicDataSource">
          <property name="maxActive" value="-1"/>
          <property name="maxWait" value="-1"/>
          <property name="minIdle" value="many"/>
          <property name="timeBetweenEvictionRunsMillis" value="30000"/>
          <property name="minEvictableIdleTimeMillis" value="120000"/>
        </bean>
        """,
        "");

    LegacyPool.Mapping m = LegacyPool.read(p);

    assertThat(m.lines()).containsOnlyKeys("idle-timeout");
    assertThat(m.review())
        .extracting(LegacyPool.Note::property)
        .containsExactly(
            "maxActive=-1", "maxWait=-1", "minIdle=many", "timeBetweenEvictionRunsMillis=30000");
    assertThat(ProjectBuild.prodConfig(m))
        .contains(
            "spring.datasource.hikari.maximum-pool-size=${SYSMRI_DB_POOL_MAX:10}",
            "spring.datasource.hikari.connection-timeout=${SYSMRI_DB_CONNECT_TIMEOUT_MS:5000}",
            "spring.datasource.hikari.idle-timeout=120000");
  }

  @Test
  void 연결_대기가_짧아_기본_검사_제한이_넘으면_검토로_남긴다(@TempDir Path p) throws IOException {
    module(
        p,
        "<bean id=\"ds\" class=\"org.apache.commons.dbcp.BasicDataSource\" p:maxWait=\"1000\"/>",
        "");

    LegacyPool.Mapping m = LegacyPool.read(p);

    assertThat(m.lines()).containsOnlyKeys("connection-timeout");
    assertThat(m.review())
        .singleElement()
        .satisfies(n -> assertThat(n.reason()).contains("3000ms"));
  }

  @Test
  void 데이터소스가_여럿이면_dataSource_만_옮기고_JNDI_와_다른_풀은_검토로(@TempDir Path p) throws IOException {
    module(
        p,
        """
        <bean id="dataSource" class="org.apache.commons.dbcp.BasicDataSource" p:maxActive="15"/>
        <bean id="batchDs" class="org.apache.commons.dbcp.BasicDataSource" p:maxActive="3"/>
        <bean id="c3p0" class="com.mchange.v2.c3p0.ComboPooledDataSource"/>
        <bean id="jndi" class="org.springframework.jndi.JndiObjectFactoryBean">
          <property name="jndiName" value="java:comp/env/jdbc/legacyDS"/>
        </bean>
        """,
        "");

    LegacyJndi.Plan plan = LegacyJndi.read(p);
    LegacyPool.Mapping m = plan.pool();

    assertThat(plan.jndi()).isNull(); // 기본 데이터소스(id dataSource)는 dbcp 다(D-067)
    assertThat(m.lines().get("maximum-pool-size").value()).isEqualTo("15");
    assertThat(m.review())
        .extracting(LegacyPool.Note::reason)
        .anySatisfy(r -> assertThat(r).contains("java:comp/env/jdbc/legacyDS", "jndi-name"))
        .anySatisfy(r -> assertThat(r).contains("ComboPooledDataSource"))
        .anySatisfy(r -> assertThat(r).contains("batchDs"));
  }

  @Test
  void 원본에_dbcp_가_없으면_기본값과_그_사실을_적는다(@TempDir Path p) throws IOException {
    LegacyPool.Mapping m = LegacyPool.read(p);

    assertThat(m.source()).isEmpty();
    assertThat(ProjectBuild.prodConfig(m))
        .contains(
            "원본 풀 설정에서 옮긴 값이 없어 SYS-MRI 기본값이다",
            "찾지 못했다",
            "spring.datasource.hikari.maximum-pool-size=${SYSMRI_DB_POOL_MAX:10}");
    assertThat(ProjectBuild.prodConfig()).doesNotContain("검토");
  }
}
