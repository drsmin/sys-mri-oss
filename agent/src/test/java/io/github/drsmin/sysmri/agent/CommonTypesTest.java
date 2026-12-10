package io.github.drsmin.sysmri.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** 이미 모은 공통 타입을 생성에 넘기기(D-062): 쓰는 타입 찾기(닫힘·와일드카드)·넣기·생성기가 공통 패키지에 쓴 파일. */
class CommonTypesTest {

  private static final String P = "com.bank.modern.common";

  private static CommonTypes commons() {
    Map<String, String> src = new LinkedHashMap<>();
    src.put(P + ".Account", "package " + P + ";\npublic record Account(String no, Status s) {}\n");
    src.put(P + ".Status", "package " + P + ";\npublic enum Status { ACTIVE }\n");
    src.put(
        P + ".AccountRepository",
        "package "
            + P
            + ";\n// Status 는 주석에만\npublic class AccountRepository { public Account find() { return null; } }\n");
    src.put(P + ".dto.Page", "package " + P + ".dto;\npublic record Page(int n) {}\n");
    src.put(P + ".Unused", "package " + P + ";\npublic record Unused() {}\n");
    return new CommonTypes(P, src);
  }

  @Test
  void 생성_코드가_쓰는_공통_타입과_그것이_쓰는_타입만_찾는다() {
    Map<String, String> code = new LinkedHashMap<>();
    code.put(
        "src/main/java/com/bank/modern/ac0104/S.java",
        "package com.bank.modern.ac0104;\nimport "
            + P
            + ".AccountRepository;\nimport "
            + P
            + ".dto.*;\n// import "
            + P
            + ".Unused;\nclass S {}\n");
    assertThat(commons().used(code))
        .containsExactly(P + ".Account", P + ".AccountRepository", P + ".Status", P + ".dto.Page");
    assertThat(commons().used(Map.of("src/main/java/x/S.java", "package x; class S {}"))).isEmpty();
  }

  @Test
  void 넣을_때_생성기가_공통_패키지에_쓴_파일은_버리고_없는_타입은_따로_알린다() {
    Map<String, String> files = new LinkedHashMap<>();
    files.put(
        "src/main/java/com/bank/modern/ac0104/S.java",
        "package com.bank.modern.ac0104;\nclass S { " + P + ".Status s; }\n");
    files.put(
        "src/main/java/com/bank/modern/common/Status.java", "package " + P + "; enum Status { X }");
    files.put(
        "src/main/java/com/bank/modern/common/Brand.java", "package " + P + "; class Brand {}");
    CommonTypes.Injected inj = commons().inject(files);
    assertThat(inj.used()).containsExactly(P + ".Status");
    assertThat(inj.foreign()).containsExactly(P + ".Brand");
    assertThat(inj.files().get("src/main/java/com/bank/modern/common/Status.java"))
        .isEqualTo("package " + P + ";\npublic enum Status { ACTIVE }\n");
    assertThat(inj.files()).doesNotContainKey("src/main/java/com/bank/modern/common/Brand.java");
    assertThat(commons().rule()).contains("`Account`", "import " + P);
    assertThat(commons().briefSection()).contains("### " + P + ".dto.Page", "public enum Status");
    assertThat(CommonTypes.NONE.briefSection()).isEmpty();
  }
}
