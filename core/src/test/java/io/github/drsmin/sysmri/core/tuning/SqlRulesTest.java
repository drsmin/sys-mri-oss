package io.github.drsmin.sysmri.core.tuning;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** SQL 정적 규칙(D-102): 걸릴 것은 걸리고, 비슷하지만 괜찮은 것은 걸리지 않는다. */
class SqlRulesTest {

  private static List<String> ids(String type, String sql) {
    return ids(type, sql, null, null);
  }

  private static List<String> ids(String type, String sql, String always, String subst) {
    Map<String, String> a = new HashMap<>();
    a.put("sql.type", type);
    a.put("text.sql", sql);
    if (always != null) {
      a.put("sql.always", always);
    }
    if (subst != null) {
      a.put("sql.subst", subst);
    }
    return SqlRules.check(a).stream()
        .map(h -> h.rule().id() + (h.variant() == null ? "" : ":" + h.variant()))
        .toList();
  }

  private static SqlRules.Hit hit(String type, String sql, SqlRule rule) {
    return SqlRules.check(Map.of("sql.type", type, "text.sql", sql, "sql.subst", "x")).stream()
        .filter(h -> h.rule() == rule)
        .findFirst()
        .orElseThrow();
  }

  @Test
  void 문자열_치환은_확정이고_페이징만_치환이면_낮은_갈래() {
    assertThat(ids("SELECT", "SELECT a FROM t WHERE b = __DYN__", null, "b")).contains("subst");
    assertThat(ids("SELECT", "SELECT a FROM t WHERE b = ? LIMIT __DYN__", null, "n"))
        .contains("subst:paging");
    assertThat(hit("SELECT", "SELECT a FROM t WHERE b = __DYN__", SqlRule.SUBST).certainty())
        .isEqualTo(Certainty.STATEMENT);
    assertThat(ids("SELECT", "SELECT a FROM t WHERE b = ?")).doesNotContain("subst");
  }

  @Test
  void 조건_없는_수정_삭제는_높고_INSERT_는_걸리지_않는다() {
    assertThat(ids("UPDATE", "UPDATE t SET a = ?")).contains("write.nowhere");
    assertThat(ids("DELETE", "DELETE FROM t")).contains("write.nowhere");
    assertThat(ids("UPDATE", "UPDATE t SET a = ? WHERE id = ?")).doesNotContain("write.nowhere");
    assertThat(ids("INSERT", "INSERT INTO t (a) VALUES (?) ON DUPLICATE KEY UPDATE a = VALUES(a)"))
        .doesNotContain("write.nowhere");
  }

  @Test
  void 조건이_모두_동적이면_조건_빠짐() {
    assertThat(ids("UPDATE", "UPDATE t SET a = ? WHERE id = ?", "UPDATE t SET a = ?", null))
        .anyMatch(s -> s.startsWith("where.optional"));
    assertThat(
            ids("SELECT", "SELECT a FROM t WHERE b = ? LIMIT ?", "SELECT a FROM t LIMIT ?", null))
        .anyMatch(s -> s.startsWith("where.optional"));
  }

  @Test
  void 조건_없는_조회와_최댓값만_고르는_조회() {
    assertThat(ids("SELECT", "SELECT a, b FROM t")).contains("select.nowhere");
    assertThat(ids("SELECT", "SELECT MAX(seq) FROM t")).doesNotContain("select.nowhere");
    assertThat(ids("SELECT", "SELECT a FROM t WHERE b = ?")).doesNotContain("select.nowhere");
  }

  @Test
  void 앞_퍼센트_LIKE_와_컬럼_함수() {
    assertThat(ids("SELECT", "SELECT a FROM t WHERE nm LIKE '%' || ? || '%'"))
        .contains("like.leading");
    assertThat(ids("SELECT", "SELECT a FROM t WHERE nm LIKE '%abc'")).contains("like.leading");
    assertThat(ids("SELECT", "SELECT a FROM t WHERE nm LIKE CONCAT('%', ?, '%')"))
        .contains("like.leading");
    assertThat(ids("SELECT", "SELECT a FROM t WHERE nm LIKE 'abc%'"))
        .doesNotContain("like.leading");
    assertThat(ids("SELECT", "SELECT a FROM t WHERE SUBSTR(t.dt, 1, 6) = ?"))
        .contains("column.function");
    assertThat(ids("SELECT", "SELECT a FROM t WHERE t.dt = TO_CHAR(SYSDATE, 'YYYYMMDD')"))
        .doesNotContain("column.function");
  }

  @Test
  void OR_NOT_IN_부정과_암묵_형변환() {
    assertThat(ids("SELECT", "SELECT a FROM t WHERE b = ? OR c = ?")).contains("or");
    assertThat(ids("SELECT", "SELECT a FROM t WHERE b NOT IN (SELECT b FROM u)"))
        .contains("not.in.subquery");
    assertThat(ids("SELECT", "SELECT a FROM t WHERE b <> ?")).contains("negation");
    assertThat(ids("SELECT", "SELECT a FROM t WHERE use_yn = 1")).contains("implicit.conversion");
    assertThat(ids("SELECT", "SELECT a FROM t WHERE use_yn = 'Y'"))
        .doesNotContain("implicit.conversion");
  }

  @Test
  void SELECT_별표_카테시안_UNION_DISTINCT_스칼라_서브쿼리() {
    assertThat(ids("SELECT", "SELECT * FROM t WHERE a = ?")).contains("select.star");
    assertThat(ids("SELECT", "SELECT COUNT(*) FROM t WHERE a = ?")).doesNotContain("select.star");
    assertThat(ids("SELECT", "SELECT a.x, b.y FROM a, b WHERE a.k = ?"))
        .anyMatch(s -> s.startsWith("cartesian"));
    assertThat(ids("SELECT", "SELECT a.x, b.y FROM a, b WHERE a.k = b.k"))
        .noneMatch(s -> s.startsWith("cartesian"));
    assertThat(ids("SELECT", "SELECT a FROM t WHERE b = ? UNION SELECT a FROM u WHERE b = ?"))
        .contains("union");
    assertThat(ids("SELECT", "SELECT a FROM t WHERE b = ? UNION ALL SELECT a FROM u WHERE b = ?"))
        .doesNotContain("union");
    assertThat(ids("SELECT", "SELECT DISTINCT a FROM t WHERE b = ?")).doesNotContain("distinct");
    assertThat(ids("SELECT", "SELECT DISTINCT a.x FROM a JOIN b ON a.k = b.k WHERE a.y = ?"))
        .contains("distinct");
    assertThat(
            ids("SELECT", "SELECT a, (SELECT nm FROM u WHERE u.id = t.id) nm FROM t WHERE b = ?"))
        .contains("scalar.subquery");
  }

  @Test
  void 주석과_문자열_안_낱말은_규칙에_걸리지_않는다() {
    assertThat(ids("SELECT", "SELECT a /* SELECT * FROM x */ FROM t WHERE b = 'OR <> *'"))
        .doesNotContain("select.star", "or", "negation");
  }
}
