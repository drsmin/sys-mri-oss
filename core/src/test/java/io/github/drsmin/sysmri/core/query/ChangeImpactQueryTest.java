package io.github.drsmin.sysmri.core.query;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

/** 그래프는 {@link GraphQueryTest} 의 것. */
class ChangeImpactQueryTest {

  static final ChangeImpactQuery C = new ChangeImpactQuery(GraphQueryTest.Q);

  static List<String> rows(List<ChangeImpact.Item> items) {
    return items.stream().map(i -> i.id() + ":" + i.crud()).toList();
  }

  @Test
  void 컬럼_변경은_그_컬럼을_쓰는_화면과_거래만_CRUD_와_함께() {
    ChangeImpact r = C.run(List.of(Change.parse("column:ACC.BAL")), QueryOptions.DEFAULT);
    assertThat(rows(r.screens())).containsExactly("screen:list:R", "screen:pay:U");
    assertThat(rows(r.transactions())).containsExactly("AC01:R", "TR01:U");
    assertThat(rows(r.tables())).containsExactly("table:ACC:RU");
    assertThat(r.code()).isEmpty();
  }

  @Test
  void 메서드_변경은_거꾸로_화면과_거래_앞으로_테이블() {
    ChangeImpact r = C.run(List.of(Change.parse("method:svc#pay")), QueryOptions.DEFAULT);
    assertThat(rows(r.screens())).containsExactly("screen:pay:CRU");
    assertThat(rows(r.transactions())).containsExactly("TR01:CRU");
    assertThat(r.tables())
        .extracting(i -> i.id() + ":" + i.crud() + ":" + i.confidence().label())
        .containsExactly("table:ACC:U:high", "table:FEE:R:high", "table:LOG:C:low");
  }

  @Test
  void CRUD_글자마다_그_글자를_만든_SQL_이_근거로_붙는다() {
    ChangeImpact col = C.run(List.of(Change.parse("column:ACC.BAL")), QueryOptions.DEFAULT);
    ChangeImpact.Item table = col.tables().get(0);
    assertThat(table.crudBy().keySet()).containsExactly("R", "U");
    assertThat(String.join("", table.crudBy().keySet())).isEqualTo(table.crud());
    ChangeImpact m = C.run(List.of(Change.parse("method:svc#pay")), QueryOptions.DEFAULT);
    ChangeImpact.Item screen = m.screens().get(0);
    assertThat(screen.crudBy().keySet()).containsExactly("C", "R", "U");
    assertThat(screen.crudBy().values()).allSatisfy(ids -> assertThat(ids).isNotEmpty().isSorted());
    assertThat(ResultMaps.change(m).toString()).contains("crudBy");
    // 함께 고칠 코드처럼 CRUD 가 없으면 키도 없다
    ChangeImpact layout = C.run(List.of(Change.parse("file:layout")), QueryOptions.DEFAULT);
    assertThat(layout.code()).allSatisfy(i -> assertThat(i.crudBy()).isEmpty());
  }

  @Test
  void 신뢰도_하한을_올리면_후보로만_닿는_테이블은_빠진다() {
    ChangeImpact r =
        C.run(
            List.of(Change.parse("svc#pay")),
            QueryOptions.DEFAULT.withMinConfidence(Confidence.MEDIUM));
    assertThat(rows(r.tables())).containsExactly("table:ACC:U", "table:FEE:R");
    assertThat(rows(r.screens())).containsExactly("screen:pay:RU");
  }

  @Test
  void 전문_레이아웃_변경은_함께_고칠_코드와_그_거래를_찾는다() {
    ChangeImpact r = C.run(List.of(Change.parse("file:layout")), QueryOptions.DEFAULT);
    assertThat(rows(r.code())).containsExactly("ch#open:", "svc#open:");
    assertThat(rows(r.screens())).containsExactly("screen:open:C");
    assertThat(rows(r.transactions())).containsExactly("M01:C");
    assertThat(rows(r.tables())).containsExactly("table:ACC:C");
    assertThat(r.code().get(0).evidence().hops().get(0).location()).isEqualTo("src/ch#open:2");
  }

  @Test
  void 없는_대상은_예외가_아니라_추적_불가로() {
    ChangeImpact r = C.run(List.of(Change.parse("column:NOPE.X")), QueryOptions.DEFAULT);
    assertThat(r.unresolved()).containsExactly("column:NOPE.X");
    assertThat(r.size()).isZero();
  }

  @Test
  void 변경_입력_형식() {
    assertThat(Change.parse("column:TB_ACCOUNT.BALANCE"))
        .isEqualTo(new Change("table:TB_ACCOUNT", "BALANCE"));
    assertThat(Change.parse("column:table:TB_A.X").label()).isEqualTo("column:TB_A.X");
    assertThat(Change.parse("method:java:a.B#c").nodeId()).isEqualTo("java:a.B#c");
    assertThat(Change.parse("file:x/y.xml").nodeId()).isEqualTo("file:x/y.xml");
  }
}
