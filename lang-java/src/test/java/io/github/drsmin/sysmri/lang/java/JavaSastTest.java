package io.github.drsmin.sysmri.lang.java;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.drsmin.sysmri.core.security.SastRule;
import io.github.drsmin.sysmri.core.security.SastScan;
import io.github.drsmin.sysmri.core.spi.SourceFile;
import io.github.drsmin.sysmri.core.tuning.Certainty;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Java 플러그인 코드 보안 점검 규칙 표(D-119): 입력이 같은 문장이면 확정, 변수로 이으면 추정, 주석·바인드·리터럴은 소견 없음. */
class JavaSastTest {

  private static List<SastScan.Hit> scan(String path, String src) {
    String name = path.substring(path.lastIndexOf('/') + 1);
    List<SastScan.Hit> hits = JavaSast.scan(new SourceFile(path, src), JavaSourceKind.of(name));
    return hits == null ? List.of() : hits;
  }

  private static List<SastScan.Hit> java(String body) {
    return scan("src/main/java/a/A.java", "class A {\n" + body + "\n}\n");
  }

  private static SastScan.Hit only(List<SastScan.Hit> hits, SastRule rule) {
    List<SastScan.Hit> of = hits.stream().filter(h -> h.rule() == rule).toList();
    assertThat(of).as(hits.toString()).hasSize(1);
    return of.get(0);
  }

  @Test
  void sqlConcatWithRequestIsStatementAndViaVariableIsInferred() {
    SastScan.Hit direct =
        only(
            java(
                """
                void a(HttpServletRequest request, Statement st) throws Exception {
                  st.executeQuery("SELECT * FROM ACCT WHERE ID = '" + request.getParameter("id") + "'");
                }"""),
            SastRule.SQL_INJECTION);
    assertThat(direct.variant()).isEqualTo("input");
    assertThat(direct.certainty()).isEqualTo(Certainty.STATEMENT);

    SastScan.Hit built =
        only(
            java(
                """
                void b(HttpServletRequest req, Connection c) throws Exception {
                  String id = req.getParameter("id");
                  StringBuilder sb = new StringBuilder();
                  sb.append("SELECT NAME FROM CUST ");
                  sb.append(" WHERE CUST_NO = '").append(id).append("'");
                  c.createStatement().executeQuery(sb.toString());
                }"""),
            SastRule.SQL_INJECTION);
    assertThat(built.variant()).isEqualTo("input");
    assertThat(built.certainty()).isEqualTo(Certainty.INFERRED);
    assertThat(built.note()).contains("조합한 SQL 변수 sb").contains("입력 변수 id");
    assertThat(built.line()).isEqualTo(7);
  }

  @Test
  void multiLineConcatIsDynamicWithoutKnownInput() {
    SastScan.Hit h =
        only(
            java(
                """
                List q(JdbcTemplate jdbc, String sort) {
                  String sql = "SELECT * FROM TX"
                      + " ORDER BY " + sort;
                  return jdbc.queryForList(sql);
                }"""),
            SastRule.SQL_INJECTION);
    assertThat(h.variant()).isEqualTo("dynamic");
    assertThat(h.certainty()).isEqualTo(Certainty.INFERRED);
  }

  @Test
  void bindVariablesConstantsAndCommentsAreClean() {
    assertThat(
            java(
                """
                static final String T = "ACCT";
                void c(Connection c, String id) throws Exception {
                  // c.createStatement().executeQuery("SELECT * FROM X WHERE A='" + id + "'");
                  /* st.execute("DELETE FROM X WHERE A=" + id); */
                  PreparedStatement ps = c.prepareStatement("SELECT * FROM " + T + " WHERE ID = ?");
                  ps.setString(1, id);
                  ps.executeQuery();
                  String s = "select-box";
                }"""))
        .isEmpty();
  }

