package io.github.drsmin.sysmri.lang.java;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.drsmin.sysmri.core.model.CodeEdge;
import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.EdgeKind;
import io.github.drsmin.sysmri.core.spi.LanguageAnalyzer;
import io.github.drsmin.sysmri.core.spi.SourceFile;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * SQL 튜닝 소견 재료(D-102): 조건 태그를 뺀 늘 실행되는 SQL({@code sql.always}), 문자열 치환 이름({@code sql.subst}),
 * {@code --} 줄 주석, 반복 몸체 안 호출 지점({@code java.loop}).
 */
class SqlTuningInputsTest {

  private static LanguageAnalyzer.Result analyze(String... pathAndSource) {
    LanguageAnalyzer.Pipeline<JavaAnalyzer.Parsed> pipeline = new JavaAnalyzer().pipeline();
    List<JavaAnalyzer.Parsed> parsed = new ArrayList<>();
    for (int i = 0; i < pathAndSource.length; i += 2) {
      parsed.add(pipeline.parse(new SourceFile(pathAndSource[i], pathAndSource[i + 1])));
    }
    return pipeline.link(parsed);
  }

  private static CodeNode node(LanguageAnalyzer.Result r, String id) {
    return r.nodes().stream().filter(n -> n.id().equals(id)).findFirst().orElseThrow();
  }

  private static CodeEdge edge(LanguageAnalyzer.Result r, String from, EdgeKind kind, String to) {
    return r.edges().stream()
        .filter(e -> e.from().equals(from) && e.kind() == kind && e.to().equals(to))
        .findFirst()
        .orElseThrow(() -> new AssertionError(from + " -" + kind + "-> " + to + " 없음"));
  }

  @Test
  void 조건_태그를_뺀_SQL_과_치환_이름을_남기고_줄_주석이_뒤를_삼키지_않는다() {
    var r =
        analyze(
            "m/src/main/resources/AMapper.xml",
            """
            <mapper namespace="a">
              <select id="list">
                SELECT ID, NM -- 이름 컬럼
                FROM TB_A
                <where>
                  <if test="id != null">AND ID = #{id}</if>
                  <if test="nm != null">AND NM LIKE '%' || #{nm} || '%'</if>
                </where>
                ORDER BY ${sort}
                LIMIT ${size}
              </select>
              <update id="mod">
                UPDATE TB_A SET NM = #{nm}
                <where><if test="id != null">ID = #{id}</if></where>
              </update>
              <select id="plain">SELECT ID FROM TB_A WHERE ID = #{id}</select>
            </mapper>
            """);
    var list = node(r, "sqlmap:a.list").attributes();
    assertThat(list.get("text.sql"))
        .startsWith("SELECT ID, NM FROM TB_A WHERE ID = ?")
        .contains("ORDER BY __DYN__");
    assertThat(list)
        .containsEntry("sql.always", "SELECT ID, NM FROM TB_A ORDER BY __DYN__ LIMIT __DYN__");
    assertThat(list).containsEntry("sql.subst", "sort,size").containsEntry("sql.dynamic", "2");
    assertThat(node(r, "sqlmap:a.mod").attributes())
        .containsEntry("sql.always", "UPDATE TB_A SET NM = ?");
    assertThat(node(r, "sqlmap:a.plain").attributes())
        .doesNotContainKeys("sql.always", "sql.subst", "sql.dynamic");
  }

  @Test
  void 반복_몸체와_스트림_람다_안_호출에만_반복_지점을_단다() {
    var r =
        analyze(
            "src/main/java/a/OrderService.java",
            """
            package a;
            public class OrderService {
                private OrderDao dao;
                public void each(java.util.List<String> ids) {
                    dao.list();
                    for (String id : ids) {
                        dao.get(id);
                    }
                }
                public void stream(java.util.List<String> ids) {
                    ids.stream().map(id -> dao.get(id)).toList();
                }
            }
            """,
            "src/main/java/a/OrderDao.java",
            """
            package a;
            public class OrderDao {
                private org.mybatis.spring.SqlSessionTemplate sql;
                public Object get(String id) { return sql.selectOne("a.get", id); }
                public Object list() { return sql.selectList("a.get"); }
            }
            """,
            "src/main/resources/a.xml",
            """
            <mapper namespace="a"><select id="get">SELECT ID FROM TB_A WHERE ID = #{id}</select></mapper>
            """);
    assertThat(
            edge(r, "java:a.OrderService#each", EdgeKind.CALLS, "java:a.OrderDao#get").attributes())
        .containsEntry("java.loop", "src/main/java/a/OrderService.java:7");
    assertThat(
            edge(r, "java:a.OrderService#each", EdgeKind.CALLS, "java:a.OrderDao#list")
                .attributes())
        .doesNotContainKey("java.loop");
    assertThat(
            edge(r, "java:a.OrderService#stream", EdgeKind.CALLS, "java:a.OrderDao#get")
                .attributes())
        .containsEntry("java.loop", "src/main/java/a/OrderService.java:11");
    assertThat(edge(r, "java:a.OrderDao#get", EdgeKind.EXECUTES, "sqlmap:a.get").attributes())
        .doesNotContainKey("java.loop");
  }
}
