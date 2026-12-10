package io.github.drsmin.sysmri.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * VO 바인딩 거래(D-038)를 벤치마크 사본에서: 이체 서비스가 {@code input.get} 대신 입력 Map 을 {@code TransferVO} 에 바인딩하게 고친
 * 사본을 분석해도, 입력 키·숫자 키가 원래 벤치마크(input.get)와 같게 나오고 바인딩 VO 가 표시된다. 원본 벤치마크는 줄 번호 정답 때문에 건드리지 않는다.
 */
class VoBindingBenchmarkTest {

  private static final Path BENCH = Path.of("..", "benchmark").normalize();
  private static final String SERVICE =
      "bank-core/src/main/java/com/bank/transfer/service/impl/TransferServiceImpl.java";

  @Test
  void 입력_Map_을_VO_에_바인딩한_이체도_키가_VO_속성으로_나온다(@TempDir Path copy) throws IOException {
    copyTree(BENCH, copy);
    Path svc = copy.resolve(SERVICE);
    String src = Files.readString(svc, StandardCharsets.UTF_8);
    String bound =
        src.replace(
                "String fromAcctNo = StringUtil.nvl((String) input.get(\"fromAcctNo\"), \"\");",
                "TransferVO req = (TransferVO) VoBinder.bind(input, TransferVO.class);"
                    + " String fromAcctNo = StringUtil.nvl(req.getFromAcctNo(), \"\");")
            .replace(
                "StringUtil.nvl((String) input.get(\"toAcctNo\"), \"\")",
                "StringUtil.nvl(req.getToAcctNo(), \"\")")
            .replace(
                "Long.parseLong(StringUtil.nvl((String) input.get(\"amount\"), \"0\"))",
                "req.getAmount()")
            .replace("hist.setMemo((String) input.get(\"memo\"));", "hist.setMemo(req.getMemo());");
    assertThat(bound).doesNotContain("input.get(");
    Files.writeString(svc, bound, StandardCharsets.UTF_8);
    Path binder =
        copy.resolve("bank-core/src/main/java/com/bank/transfer/service/impl/VoBinder.java");
    Files.writeString(
        binder,
        """
        package com.bank.transfer.service.impl;
        import java.util.Map;
        final class VoBinder {
            static Object bind(Map input, Class type) { throw new UnsupportedOperationException(); }
        }
        """,
        StandardCharsets.UTF_8);

    TransactionSlice s =
        TransferWriteTxBenchmarkTest.agent(copy).select("ria:/screens/TR/TR0201.xml", "TR0201");

    // 원래 벤치마크(input.get)와 같은 키·순서·숫자 판정 — trnSeq 는 req 에서 읽지 않으니 입력이 아니다
    assertThat(s.inputNames()).containsExactly("fromAcctNo", "toAcctNo", "amount", "memo");
    assertThat(s.inputs())
        .filteredOn(InputKey::numeric)
        .extracting(InputKey::name)
        .containsExactly("amount");
    assertThat(s.inputs())
        .extracting(InputKey::boundTo)
        .containsOnly("com.bank.transfer.vo.TransferVO");
    assertThat(String.join("\n", Brief.voBinding(s.inputs())))
        .contains("`TransferVO` 에 바인딩", "`amount`");
  }

  private static void copyTree(Path from, Path to) throws IOException {
    try (Stream<Path> files = Files.walk(from)) {
      for (Path p : files.toList()) {
        Path t = to.resolve(from.relativize(p).toString());
        if (Files.isDirectory(p)) {
          Files.createDirectories(t);
        } else {
          Files.copy(p, t);
        }
      }
    }
  }
}
