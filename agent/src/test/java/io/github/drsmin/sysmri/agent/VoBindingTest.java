package io.github.drsmin.sysmri.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** VO 바인딩 거래의 입력 키(D-038): 바인더 호출 모양 셋과, 읽는 속성만 고르기. */
class VoBindingTest {

  @TempDir Path java;

  private static final String VO =
      """
      package com.x.vo;
      public class ReqVO {
          private String acctNo;
          private long amount;
          private String memo;
          private java.util.List items;
          private long seq;
          public void setAcctNo(String acctNo) { this.acctNo = acctNo; }
          public String getAcctNo() { return acctNo; }
          public void setAmount(long amount) { this.amount = amount; }
          public long getAmount() { return amount; }
          public void setMemo(String memo) { this.memo = memo; }
          public String getMemo() { return memo; }
          public void setItems(java.util.List items) { this.items = items; }
          public void setSeq(long seq) { this.seq = seq; }
          public long getSeq() { return seq; }
      }
      """;

  private static final String HEAD =
      """
      package com.x.service;
      import java.util.Map;
      import com.x.vo.ReqVO;
      public class S {
      """;

  @BeforeEach
  void vo() throws IOException {
    Path f = java.resolve("com/x/vo/ReqVO.java");
    Files.createDirectories(f.getParent());
    Files.writeString(f, VO, StandardCharsets.UTF_8);
  }

  private Optional<VoBinding.Bound> find(String method, Set<String> sql) throws IOException {
    String source = HEAD + method + "\n}\n";
    return VoBinding.find(source, SliceBuilder.methodBody(source, "run"), "input", java, sql);
  }

  @Test
  void 클래스_리터럴_바인더는_대입_변수의_getter_로_읽는_속성만_키다() throws IOException {
    VoBinding.Bound b =
        find(
                """
                public Map run(Map input) {
                    ReqVO req = (ReqVO) MapBinder.bind(input, ReqVO.class);
                    if (req.getAmount() <= 0) { throw new IllegalArgumentException(); }
                    dao.update(req.getAcctNo(), req.getAmount());
                    return null;
                }
                """,
                Set.of())
            .orElseThrow();
    assertThat(b.voType()).isEqualTo("com.x.vo.ReqVO");
    assertThat(b.variable()).isEqualTo("req");
    // setter 선언 순서, 단순 타입만, 읽지 않는 memo·seq 는 뺀다
    assertThat(b.properties())
        .extracting(VoBinding.Property::name)
        .containsExactly("acctNo", "amount");
    assertThat(b.properties())
        .filteredOn(VoBinding.Property::numeric)
        .extracting(VoBinding.Property::name)
        .containsExactly("amount");
  }

  @Test
  void populate_로_채운_VO_를_DAO_에_넘기면_SQL_바인드_변수_속성이_키고_다시_채운_속성은_아니다() throws IOException {
    VoBinding.Bound b =
        find(
                """
                public void run(Map input) throws Exception {
                    ReqVO vo = new ReqVO();
                    BeanUtils.populate(vo, input);
                    vo.setSeq(dao.nextSeq());
                    dao.insert(vo);
                }
                """,
                Set.of("seq", "acctNo", "memo"))
            .orElseThrow();
    assertThat(b.variable()).isEqualTo("vo");
    assertThat(b.properties())
        .extracting(VoBinding.Property::name)
        .containsExactly("acctNo", "memo");
  }

  @Test
  void 생성자로_받거나_읽는_속성을_못_찾으면_단순_타입_속성_전부() throws IOException {
    VoBinding.Bound b =
        find(
                """
                public void run(Map input) {
                    dao.insert(new ReqVO(input));
                }
                """,
                Set.of())
            .orElseThrow();
    assertThat(b.properties())
        .extracting(VoBinding.Property::name)
        .containsExactly("acctNo", "amount", "memo", "seq");
  }

  @Test
  void Map_을_그대로_DAO_에_넘기거나_get_으로_꺼내면_바인딩이_아니다() throws IOException {
    assertThat(
            find(
                """
                public java.util.List run(Map input) {
                    String a = (String) input.get("acctNo");
                    return dao.select(input);
                }
                """,
                Set.of("acctNo")))
        .isEmpty();
  }
}