  @Test
  void cryptoSecretsCommandsAndLogs() {
    List<SastScan.Hit> hits =
        java(
            """
            private static final String DB_PASSWORD = "Bank!2024pw";
            private static final String PASSWORD_PARAM = "password";
            void d(String cmd, String userPwd, String acctNo) throws Exception {
              MessageDigest md = MessageDigest.getInstance("MD5");
              Cipher c = Cipher.getInstance("DES/ECB/PKCS5Padding");
              Runtime.getRuntime().exec(cmd);
              Runtime.getRuntime().exec("ls -al");
              log.info("login {} {}", userPwd, acctNo);
              log.info("password changed");
              String otp = String.valueOf(new Random().nextInt(999999));
            }""");
    SastScan.Hit secret = only(hits, SastRule.SECRET);
    assertThat(secret.evidence()).isEqualTo("DB_PASSWORD = Ba***(11자)").doesNotContain("2024");
    assertThat(hits.stream().filter(h -> h.rule() == SastRule.CRYPTO_WEAK).map(h -> h.variant()))
        .containsExactly("hash", "cipher");
    assertThat(only(hits, SastRule.CMD_INJECTION).line()).isEqualTo(7);
    assertThat(only(hits, SastRule.LOG_SENSITIVE).line()).isEqualTo(9);
    assertThat(only(hits, SastRule.RANDOM_WEAK).line()).isEqualTo(11);
  }

  @Test
  void jspScriptletsAndElParams() {
    List<SastScan.Hit> hits =
        scan(
            "src/main/webapp/WEB-INF/jsp/a.jsp",
            """
            <%-- <%= request.getParameter("x") %> --%>
            <div><%= request.getParameter("q") %></div>
            <c:out value="${param.q}"/>
            <input value="${param.name}">
            <c:if test="${param.mode == 'a'}">x</c:if>
            <c:out value="${row.memo}" escapeXml="false"/>
            """);
    assertThat(hits)
        .extracting(SastScan.Hit::line, SastScan.Hit::variant)
        .containsExactly(
            org.assertj.core.groups.Tuple.tuple(2, "input"),
            org.assertj.core.groups.Tuple.tuple(4, "input"),
            org.assertj.core.groups.Tuple.tuple(6, "template"));
  }

  @Test
  void configFilesKeepPlaceholdersAndEncryptedValuesQuiet() {
    List<SastScan.Hit> props =
        scan(
            "src/main/resources/application.properties",
            """
            # db.password=commented
            spring.datasource.password=s3cretPw
            spring.datasource.username=bank
            other.password=${DB_PASSWORD}
            enc.password=ENC(abcdefg)
            login.password.label=비밀번호
            server.error.include-stacktrace=always
            """);
    assertThat(props)
        .extracting(SastScan.Hit::rule, SastScan.Hit::line)
        .containsExactly(
            org.assertj.core.groups.Tuple.tuple(SastRule.SECRET, 2),
            org.assertj.core.groups.Tuple.tuple(SastRule.DEBUG_ON, 7));
    List<SastScan.Hit> xml =
        scan(
            "src/main/webapp/META-INF/context.xml",
            """
            <Context>
              <Resource name="jdbc/bank" username="bank" password="tomcatPw1"/>
              <bean><property name="password" value="${jdbc.password}"/></bean>
            </Context>""");
    assertThat(only(xml, SastRule.SECRET).line()).isEqualTo(2);
  }

  @Test
  void testSourcesAreNotScanned() {
    assertThat(
            JavaSast.scan(
                new SourceFile(
                    "src/test/java/a/ATest.java", "class A { String password = \"x1234\"; }"),
                JavaSourceKind.JAVA))
        .isNull();
  }

  @Test
  void 바인드_자리표와_상수_목록_테이블_이름은_SQL_조합으로_보지_않는다() {
    // D-134: sys-mri 자체 점검에서 나온 오탐 — IN (?, ?, …) 자리표·코드에 박힌 테이블 목록.
    List<SastScan.Hit> hits =
        java(
            """
            static final List<String> TABLES = List.of("nodes", "edges");
            void a(Connection c, List<String> ids) throws Exception {
              String in = String.join(", ", Collections.nCopies(ids.size(), "?"));
              c.prepareStatement("SELECT id FROM nodes WHERE id IN (" + in + ")");
              for (String table : TABLES) {
                c.prepareStatement("DELETE FROM " + table + " WHERE system_id = ?");
              }
            }
            void b(Connection c, String name) throws Exception {
              c.prepareStatement("DELETE FROM " + name + " WHERE system_id = ?");
            }""");
    assertThat(hits.stream().filter(h -> h.rule() == SastRule.SQL_INJECTION))
        .extracting(SastScan.Hit::line)
        .containsExactly(11);
  }
}
