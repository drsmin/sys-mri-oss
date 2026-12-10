package io.github.drsmin.sysmri.core.mri;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.drsmin.sysmri.core.report.Sheet;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** 업무 묶음·간추린 표·분량 고르기(D-100). */
class MriGroupsTest {

  private static final String C = "src/main/java/kr/sample/web/controller/";

  @Test
  void 공통_패키지_아래_첫_폴더가_묶음이고_화면_폴더도_같은_이름으로_모인다() {
    List<String> files = new ArrayList<>();
    for (int i = 0; i < 12; i++) {
      files.add(C + "def/JobMng" + i + "Controller.java");
      files.add(C + "set/RoleMng" + i + "Controller.java");
    }
    files.add("src/main/java/kr/sample/batch/job/CleanJob.java");
    files.add("src/main/webapp/WEB-INF/jsp/def/jobList.jsp");
    files.add("src/main/webapp/WEB-INF/jsp/set/role.jsp");
    MriGroups g = MriGroups.of(files, List.of("."));
    assertThat(g.of(C + "def/JobMng3Controller.java:12")).isEqualTo("def");
    assertThat(g.of(C + "set/RoleMng0Controller.java")).isEqualTo("set");
    // 공통 접두어(90%) 밖의 몇 건은 갈라지는 폴더로
    assertThat(g.of("src/main/java/kr/sample/batch/job/CleanJob.java")).isEqualTo("batch");
    assertThat(g.of("src/main/webapp/WEB-INF/jsp/def/jobList.jsp")).isEqualTo("def");
    assertThat(g.where("def")).isEqualTo("kr/sample/web/controller/def");
    assertThat(g.of("")).isEqualTo(MriGroups.NO_FILE);
  }

  @Test
  void 모듈이_둘_이상이면_모듈을_앞에_한_폴더뿐이면_파일_이름으로() {
    MriGroups m =
        MriGroups.of(
            List.of(
                "dep/src/main/java/com/bank/dep/a/A.java",
                "dep/src/main/java/com/bank/dep/b/B.java",
                "loan/src/main/java/com/bank/loan/x/X.java",
                "loan/src/main/java/com/bank/loan/y/Y.java"),
            List.of("dep", "loan"));
    assertThat(m.of("dep/src/main/java/com/bank/dep/a/A.java")).isEqualTo("dep/a");
    assertThat(m.of("loan/src/main/java/com/bank/loan/y/Y.java")).isEqualTo("loan/y");
    MriGroups flat =
        MriGroups.of(
            List.of(
                "src/main/java/com/bank/web/DepController.java",
                "src/main/java/com/bank/web/LoanController.java"),
            List.of("."));
    assertThat(flat.of("src/main/java/com/bank/web/LoanController.java"))
        .isEqualTo("LoanController");
  }

  @Test
  void 간추린_표는_본문엔_상위만_xlsx_md_엔_전체_행() {
    List<List<String>> rows = new ArrayList<>();
    for (int i = 0; i < 25; i++) {
      rows.add(List.of("거래" + i));
    }
    List<MriReport.Block> bs = MriChapters.brief("거래 목록", "", List.of("화면"), rows, 10, -1);
    assertThat(bs).hasSize(2);
    MriReport.Table t = (MriReport.Table) bs.get(0);
    assertThat(t.sheet().rows()).hasSize(10);
    assertThat(t.total()).isEqualTo(25);
    assertThat(t.sheet().note()).contains("xlsx '거래 목록' 시트");
    MriReport r =
        new MriReport("t", Map.of(), List.of(), List.of(), List.of(new MriReport.Chapter("장", bs)));
    List<Sheet> sheets = MriSheets.of(r);
    assertThat(sheets.stream().filter(s -> s.title().equals("1. 거래 목록")))
        .singleElement()
        .satisfies(s -> assertThat(s.rows()).hasSize(25));
    assertThat(MriHtml.render(r, false)).contains("거래9").doesNotContain("거래10");
    // 안 잘리면 표 하나
    assertThat(MriChapters.brief("x", "", List.of("a"), rows.subList(0, 3), 10, -1)).hasSize(1);
  }

  @Test
  void auto_는_거래_30건_넘으면_standard() {
    assertThat(MriDetail.resolve(null, 30)).isEqualTo(MriDetail.FULL);
    assertThat(MriDetail.resolve("auto", 31)).isEqualTo(MriDetail.STANDARD);
    assertThat(MriDetail.resolve("FULL", 999)).isEqualTo(MriDetail.FULL);
    assertThat(MriDetail.resolve("summary", 1).forSheets()).isEqualTo(MriDetail.STANDARD);
    assertThatThrownBy(() -> MriDetail.resolve("short", 1))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
