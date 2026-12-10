package io.github.drsmin.sysmri.core.mri;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** 업무명 대응표(D-101)와 큰 묶음 한 번 더 가르기. */
class MriGroupNamesTest {

  private static final String W = "src/main/java/kr/bank/web/controller/";
  private static final String HEAD = "format = sysmri-group-names/1\n";

  private static List<String> files() {
    List<String> files = new ArrayList<>();
    for (int i = 0; i < 10; i++) {
      files.add(W + "dep/Dep" + i + "Controller.java");
      files.add(W + "ln/Loan" + i + "Controller.java");
      files.add(W + "dpst/Dpst" + i + "Controller.java");
    }
    files.add("src/main/java/kr/bank/batch/NightJob.java");
    return files;
  }

  @Test
  void 표의_업무명으로_바꿔_끼우고_없는_폴더는_그대로_같은_업무명은_합친다() {
    MriGroupNames n =
        MriGroupNames.parse(
            HEAD
                + "version = 은행@1\n"
                + "dep = 수신   # 예금\n"
                + "controller/dpst = 수신\n"
                + "ln = 여신\n"
                + "fx = 외환\n",
            "bank.groups");
    MriGroups g = MriGroups.of(files(), List.of(".")).named(n);
    assertThat(g.of(W + "dep/Dep1Controller.java:3")).isEqualTo("수신");
    assertThat(g.of(W + "dpst/Dpst1Controller.java")).isEqualTo("수신");
    assertThat(g.of(W + "ln/Loan2Controller.java")).isEqualTo("여신");
    assertThat(g.of("src/main/java/kr/bank/batch/NightJob.java")).isEqualTo("batch");
    assertThat(g.where("수신")).isEqualTo("kr/bank/web/controller/dep, kr/bank/web/controller/dpst");
    assertThat(g.applied()).containsEntry("dpst", "controller/dpst").containsEntry("dep", "dep");
    assertThat(g.applied().values()).doesNotContain("fx");
    assertThat(n.origin("ln")).isEqualTo("bank.groups:5");
    assertThat(n.version()).isEqualTo("은행@1");
    assertThat(n.draft()).isFalse();
    assertThat(MriGroupNames.parse(HEAD + "status = 초안\nset = 설정\n", "d.groups").draft()).isTrue();
    // 대응표가 없으면 그대로
    assertThat(
            MriGroups.of(files(), List.of("."))
                .named(MriGroupNames.none())
                .of(W + "ln/Loan0Controller.java"))
        .isEqualTo("ln");
  }

  @Test
  void 대응표는_결과서_기준_해시에_들지_않는다() {
    MriCriteria k =
        MriCriteria.defaults().withGroupNames(MriGroupNames.parse(HEAD + "dep = 수신\n", "a"));
    assertThat(k.isDefault()).isTrue();
    assertThat(k.hash()).isEqualTo(MriCriteria.defaults().hash());
    assertThat(k.groupNames().name("dep")).isEqualTo("수신");
  }

  @Test
  void 잘못된_줄은_파일_줄과_함께_거절한다() {
    assertThatThrownBy(() -> MriGroupNames.parse("dep = 수신\n", "x.groups"))
        .hasMessageContaining("format");
    assertThatThrownBy(() -> MriGroupNames.parse(HEAD + "dep = 수신\ndep = 예금\n", "x.groups"))
        .hasMessageContaining("x.groups:3");
    assertThatThrownBy(() -> MriGroupNames.parse(HEAD + "dep =\n", "x.groups"))
        .hasMessageContaining("x.groups:2");
    assertThatThrownBy(() -> MriGroupNames.parse(HEAD + "status = 몰라\n", "x.groups"))
        .hasMessageContaining("status");
    assertThatThrownBy(() -> MriGroupNames.parse(HEAD + "수신 예금\n", "x.groups"))
        .hasMessageContaining("x.groups:2");
  }

  @Test
  void 한_묶음이_대부분이면_그_안에서_한_번_더_가른다() {
    List<String> files = new ArrayList<>();
    for (int i = 0; i < 7; i++) {
      files.add("src/main/java/kr/sample/web/controller/def/D" + i + "Controller.java");
      files.add("src/main/java/kr/sample/web/controller/set/S" + i + "Controller.java");
    }
    files.add("src/main/java/kr/sample/web/controller/WebController.java");
    for (int i = 0; i < 4; i++) {
      files.add("src/main/java/kr/sample/api/controller/A" + i + "Controller.java");
    }
    MriGroups g = MriGroups.of(files, List.of("."));
    assertThat(g.of("src/main/java/kr/sample/web/controller/def/D1Controller.java"))
        .isEqualTo("def");
    assertThat(g.where("set")).isEqualTo("kr/sample/web/controller/set");
    assertThat(g.of("src/main/java/kr/sample/web/controller/WebController.java"))
        .isEqualTo("controller");
    // 한 폴더에 다 든 묶음은 가르지 않는다
    assertThat(g.of("src/main/java/kr/sample/api/controller/A0Controller.java")).isEqualTo("api");
  }

  @Test
  void 어느_묶음도_하위_폴더로_안_갈리고_한_폴더에_몰리면_클래스로_가른다() {
    // 화면+REST 혼합 앱(D-105): admin/controller 8개·api/controller 9개 — 묶음 둘이 각각 100건 가까이
    List<String> files = new ArrayList<>();
    for (String c : List.of("Partner", "System", "Qna")) {
      files.add("src/main/java/kr/sample/admin/controller/" + c + "Controller.java");
    }
    for (String c : List.of("Mypage", "AS", "Auth", "Common")) {
      files.add("src/main/java/kr/sample/api/controller/" + c + "Controller.java");
    }
    files.add("src/main/java/kr/sample/web/controller/WebController.java");
    MriGroups g = MriGroups.of(files, List.of("."));
    assertThat(g.of("src/main/java/kr/sample/admin/controller/PartnerController.java"))
        .isEqualTo("PartnerController");
    assertThat(g.where("PartnerController")).isEqualTo("kr/sample/admin/controller");
    assertThat(g.of("src/main/java/kr/sample/api/controller/MypageController.java"))
        .isEqualTo("MypageController");
    // 파일이 적은 묶음은 그대로
    assertThat(g.of("src/main/java/kr/sample/web/controller/WebController.java")).isEqualTo("web");
  }
}
