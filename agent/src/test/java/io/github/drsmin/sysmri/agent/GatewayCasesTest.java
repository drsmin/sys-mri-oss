package io.github.drsmin.sysmri.agent;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.drsmin.sysmri.core.analysis.ProjectAnalyzer;
import io.github.drsmin.sysmri.core.model.CodeGraph;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * 게이트웨이 판정 사례를 거래 표·그래프에서 뽑는다(D-055). 벤치 게이트웨이: 거래코드 셋·MCI 둘(HTTP·TCP)을 모두 잡고, 손으로 적던 사례(빈 값·잔액
 * 경계·해지 계좌·없는 코드·머리 없음·짧은 전문·쓰기 뒤 재조회)를 덮는다.
 */
class GatewayCasesTest {

  private static final Path BENCH = Path.of("..", "benchmark").normalize();

  @Test
  void 벤치_게이트웨이_사례를_거래_표에서_뽑는다() throws IOException {
    CodeGraph g = ProjectAnalyzer.installed().analyze(BENCH).graph();
    GatewayCases.Result r = GatewayCases.of(g, BENCH, "bank-core", BENCH.resolve("bank-core/db"));
    assertThat(r.routes())
        .extracting(x -> x.kind() + " " + x.code())
        .containsExactly("tx AC0101", "tx AC0103", "tx TR0201", "mci BNKTRH0301", "tcp BNKACC0102");
    assertThat(r.notes()).isEmpty();
    List<String> cases = r.lines().stream().filter(l -> !l.startsWith("#")).toList();
    assertThat(cases)
        .contains(
            "tx-ac0101-c01 tx AC0101 'custNo=C000000001'",
            "tx-ac0101-c07 tx AC0101 'custNo=   '",
            // 업무 케이스 파일(cases/TR0201.tsv): 잔액 경계·해지 계좌
            "tx-tr0201-c32 tx TR0201 'fromAcctNo=11000000000001' 'toAcctNo=11000000000003' 'amount=319500' 'memo=X'",
            "tx-tr0201-c36 tx TR0201 'fromAcctNo=11000000000003' 'toAcctNo=11000000000006' 'amount=10000' 'memo=X'",
            // @base(기간) 와 거래 추가 시드(BNKTRH0301.seed.sql)의 계좌
            "mci-bnktrh0301-c01 mci BNKTRH0301 'acctNo=11000000000003' 'fromDt=20261101' 'toDt=20261130'",
            // TCP: 레이아웃 필드 길이·숫자, 업무 케이스의 실명확인 불일치 고객
            "tcp-bnkacc0102-c01 tcp BNKACC0102 'custNo:10=C000000001' 'acctNm:50=보통예금' 'initAmt:15n=10000'",
            "tcp-bnkacc0102-c27 tcp BNKACC0102 'custNo:10=C000000009' 'acctNm:50=saving' 'initAmt:15n=1000'",
            "tx-unknown tx ZZ9999 'a=1'",
            "tx-noheader tx - 'custNo=C000000001'",
            "mci-unknown mci ZZZZZZ9999 'a=1'",
            "tcp-bnkacc0102-short tcp BNKACC0102 'custNo:10=C000000001'",
            "tx-ac0101-after tx AC0101 'custNo=C000000001'");
    // TCP 는 안 보냄·빈 값이 같은 전문이라 한 번만
    assertThat(cases).doesNotHaveDuplicates();
    assertThat(
            cases.stream()
                .filter(l -> l.startsWith("tcp-bnkacc0102-c"))
                .map(l -> l.substring(l.indexOf(' ')))
                .toList())
        .doesNotHaveDuplicates();
    assertThat(GatewayCases.quote("it's")).isEqualTo("'it'\\''s'");
    assertThat(GatewayCases.unknownCode("BNKACC0102")).isEqualTo("ZZZZZZ9999");
  }
}
