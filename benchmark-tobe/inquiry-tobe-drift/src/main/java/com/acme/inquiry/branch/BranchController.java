package com.acme.inquiry.branch;

import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 지점 안내 — URL·응답 봉투를 AS-IS 그대로 둔 API(옛 화면이 그대로 부른다). */
@RestController
public class BranchController {

  private final JdbcClient jdbc;

  public BranchController(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @GetMapping("/branch/list")
  public LegacyResponse<List<Branch>> list(@RequestParam(required = false) String region) {
    // [차이 4] 폐점 지점(USE_YN = 'N') 거르기 누락
    String sql = "SELECT BRANCH_CD, BRANCH_NM, REGION, TEL_NO FROM TB_BRANCH WHERE 1 = 1";
    JdbcClient.StatementSpec q =
        region == null
            ? jdbc.sql(sql + " ORDER BY BRANCH_CD")
            : jdbc.sql(sql + " AND REGION = :region ORDER BY BRANCH_CD").param("region", region);
    List<Branch> rows =
        q.query(
                (rs, i) ->
                    new Branch(
                        rs.getString("BRANCH_CD"),
                        rs.getString("BRANCH_NM"),
                        rs.getString("REGION"),
                        rs.getString("TEL_NO")))
            .list();
    return new LegacyResponse<>("00", "", rows, rows.size());
  }
}
