package io.github.drsmin.sysmri.agent;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.drsmin.sysmri.core.analysis.ProjectAnalyzer;
import io.github.drsmin.sysmri.core.model.CodeGraph;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * 채널 업그레이드 판정 요청 목록을 그래프에서 뽑는다(D-053). 벤치 채널: 손으로 적던 7요청(조회·잔액·이체 내역 화면·Ajax·JS·개설·없는 경로)을 덮고, 손
 * 목록이 빠뜨린 공개 화면 정의(XML 둘)·정적 자원(jQuery·XML 화면 공통 JS)도 더한다.
 */
class ChannelRequestsTest {

  private static final Path BENCH = Path.of("..", "benchmark").normalize();

  @Test
  void 벤치_채널_요청_목록을_그래프에서_뽑는다() throws IOException {
    CodeGraph g = ProjectAnalyzer.installed().analyze(BENCH).graph();
    ChannelRequests.Result r =
        ChannelRequests.of(
            g,
            "bank-channel",
            Map.of("custNo", "C000000001", "acctNo", "11000000000001", "acctNm", "새통장"),
            StandardCharsets.UTF_8);
    assertThat(r.requests())
        .extracting(q -> q.name() + " " + q.method() + " " + q.path() + " " + q.body())
        .containsExactly(
            "account-balance POST /account/balance.do acctNo=11000000000001",
            "account-list GET /account/list.do?custNo=C000000001 ",
            "transfer-histForm GET /transfer/histForm.do ",
            "transfer-histList.json POST /transfer/histList.json acctNo=11000000000001&fromDt=&toDt=",
            "xsvc-account-open POST /xsvc/account/open.do custNo=C000000001&acctNm=%EC%83%88%ED%86%B5%EC%9E%A5&initAmt=",
            "screens-TR-TR0201.xml GET /screens/TR/TR0201.xml ",
            "xscreens-ACC-ACC0102.xml GET /xscreens/ACC/ACC0102.xml ",
            "js-jquery-1.8.3.min.js GET /js/jquery-1.8.3.min.js ",
            "js-bank-common.js GET /js/bank-common.js ",
            "xscreens-lib-xcommon.js GET /xscreens/lib/xcommon.js ",
            "not-found GET /sysmri-not-found.do ");
    assertThat(r.notes())
        .anyMatch(n -> n.contains("빈 값") && n.contains("fromDt, initAmt, toDt"))
        .anyMatch(
            n ->
                n.contains("어떤 핸들러도")
                    && n.contains("/WEB-INF/jsp/branch/branchList.jsp")
                    && n.contains("/WEB-INF/jsp/main/mainWidget.jsp")
                    && !n.contains("accountList"));
    // 뷰 리졸버로 이은 WEB-INF 화면(D-055): 어느 요청이 그 화면을 그리는지
    assertThat(r.views())
        .containsExactly(
            Map.entry("/WEB-INF/jsp/account/accountList.jsp", java.util.List.of("account-list")),
            Map.entry("/WEB-INF/jsp/account/balance.jsp", java.util.List.of("account-balance")),
            Map.entry(
                "/WEB-INF/jsp/transfer/transferHistList.jsp",
                java.util.List.of("transfer-histForm")));
    // 게이트웨이 모듈: /tx.do(POST)·/mci.do(ANY, 화면 없음 → GET)
    assertThat(ChannelRequests.of(g, "bank-core", Map.of(), StandardCharsets.UTF_8).requests())
        .extracting(q -> q.method() + " " + q.path())
        .containsExactly("GET /mci.do", "POST /tx.do", "GET /sysmri-not-found.do");
    assertThat(ChannelRequests.tsv(r))
        .startsWith("# sysmri channel-requests")
        .contains("account-list\tGET\t/account/list.do?custNo=C000000001\t\n")
        .contains("# 뷰 /WEB-INF/jsp/account/balance.jsp ← account-balance\n");
  }
}
